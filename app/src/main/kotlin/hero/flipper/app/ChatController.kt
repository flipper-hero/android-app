package hero.flipper.app

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import hero.flipper.agent.AgentEvent
import hero.flipper.agent.AgentSession
import hero.flipper.agent.AuditDecision
import hero.flipper.agent.DeviceProfile
import hero.flipper.agent.EngagementState
import hero.flipper.agent.FlipperControlling
import hero.flipper.agent.ToolCall
import hero.flipper.agent.ToolExecutor
import hero.flipper.agent.ToolResultKind
import hero.flipper.app.nav.HeroNav
import hero.flipper.app.nav.HeroSection
import hero.flipper.kit.FlipperPath
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject

internal class ChatController(
    private val context: Context? = null,
    private val scope: CoroutineScope,
    private val pipe: FlipperControlling,
    private val nav: HeroNav,
    private val trackEvent: (UsageAnalytics.Event) -> Unit,
    private val speakText: (String) -> Unit,
    private val localize: (String) -> String = { it },
    private val permissionCheck: (String, Context) -> Boolean,
    private val getRequestPermissions: () -> ((Array<String>, () -> Unit) -> Unit)?,
    private val getOpenCamera: () -> (() -> Unit)?,
    private val getConnected: () -> Boolean,
    private val getKeyStored: () -> Boolean,
    private val getProvider: () -> String,
    private val getModelId: () -> String,
    private val getReadAloud: () -> Boolean,
    private val getProfile: () -> DeviceProfile?,
    private val getEngagement: () -> EngagementState,
    private val createSession: (onProfileRefreshed: (DeviceProfile) -> Unit) -> AgentSession,
    private val createExecutor: (AuditDecision) -> ToolExecutor,
    private val onProfileRefreshed: (DeviceProfile) -> Unit,
    private val onStatusMessage: (String?) -> Unit,
    private val onRefreshForeground: () -> Unit,
    private val onRefreshDevice: suspend () -> Unit,
) {
    val transcript = mutableStateListOf<Transcript>()
    var draft by mutableStateOf("")
    var busy by mutableStateOf(false)
    var photoAttached by mutableStateOf(false)
    var shortcutKind by mutableStateOf<HeroShortcut?>(null)
    val shortcutFiles = mutableStateListOf<String>()
    var shortcutStatus by mutableStateOf<String?>(null)
    var shortcutButton by mutableStateOf("")
    var activeOperation by mutableStateOf<String?>(null)
    var voiceContext: Context? = null

    private var pendingImage: ByteArray? = null
    private var session: AgentSession? = null
    private var chatJob: Job? = null
    private var voice: VoiceInput? = null

    fun sendDraft() {
        val trimmed = draft.trim()
        val images = pendingImage?.let { listOf(it) } ?: emptyList()
        if ((trimmed.isEmpty() && images.isEmpty()) || busy || !getConnected() || !getKeyStored()) return
        val text = if (trimmed.isEmpty()) localize("What is this?") else trimmed
        draft = ""
        pendingImage = null
        photoAttached = false
        transcript.add(Transcript("user", text, photo = images.isNotEmpty()))
        busy = true
        val requestProvider = getProvider()
        val requestModel = getModelId()
        chatJob = scope.launch {
            try {
                val reply = agent().send(text, images) { event ->
                    when (event) {
                        is AgentEvent.ToolStarted -> transcript.add(
                            Transcript("tool", event.summary, tool = event.name, status = "running"),
                        )
                        is AgentEvent.ToolFinished -> {
                            val status = event.result.kind.name
                            val cleanOutput = stripUntrustedMarkers(event.result.content)
                            val row = Transcript(
                                kind = "tool",
                                text = event.summary,
                                tool = event.name,
                                status = status,
                                output = cleanOutput,
                            )
                            val index = transcript.indexOfLast { it.kind == "tool" && it.tool == event.name && it.status == "running" }
                            if (index >= 0) transcript[index] = row else transcript.add(row)
                            if (event.result.kind == ToolResultKind.ok) noteOperation(event.name, event.arguments)
                        }
                    }
                }
                transcript.add(Transcript("assistant", reply, provider = requestProvider, model = requestModel))
                trackEvent(UsageAnalytics.Event.agent_completed)
                if (getReadAloud() && reply.isNotBlank()) speakText(reply)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                trackEvent(UsageAnalytics.Event.agent_failed)
                transcript.add(Transcript("error", error.message ?: "The model did not reply."))
            } finally {
                busy = false
                if (chatJob?.isCompleted == true) chatJob = null
            }
        }
    }

    fun cancelChat() {
        chatJob?.cancel()
        chatJob = null
        busy = false
        for (index in transcript.indices) {
            val row = transcript[index]
            if (row.kind == "tool" && row.status == "running") {
                transcript[index] = row.copy(status = "denied")
            }
        }
    }

    fun newChat() {
        if (busy) return
        session = null
        transcript.clear()
        draft = ""
        clearPhoto()
    }

    fun resetSession() {
        session = null
    }

    fun updateEngagement(state: EngagementState) {
        session?.updateEngagement(state)
    }

    fun updateProfile(profile: DeviceProfile?) {
        if (profile != null) session?.updateProfile(profile)
    }

    fun openShortcut(kind: HeroShortcut) {
        shortcutStatus = null
        when (kind) {
            HeroShortcut.Ask -> nav.select(HeroSection.Agent)
            HeroShortcut.Battery -> {
                nav.select(HeroSection.Device)
                if (getConnected()) scope.launch { onRefreshDevice() }
            }
            HeroShortcut.Stop -> {
                nav.select(HeroSection.Device)
                if (getConnected()) runShortcutTool("stop_app", "{}")
                else shortcutStatus = "Connect to a Flipper first."
            }
            HeroShortcut.Emulate, HeroShortcut.Send -> {
                if (getConnected()) {
                    shortcutKind = kind
                    shortcutFiles.clear()
                    loadShortcutFiles()
                } else {
                    nav.select(HeroSection.Device)
                    shortcutStatus = "Connect to a Flipper first."
                }
            }
        }
    }

    fun closeShortcut() {
        shortcutKind = null
        shortcutFiles.clear()
        shortcutStatus = null
        shortcutButton = ""
    }

    fun loadShortcutFiles() {
        val kind = shortcutKind ?: return
        val folders = if (kind == HeroShortcut.Emulate) {
            listOf("/ext/nfc", "/ext/lfrfid", "/ext/ibutton")
        } else {
            listOf("/ext/subghz", "/ext/infrared")
        }
        scope.launch {
            shortcutFiles.clear()
            for (folder in folders) {
                val entries = runCatching { pipe.list(folder) }.getOrNull() ?: continue
                shortcutFiles.addAll(entries.filter { !it.isDirectory }.map { FlipperPath.join(folder, it.name) })
            }
            if (shortcutFiles.isEmpty()) shortcutStatus = "No saved files found."
        }
    }

    fun selectShortcutFile(path: String) {
        if (path !in shortcutFiles) return
        val tool = when (path.substringAfterLast('.').lowercase()) {
            "nfc" -> "emulate_nfc"
            "rfid" -> "emulate_rfid"
            "ibtn" -> "emulate_ibutton"
            "sub" -> "transmit_subghz"
            "ir" -> "transmit_infrared"
            else -> return
        }
        val args = JSONObject().put("path", path)
        if (tool == "transmit_infrared") args.put("button", shortcutButton.trim())
        closeShortcut()
        runShortcutTool(tool, args.toString())
    }

    fun listen() {
        val ctx = context ?: return
        val host = voiceContext ?: ctx
        if (!permissionCheck(android.Manifest.permission.RECORD_AUDIO, host)) {
            getRequestPermissions()?.invoke(arrayOf(android.Manifest.permission.RECORD_AUDIO)) { listen() }
            return
        }
        val input = voice ?: try {
            VoiceInput(ctx).also { voice = it }
        } catch (error: Exception) {
            onStatusMessage(error.message ?: "Speech input is unavailable")
            return
        }
        input.listen({ heard -> draft = heard }, { onStatusMessage(it) })
    }

    fun stopVoice() {
        voice?.stop()
    }

    fun capturePhoto() {
        val host = voiceContext ?: context ?: return
        if (!permissionCheck(android.Manifest.permission.CAMERA, host)) {
            getRequestPermissions()?.invoke(arrayOf(android.Manifest.permission.CAMERA)) { capturePhoto() }
            return
        }
        getOpenCamera()?.invoke()
    }

    fun attachPhoto(bitmap: Bitmap) {
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, stream)
        attachPhotoBytes(stream.toByteArray())
    }

    fun attachPhotoBytes(bytes: ByteArray) {
        pendingImage = bytes
        photoAttached = true
    }

    fun clearPhoto() {
        pendingImage = null
        photoAttached = false
    }

    fun resetOnDisconnect() {
        cancelChat()
        session = null
        shortcutKind = null
        shortcutFiles.clear()
        shortcutStatus = null
        shortcutButton = ""
        activeOperation = null
    }

    fun shutdown() {
        voice?.destroy()
        voice = null
    }

    private fun runShortcutTool(tool: String, arguments: String) {
        scope.launch {
            val result = createExecutor(AuditDecision.shortcut).execute(ToolCall("shortcut", tool, arguments))
            shortcutStatus = stripUntrustedMarkers(result.content).take(700)
            if (result.kind == ToolResultKind.ok) noteOperation(tool, arguments)
        }
    }

    private fun noteOperation(tool: String, arguments: String) {
        activeOperation = when (tool) {
            "emulate_nfc", "emulate_rfid", "emulate_ibutton" -> {
                val name = runCatching { JSONObject(arguments).getString("path").substringAfterLast('/') }.getOrDefault("card or key")
                "Emulating $name"
            }
            "stop_app" -> null
            else -> return
        }
        onRefreshForeground()
    }

    private fun agent(): AgentSession {
        session?.let { return it }
        return createSession { refreshed ->
            onProfileRefreshed(refreshed)
            session?.updateProfile(refreshed)
        }.also { session = it }
    }

    internal companion object {
        val MARKER_LINES = Regex("(?m)^<<<(?:END_)?UNTRUSTED_[^>]+>>>\\s*\\n?")

        fun stripUntrustedMarkers(content: String): String =
            content.replace(MARKER_LINES, "").trim()
    }
}
