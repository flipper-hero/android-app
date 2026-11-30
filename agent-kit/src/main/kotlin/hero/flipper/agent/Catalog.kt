package hero.flipper.agent

import java.net.URI
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

data class CatalogApp(
    val id: String,
    val alias: String,
    val name: String,
    val version: String,
    val versionID: String,
    val summary: String,
    val categoryID: String,
)

sealed class CatalogError(message: String) : Exception(message) {
    class Http(code: Int) : CatalogError(L("App catalog returned HTTP %lld", code))
    class Malformed : CatalogError(L("Unexpected response from the app catalog"))
    class NotFound(query: String) : CatalogError(L("No app found for '%@'", query))
    class TooLarge(n: Int) : CatalogError(L("Download is %lld bytes, which is above the limit", n))
}

class FapHubClient(
    private val http: HttpClient,
    val base: String = "https://catalog.flipperzero.one/api/v0",
) {
    suspend fun search(query: String, api: String, target: String = "f7", limit: Int = 8): List<CatalogApp> {
        val url = "$base/application?query=${enc(query)}&limit=$limit&api=${enc(api)}&target=$target"
        return parseApps(get(url))
    }

    suspend fun categories(api: String, target: String = "f7"): Map<String, String> {
        val data = get("$base/category?api=${enc(api)}&target=$target")
        val raw = JSONArray(data.decodeToString())
        val out = LinkedHashMap<String, String>()
        for (i in 0 until raw.length()) {
            val item = raw.getJSONObject(i)
            val id = item.optString("_id", "")
            val name = item.optString("name", "")
            if (id.isNotEmpty() && name.isNotEmpty()) out.putIfAbsent(id, name)
        }
        return out
    }

    suspend fun downloadBuild(versionID: String, api: String, target: String = "f7"): ByteArray {
        val data = get("$base/application/version/$versionID/build/compatible?target=$target&api=${enc(api)}")
        if (data.size > maxDownloadBytes) throw CatalogError.TooLarge(data.size)
        if (data.size < 4 || data[0] != 0x7F.toByte() || data[1] != 0x45.toByte() || data[2] != 0x4C.toByte() || data[3] != 0x46.toByte()) {
            throw CatalogError.Malformed()
        }
        return data
    }

    private suspend fun get(url: String): ByteArray {
        val response = http.request(url, mapOf("User-Agent" to "FlipperHero"))
        if (response.status !in 200..299) throw CatalogError.Http(response.status)
        return response.body
    }

    companion object {
        const val maxDownloadBytes = 4 * 1024 * 1024
        fun parseApps(data: ByteArray): List<CatalogApp> {
            val raw = try { JSONArray(data.decodeToString()) } catch (_: Exception) { throw CatalogError.Malformed() }
            val out = ArrayList<CatalogApp>()
            for (i in 0 until raw.length()) {
                val item = raw.optJSONObject(i) ?: continue
                val id = item.optString("_id", "")
                val version = item.optJSONObject("current_version") ?: continue
                val versionID = version.optString("_id", "")
                if (id.isEmpty() || versionID.isEmpty()) continue
                out.add(
                    CatalogApp(
                        id = id,
                        alias = item.optString("alias", ""),
                        name = version.optString("name", item.optString("alias", "app")),
                        version = version.optString("version", "?"),
                        versionID = versionID,
                        summary = version.optString("short_description", ""),
                        categoryID = item.optString("category_id", ""),
                    ),
                )
            }
            return out
        }

        private fun enc(value: String) = URLEncoder.encode(value, Charsets.UTF_8)
    }
}

object GitHubHostGuard {
    fun isAllowedRawUri(uri: URI): Boolean {
        val host = uri.host?.lowercase() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null) return false
        return host == "raw.githubusercontent.com" || host == "github.com"
    }

    fun isAllowedFirmwareUri(uri: URI): Boolean {
        val host = uri.host?.lowercase() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null) return false
        return host == "github.com" || host == "raw.githubusercontent.com" || host.endsWith(".githubusercontent.com")
    }

    fun isAllowedApiUri(uri: URI): Boolean {
        val host = uri.host?.lowercase() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null) return false
        return host == "api.github.com"
    }
}

