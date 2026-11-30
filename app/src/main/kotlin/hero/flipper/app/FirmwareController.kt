package hero.flipper.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import hero.flipper.agent.FirmwareCatalog
import hero.flipper.agent.FirmwareUpdateChecker
import hero.flipper.agent.FlipperControlling
import hero.flipper.agent.GitHubHostGuard
import hero.flipper.agent.HttpClient
import hero.flipper.kit.FirmwareUpdatePackage
import hero.flipper.kit.FlipperRpcClient
import hero.flipper.kit.FlipperUpdateResult
import hero.flipper.kit.TarGz
import java.net.URI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal class FirmwareController(
    private val localize: (String) -> String,
    private val scope: CoroutineScope,
    private val http: HttpClient,
    private val pipe: FlipperControlling,
    private val getConnected: () -> Boolean,
    private val getRpc: () -> FlipperRpcClient?,
    private val getDeviceUID: () -> String,
    private val onRefreshForeground: () -> Unit,
    private val onDropAfterFirmware: () -> Unit,
) {
    var firmwareNotice by mutableStateOf<String?>(null)
    var firmwareStatus by mutableStateOf("idle")
    val firmwareJobRunning: Boolean get() = firmwareJob?.isActive == true

    private var firmwareJob: Job? = null
    @Volatile private var firmwareCancel = false

    fun checkNotice(client: FlipperRpcClient, info: Map<String, String>, hardwareUID: String) {
        scope.launch {
            val status = FirmwareUpdateChecker(http).status(info["firmware_origin_fork"], info["firmware_version"])
            if (getConnected() && getRpc() === client && getDeviceUID() == hardwareUID) {
                firmwareNotice = status?.summary
            }
        }
    }

    fun beginFirmware() {
        scope.launch {
            publishStatus(startFirmwareUpdate())
        }
    }

    suspend fun startFirmwareUpdate(): String {
        val client = getRpc()
        if (!getConnected() || client == null) return localize("Not connected")
        if (firmwareJob?.isActive == true) return "An update is already running."
        val info = pipe.deviceInfo()
        val distribution = FirmwareCatalog.identify(info["firmware_origin_fork"], info["firmware_version"])
            ?: return "Unknown firmware. Nothing was installed."
        firmwareCancel = false
        firmwareJob = scope.launch {
            runFirmware(client, distribution.name, distribution.repo, info["hardware_target"].orEmpty())
        }
        return "Started updating ${distribution.name} in the background. It downloads, uploads over Bluetooth, then the Flipper installs it and restarts."
    }

    fun cancelFirmware() {
        firmwareCancel = true
        firmwareJob?.cancel()
        firmwareStatus = "Cancelled"
        onRefreshForeground()
    }

    fun reset(firmwareCompleted: Boolean) {
        firmwareNotice = null
        if (!firmwareCompleted) {
            firmwareCancel = true
            firmwareJob?.cancel()
            firmwareStatus = "idle"
        }
    }

    private suspend fun runFirmware(
        client: FlipperRpcClient,
        name: String,
        repo: String,
        hardwareTarget: String,
    ) {
        try {
            publishStatus("Checking $name")
            val (tag, url) = withContext(Dispatchers.IO) { latestPackage(repo) }
            if (cancelled()) return
            publishStatus("Downloading $tag")
            val bytes = withContext(Dispatchers.IO) { downloadFromGitHub(url) }
            if (cancelled()) return
            val pkg = withContext(Dispatchers.Default) {
                FirmwareUpdatePackage.parse(tag, TarGz.extract(bytes))
            }
            if (hardwareTarget.isNotEmpty() && pkg.target.isNotEmpty() && hardwareTarget != pkg.target) {
                publishStatus("The package is for hardware target ${pkg.target}, this Flipper is target $hardwareTarget")
                return
            }
            val power = pipe.powerInfo()
            val charging = (power["charge_state"] ?: power["charge.state"]) == "charging"
            val level = (power["charge_level"] ?: power["charge.level"])?.toIntOrNull()
            if (level != null && level < 30 && !charging) {
                publishStatus("Battery is at $level%. Charge to at least 30% or plug it in first.")
                return
            }
            val storage = pipe.storageInfo("/ext")
            val needed = pkg.totalBytes + pkg.totalBytes / 5
            if (storage.freeSpace < needed.toULong()) {
                publishStatus("Not enough SD space for the update.")
                return
            }
            if (cancelled()) return
            val folder = "/ext/update/${pkg.folder}"
            client.makeDirectories(folder)
            for (file in pkg.files) {
                if (cancelled()) return
                publishStatus("Uploading ${file.path}")
                client.write("$folder/${file.path}", file.data)
            }
            if (cancelled()) return
            publishStatus("Staging")
            when (val result = client.requestUpdate(pkg.manifestPath)) {
                is FlipperUpdateResult.Rejected -> publishStatus("Update rejected: ${result.why}")
                FlipperUpdateResult.Ok -> {
                    publishStatus("Restarting the Flipper into the updater")
                    client.rebootIntoUpdater()
                    onDropAfterFirmware()
                }
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            publishStatus("Cancelled")
            throw error
        } catch (error: Exception) {
            publishStatus(error.message ?: "Update failed")
        }
    }

    internal suspend fun latestPackage(repo: String): Pair<String, String> {
        val body = downloadFromGitHub(
            "https://api.github.com/repos/$repo/releases/latest",
            accept = "application/vnd.github+json",
            allowApi = true,
        )
        val root = JSONObject(body.decodeToString())
        val tag = root.optString("tag_name").ifEmpty { "release" }
        val assets = root.optJSONArray("assets") ?: throw IllegalStateException("No update package for $tag")
        for (index in 0 until assets.length()) {
            val asset = assets.getJSONObject(index)
            val assetName = asset.optString("name").lowercase()
            if (!assetName.contains("update") || !assetName.endsWith(".tgz") || !assetName.contains("f7")) continue
            val link = asset.optString("browser_download_url")
            val uri = runCatching { URI(link) }.getOrNull() ?: continue
            if (GitHubHostGuard.isAllowedFirmwareUri(uri)) return tag to link
        }
        throw IllegalStateException("No update package for $tag")
    }

    internal suspend fun downloadFromGitHub(
        url: String,
        accept: String? = null,
        allowApi: Boolean = false,
    ): ByteArray {
        fun allowed(uri: URI): Boolean =
            GitHubHostGuard.isAllowedFirmwareUri(uri) || (allowApi && GitHubHostGuard.isAllowedApiUri(uri))
        var current = url
        repeat(5) {
            val uri = runCatching { URI(current) }.getOrNull()
                ?: throw IllegalStateException("Invalid firmware URL")
            if (!allowed(uri)) {
                throw IllegalStateException("Refused firmware host: ${uri.host ?: current}")
            }
            val headers = buildMap {
                put("User-Agent", "FlipperHero")
                if (accept != null) put("Accept", accept)
            }
            val response = http.requestNoRedirects(current, headers)
            when (response.status) {
                in 200..299 -> return response.body
                301, 302, 303, 307, 308 -> {
                    val location = response.location?.trim().orEmpty()
                    if (location.isEmpty()) throw IllegalStateException("Redirect without location")
                    val resolved = uri.resolve(location)
                    if (!allowed(resolved)) {
                        throw IllegalStateException("Refused redirect host: ${resolved.host ?: location}")
                    }
                    current = resolved.toString()
                }
                else -> throw IllegalStateException("Download failed (${response.status})")
            }
        }
        throw IllegalStateException("Too many firmware redirects")
    }

    private fun cancelled(): Boolean {
        if (!firmwareCancel && firmwareJob?.isActive != false) return false
        publishStatus("Cancelled")
        return true
    }

    private fun publishStatus(value: String) {
        firmwareStatus = value
        onRefreshForeground()
    }
}
