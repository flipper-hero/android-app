package hero.flipper.agent

import hero.flipper.kit.FlipperPath
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class DeviceProfile(
    var deviceName: String = "",
    var firmware: String = "",
    var firmwareCommit: String = "",
    var apiVersion: String = "",
    var hardwareUID: String = "",
    var freeSpaceBytes: ULong = 0u,
    var totalSpaceBytes: ULong = 0u,
    val apps: MutableList<String> = mutableListOf(),
    val folders: MutableList<Folder> = mutableListOf(),
    var updated: Instant = Instant.now(),
) {
    data class Folder(val path: String, val fileCount: Int, val samples: List<String>)
    val isEmpty: Boolean get() = firmware.isEmpty() && apps.isEmpty() && folders.isEmpty()

    fun promptSummary(nonce: String): String {
        if (isEmpty) return ""
        val lines = ArrayList<String>()
        lines.add("Device: ${Untrusted.sanitizeName(deviceName)}, firmware ${Untrusted.sanitizeName(firmware)} ($firmwareCommit), SDK $apiVersion")
        if (totalSpaceBytes > 0u) lines.add("SD card: $freeSpaceBytes free of $totalSpaceBytes")
        if (apps.isNotEmpty()) lines.add("Installed apps (${apps.size}): " + apps.joinToString(", ") { Untrusted.sanitizeName(it) })
        for (folder in folders) {
            if (folder.fileCount <= 0) continue
            val names = folder.samples.joinToString(", ") { Untrusted.sanitizeName(it) }
            val more = if (folder.fileCount > folder.samples.size) ", +${folder.fileCount - folder.samples.size} more" else ""
            lines.add("${folder.path} (${folder.fileCount}): $names$more")
        }
        lines.add("Snapshot taken $updated; it can be out of date, verify before acting on it.")
        return Untrusted.wrap(lines.joinToString("\n"), "device inventory", nonce)
    }

    companion object {
        val coreScanned = listOf("/ext/subghz", "/ext/nfc", "/ext/lfrfid", "/ext/infrared", "/ext/ibutton")
        val scanned = coreScanned + "/ext/badusb"
        const val maxApps = 60
        const val maxSamplesPerFolder = 12

        fun scannedFor(includeBadUsb: Boolean): List<String> = if (includeBadUsb) scanned else coreScanned
    }
}

class DeviceProfileStore(private val directory: File) {
    init { directory.mkdirs() }

    suspend fun cached(uid: String): DeviceProfile? = withContext(Dispatchers.IO) {
        val file = profileFile(uid) ?: return@withContext null
        val raw = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return@withContext null
        runCatching {
            val profile = DeviceProfile(
                deviceName = raw.getString("deviceName"),
                firmware = raw.getString("firmware"),
                firmwareCommit = raw.getString("firmwareCommit"),
                apiVersion = raw.getString("apiVersion"),
                hardwareUID = raw.getString("hardwareUID"),
                freeSpaceBytes = raw.getString("freeSpaceBytes").toULong(),
                totalSpaceBytes = raw.getString("totalSpaceBytes").toULong(),
                updated = Instant.parse(raw.getString("updated")),
            )
            if (profile.hardwareUID != uid) return@runCatching null
            val apps = raw.getJSONArray("apps")
            for (index in 0 until minOf(apps.length(), DeviceProfile.maxApps)) profile.apps.add(apps.getString(index))
            val folders = raw.getJSONArray("folders")
            for (index in 0 until minOf(folders.length(), DeviceProfile.scanned.size)) {
                val folder = folders.getJSONObject(index)
                val names = folder.getJSONArray("samples")
                val samples = (0 until minOf(names.length(), DeviceProfile.maxSamplesPerFolder)).map { names.getString(it) }
                profile.folders.add(DeviceProfile.Folder(folder.getString("path"), folder.getInt("fileCount"), samples))
            }
            profile
        }.getOrNull()
    }

    private fun profileFile(uid: String): File? =
        uid.takeIf { it.matches(Regex("[0-9A-Za-z_-]{8,64}")) }?.let { File(directory, "$it.json") }

    private suspend fun save(profile: DeviceProfile) = withContext(Dispatchers.IO) {
        val file = profileFile(profile.hardwareUID) ?: return@withContext
        val apps = JSONArray()
        profile.apps.forEach { apps.put(it) }
        val folders = JSONArray()
        profile.folders.forEach { folder ->
            val samples = JSONArray()
            folder.samples.forEach { samples.put(it) }
            folders.put(JSONObject().put("path", folder.path).put("fileCount", folder.fileCount).put("samples", samples))
        }
        val raw = JSONObject()
            .put("deviceName", profile.deviceName)
            .put("firmware", profile.firmware)
            .put("firmwareCommit", profile.firmwareCommit)
            .put("apiVersion", profile.apiVersion)
            .put("hardwareUID", profile.hardwareUID)
            .put("freeSpaceBytes", profile.freeSpaceBytes.toString())
            .put("totalSpaceBytes", profile.totalSpaceBytes.toString())
            .put("updated", profile.updated.toString())
            .put("apps", apps)
            .put("folders", folders)
        file.writeText(raw.toString())
    }

    suspend fun build(flipper: FlipperControlling, includeBadUsb: Boolean = false): DeviceProfile {
        val profile = DeviceProfile()
        try {
            val info = flipper.deviceInfo()
            profile.deviceName = info["hardware_name"] ?: ""
            profile.hardwareUID = info["hardware_uid"] ?: ""
            profile.firmwareCommit = info["firmware_commit"] ?: ""
            profile.apiVersion = "${info["firmware_api_major"] ?: "0"}.${info["firmware_api_minor"] ?: "0"}"
            profile.firmware = listOf(info["firmware_origin_fork"], info["firmware_version"])
                .mapNotNull { it }.filter { it.isNotEmpty() }.joinToString(" ")
        } catch (_: Exception) {
        }
        try {
            val storage = flipper.storageInfo("/ext")
            profile.freeSpaceBytes = storage.freeSpace
            profile.totalSpaceBytes = storage.totalSpace
        } catch (_: Exception) {
        }
        try {
            val categories = flipper.list("/ext/apps")
            for (category in categories) {
                if (!category.isDirectory || profile.apps.size >= DeviceProfile.maxApps) continue
                val path = FlipperPath.join("/ext/apps", category.name)
                val entries = try { flipper.list(path) } catch (_: Exception) { continue }
                for (entry in entries) {
                    if (profile.apps.size >= DeviceProfile.maxApps) break
                    if (entry.name.lowercase().endsWith(".fap")) {
                        profile.apps.add("${category.name}/${entry.name.dropLast(4)}")
                    }
                }
            }
        } catch (_: Exception) {
        }
        for (path in DeviceProfile.scannedFor(includeBadUsb)) {
            val entries = try { flipper.list(path) } catch (_: Exception) { continue }
            val files = entries.filter { !it.isDirectory }
            val folders = entries.filter { it.isDirectory }
            val samples = ArrayList<String>()
            samples.addAll(files.take(DeviceProfile.maxSamplesPerFolder).map { it.name })
            if (samples.size < DeviceProfile.maxSamplesPerFolder) {
                samples.addAll(folders.take(DeviceProfile.maxSamplesPerFolder - samples.size).map { "${it.name}/" })
            }
            profile.folders.add(DeviceProfile.Folder(path, entries.size, samples))
        }
        profile.updated = Instant.now()
        save(profile)
        return profile
    }
}