class GitHubClient(
    private val http: HttpClient,
    private val token: String? = null,
) {
    data class Hit(val repository: String, val path: String, val rawURL: String)

    suspend fun searchCode(query: String, fileExtension: String?, limit: Int = 8): List<Hit> {
        if (!token.isNullOrBlank()) {
            return searchCodeAuthenticated(query, fileExtension, token, limit)
        }
        return searchPublicFlipperRepos(query, fileExtension, limit)
    }

    private suspend fun searchCodeAuthenticated(query: String, fileExtension: String?, authToken: String, limit: Int): List<Hit> {
        var q = query
        if (!fileExtension.isNullOrEmpty()) q += " extension:$fileExtension"
        val url = "https://api.github.com/search/code?q=${URLEncoder.encode(q, Charsets.UTF_8)}&per_page=$limit"
        val response = http.request(
            url,
            mapOf(
                "Accept" to "application/vnd.github+json",
                "User-Agent" to "FlipperHero",
                "Authorization" to "Bearer $authToken",
            ),
        )
        if (response.status !in 200..299) throw CatalogError.Http(response.status)
        val root = try { JSONObject(response.body.decodeToString()) } catch (_: Exception) { throw CatalogError.Malformed() }
        val items = root.optJSONArray("items") ?: throw CatalogError.Malformed()
        val hits = ArrayList<Hit>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val path = item.optString("path", "")
            val repo = item.optJSONObject("repository")?.optString("full_name", "") ?: ""
            val html = item.optString("html_url", "")
            if (path.isEmpty() || repo.isEmpty() || html.isEmpty()) continue
            val raw = rawUrlFromHtml(html) ?: continue
            hits.add(Hit(repo, path, raw))
        }
        return hits
    }

    /** Searches public Flipper repositories + recursive git trees without requiring GitHub auth. */
    private suspend fun searchPublicFlipperRepos(query: String, fileExtension: String?, limit: Int): List<Hit> {
        val terms = query.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        val ext = fileExtension?.trim('.', ' ')?.lowercase()
        val repos = candidateRepos(terms, ext)
        val scored = ArrayList<Pair<Int, Hit>>()
        for ((repo, branch) in repos.take(3)) {
            val paths = try { fetchTreePaths(repo, branch) } catch (_: Exception) { emptyList() }
            for (path in paths) {
                if (!ext.isNullOrEmpty() && !path.lowercase().endsWith(".$ext")) continue
                val lowerPath = path.lowercase()
                val matchCount = terms.count { lowerPath.contains(it) }
                if (terms.isNotEmpty() && matchCount == 0) continue
                val score = (if (matchCount == terms.size) 100 else 0) + matchCount * 10 - minOf(path.length / 10, 9)
                val raw = rawUrl(repo, branch, path) ?: continue
                scored.add(score to Hit(repo, path, raw))
            }
        }
        return scored.sortedWith { lhs, rhs ->
            if (lhs.first != rhs.first) rhs.first.compareTo(lhs.first) else lhs.second.path.compareTo(rhs.second.path)
        }.take(limit).map { it.second }
    }

    private suspend fun candidateRepos(terms: List<String>, fileExtension: String?): List<Pair<String, String>> {
        val candidates = ArrayList<Pair<String, String>>()
        val seen = HashSet<String>()
        fun append(repo: String, branch: String) {
            if (seen.add(repo)) candidates.add(repo to branch)
        }
        if (fileExtension == "ir") append("UberGuidoZ/Flipper-IRDB", "main")
        append("UberGuidoZ/Flipper", "main")

        val q = (terms + "flipperzero").joinToString(" ")
        val url = "https://api.github.com/search/repositories?q=${URLEncoder.encode(q, Charsets.UTF_8)}&sort=stars&per_page=4"
        val response = http.request(
            url,
            mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "FlipperHero"),
        )
        if (response.status in 200..299) {
            val root = try { JSONObject(response.body.decodeToString()) } catch (_: Exception) { null }
            val items = root?.optJSONArray("items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val fullName = item.optString("full_name", "")
                    if (fullName.isEmpty()) continue
                    val branch = item.optString("default_branch", "main").ifEmpty { "main" }
                    append(fullName, branch)
                }
            }
        } else if (response.status == 403 || response.status == 429 || response.status >= 500) {
            throw CatalogError.Http(response.status)
        }
        return candidates
    }

    private suspend fun fetchTreePaths(repo: String, branch: String): List<String> {
        val uri = try { URI("https", "api.github.com", "/repos/$repo/git/trees/$branch", "recursive=1", null) } catch (_: Exception) { return emptyList() }
        val response = http.request(
            uri.toASCIIString(),
            mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "FlipperHero"),
        )
        if (response.status !in 200..299 || response.body.size > maxTreeBytes) return emptyList()
        val root = try { JSONObject(response.body.decodeToString()) } catch (_: Exception) { return emptyList() }
        val tree = root.optJSONArray("tree") ?: return emptyList()
        val out = ArrayList<String>(tree.length())
        for (i in 0 until tree.length()) {
            val entry = tree.optJSONObject(i) ?: continue
            if (entry.optString("type", "") != "blob") continue
            val path = entry.optString("path", "")
            if (path.isNotEmpty()) out.add(path)
        }
        return out
    }

    suspend fun fetchRaw(urlString: String): ByteArray {
        var current = try { URI(urlString) } catch (_: Exception) { throw CatalogError.Malformed() }
        if (!GitHubHostGuard.isAllowedRawUri(current)) throw CatalogError.Malformed()
        repeat(maxRedirects + 1) {
            val response = http.requestNoRedirects(
                current.toASCIIString(),
                mapOf("User-Agent" to "FlipperHero"),
            )
            if (response.status in 300..399) {
                val loc = response.location ?: throw CatalogError.Http(response.status)
                val next = try { current.resolve(loc) } catch (_: Exception) { throw CatalogError.Malformed() }
                if (!GitHubHostGuard.isAllowedRawUri(next)) throw CatalogError.Malformed()
                current = next
                return@repeat
            }
            if (response.status !in 200..299) throw CatalogError.Http(response.status)
            if (response.body.size > maxDownloadBytes) throw CatalogError.TooLarge(response.body.size)
            return response.body
        }
        throw CatalogError.Malformed()
    }

    companion object {
        const val maxDownloadBytes = 1024 * 1024
        const val maxTreeBytes = 8 * 1024 * 1024
        private const val maxRedirects = 5

        fun rawUrl(repo: String, branch: String, path: String): String? = try {
            URI("https", "raw.githubusercontent.com", "/$repo/$branch/$path", null).toASCIIString()
        } catch (_: Exception) {
            null
        }

        fun rawUrlFromHtml(html: String): String? {
            val uri = try { URI(html) } catch (_: Exception) { return null }
            if (!uri.host.equals("github.com", ignoreCase = true)) return null
            val parts = (uri.path ?: "").split('/').filter { it.isNotEmpty() }
            if (parts.size < 5 || parts[2] != "blob") return null
            val repo = "${parts[0]}/${parts[1]}"
            val branch = parts[3]
            val filePath = parts.drop(4).joinToString("/")
            return rawUrl(repo, branch, filePath)
        }
    }
}
