package hero.flipper.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import hero.flipper.agent.FlipperControlling
import hero.flipper.app.nav.HeroNav
import hero.flipper.app.nav.HeroSection
import hero.flipper.kit.FlipperDirEntry
import hero.flipper.kit.FlipperPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class FilesController(
    private val localize: (String, Array<out Any>) -> String,
    private val formatSize: (ULong) -> String,
    private val scope: CoroutineScope,
    private val pipe: FlipperControlling,
    private val nav: HeroNav,
    private val getConnected: () -> Boolean,
) {
    var filePath by mutableStateOf("/ext")
    val fileEntries = mutableStateListOf<FlipperDirEntry>()
    var fileSpace by mutableStateOf("")
    var fileError by mutableStateOf<String?>(null)
    var fileLoading by mutableStateOf(false)
    var fileStorageFraction by mutableStateOf<Float?>(null)
    var previewTitle by mutableStateOf("")
    var previewText by mutableStateOf("")

    fun refreshFiles() {
        if (!getConnected()) return
        val requestedPath = filePath
        scope.launch {
            fileLoading = true
            fileError = null
            try {
                val entries = pipe.list(requestedPath).sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
                if (filePath != requestedPath) return@launch
                fileEntries.clear()
                fileEntries.addAll(entries)
                if (requestedPath == "/ext") {
                    val info = pipe.storageInfo("/ext")
                    fileSpace = localize(
                        "%@ free of %@",
                        arrayOf(
                            formatSize(info.freeSpace),
                            formatSize(info.totalSpace),
                        ),
                    )
                    fileStorageFraction = if (info.totalSpace == 0uL) null
                    else (info.totalSpace - info.freeSpace).toFloat() / info.totalSpace.toFloat()
                }
            } catch (error: Exception) {
                fileError = error.message
            } finally {
                fileLoading = false
            }
        }
    }

    fun openEntry(entry: FlipperDirEntry) {
        val path = FlipperPath.join(filePath, entry.name)
        if (entry.isDirectory) {
            filePath = path
            fileEntries.clear()
            refreshFiles()
            return
        }
        val sizeBytes = entry.size.toLong()
        if (sizeBytes > 32L * 1024L) {
            previewTitle = entry.name
            previewText = localize("File is %u bytes. Only files up to 32 KB are shown here.", arrayOf(sizeBytes))
            nav.select(HeroSection.Files)
            nav.pushFilePreview()
            return
        }
        scope.launch {
            try {
                val bytes = pipe.read(path, 32 * 1024)
                previewTitle = entry.name
                previewText = previewOf(bytes)
                nav.select(HeroSection.Files)
                nav.pushFilePreview()
            } catch (error: Exception) {
                fileError = error.message
            }
        }
    }

    fun popDirectory(): Boolean {
        if (filePath == "/ext" || filePath == "/") return false
        val parent = FlipperPath.parent(filePath)
        filePath = if (parent == "/") "/ext" else parent
        fileEntries.clear()
        refreshFiles()
        return true
    }

    fun reset() {
        filePath = "/ext"
        fileEntries.clear()
        fileSpace = ""
        fileError = null
        fileLoading = false
        fileStorageFraction = null
        previewTitle = ""
        previewText = ""
        nav.clearFilesPreview()
    }

    private fun previewOf(bytes: ByteArray): String {
        val text = bytes.toString(Charsets.UTF_8)
        val printable = text.count { it == '\n' || it == '\t' || it.code in 32..126 }
        if (text.isEmpty() || printable * 10 < text.length * 8) {
            return localize("Binary file, %lld bytes.", arrayOf(bytes.size.toLong()))
        }
        return text
    }
}
