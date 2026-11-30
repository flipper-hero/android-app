package hero.flipper.agent

import org.json.JSONObject

data class FirmwareDistribution(val name: String, val repo: String, val notes: String) {
    val releasesURL: String get() = "https://github.com/$repo/releases"
}

object FirmwareCatalog {
    val known = listOf(
        FirmwareDistribution("Momentum", "Next-Flip/Momentum-Firmware", L("Feature-rich fork with asset packs and extra apps")),
        FirmwareDistribution("Unleashed", "DarkFlippers/unleashed-firmware", L("Region-unlocked fork, large protocol set")),
        FirmwareDistribution("RogueMaster", "RogueMaster/flipperzero-firmware-wPlugins", L("Unleashed-based, ships a very large app bundle")),
        FirmwareDistribution("Xtreme", "Flipper-XFW/Xtreme-Firmware", L("Predecessor of Momentum, archived")),
        FirmwareDistribution("Official", "flipperdevices/flipperzero-firmware", L("Stock firmware from Flipper Devices")),
    )

    fun identify(fork: String?, version: String?): FirmwareDistribution? {
        val haystack = listOfNotNull(fork, version).joinToString(" ").lowercase()
        if (haystack.isEmpty()) return null
        known.firstOrNull { haystack.contains(it.name.lowercase()) }?.let { return it }
        if (haystack.contains("mntm")) return known.first { it.name == "Momentum" }
        if (haystack.contains("unlshd") || haystack.contains("unleashed")) return known.first { it.name == "Unleashed" }
        if (haystack.contains("rm ") || haystack.contains("roguemaster")) return known.first { it.name == "RogueMaster" }
        return null
    }
}

data class FirmwareStatus(
    val distribution: FirmwareDistribution,
    val installedVersion: String,
    val latestRelease: String?,
    val updateAvailable: Boolean?,
) {
    val summary: String
        get() {
            val latest = latestRelease ?: return "${distribution.name} $installedVersion"
            return when (updateAvailable) {
                true -> L("%@ %@; %@ is available", distribution.name, installedVersion, latest)
                false -> L("%@ %@ is the newest release", distribution.name, installedVersion)
                null -> L("%@ %@ (dev build); newest release is %@", distribution.name, installedVersion, latest)
            }
        }
}

class FirmwareUpdateChecker(private val http: HttpClient) {
    suspend fun latestRelease(distribution: FirmwareDistribution): String? {
        val response = http.request(
            "https://api.github.com/repos/${distribution.repo}/releases/latest",
            mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "FlipperHero"),
        )
        if (response.status !in 200..299) return null
        val root = try { JSONObject(response.body.decodeToString()) } catch (_: Exception) { return null }
        return root.optString("tag_name", "").ifEmpty { root.optString("name", "").ifEmpty { null } }
    }

    suspend fun status(fork: String?, version: String?): FirmwareStatus? {
        val distribution = FirmwareCatalog.identify(fork, version) ?: return null
        val installed = version ?: "unknown"
        val latest = try { latestRelease(distribution) } catch (_: Exception) { null }
        return FirmwareStatus(distribution, installed, latest, compare(installed, latest))
    }

    companion object {
        fun compare(installed: String, latest: String?): Boolean? {
            if (latest.isNullOrEmpty()) return null
            val normalizedInstalled = installed.trim().lowercase()
            if (normalizedInstalled.isEmpty() || normalizedInstalled == "unknown") return null
            if (isDevBuild(normalizedInstalled)) return null
            val normalizedLatest = latest.trim().lowercase()
            if (normalizedInstalled == normalizedLatest) return false

            val left = numericVersionComponents(normalizedInstalled)
            val right = numericVersionComponents(normalizedLatest)
            if (left.isEmpty() || right.isEmpty()) return normalizedInstalled != normalizedLatest
            val count = maxOf(left.size, right.size)
            for (index in 0 until count) {
                val l = left.getOrElse(index) { 0 }
                val r = right.getOrElse(index) { 0 }
                if (l < r) return true
                if (l > r) return false
            }
            return false
        }

        private fun isDevBuild(normalized: String): Boolean {
            val tokens = normalized.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
            return tokens.any { token ->
                token == "dev" || token == "dirty" || token == "local" || token == "rc" ||
                    (token.startsWith("rc") && token.length > 2 && token.drop(2).all { it.isDigit() })
            }
        }

        private fun numericVersionComponents(normalized: String): List<Int> {
            val start = normalized.indexOfFirst { it.isDigit() }
            if (start < 0) return emptyList()
            val tail = normalized.substring(start)
            val out = ArrayList<Int>()
            for (token in tail.split('.', '-', '_')) {
                val digits = token.takeWhile { it.isDigit() }
                val parsed = digits.toIntOrNull() ?: break
                out.add(parsed)
            }
            return out
        }
    }
}
