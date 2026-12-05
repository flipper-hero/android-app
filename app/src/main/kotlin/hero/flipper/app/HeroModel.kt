package hero.flipper.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.core.content.ContextCompat
import hero.flipper.agent.AIModel
import hero.flipper.agent.AIProvider
import hero.flipper.agent.AgentSession
import hero.flipper.agent.AppControls
import hero.flipper.agent.AppSettingsSnapshot
import hero.flipper.agent.ApprovalGate
import hero.flipper.agent.ApprovalRequest
import hero.flipper.agent.ApprovalSettings
import hero.flipper.agent.AuditDecision
import hero.flipper.agent.AuditRecord
import hero.flipper.agent.AuditSink
import hero.flipper.agent.ChatMessage
import hero.flipper.agent.ChatRole
import hero.flipper.agent.CompletingClient
import hero.flipper.agent.DeviceProfile
import hero.flipper.agent.DeviceProfileStore
import hero.flipper.agent.EngagementState
import hero.flipper.agent.FapHubClient
import hero.flipper.agent.FileAuditLog
import hero.flipper.agent.FirmwareUpdateChecker
import hero.flipper.agent.GitHubClient
import hero.flipper.agent.LlmClient
import hero.flipper.agent.PayloadForge
import hero.flipper.agent.ProviderError
import hero.flipper.agent.RiskLevel
import hero.flipper.agent.ToolCall
import hero.flipper.agent.ToolExecutor
import hero.flipper.agent.ToolResultKind
import hero.flipper.agent.ToolSpec
import hero.flipper.agent.UrlHttp
import hero.flipper.app.nav.HeroNav
import hero.flipper.app.nav.HeroSection
import hero.flipper.kit.FlipperDirEntry
import hero.flipper.kit.FlipperKey
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

enum class HeroShortcut { Ask, Battery, Emulate, Send, Stop }

interface EditionRuntime {
    val hasCompanionDevice: Boolean get() = false
    fun edition(): hero.flipper.agent.AgentEdition
    fun onDeviceDisconnected() {}
    fun shutdown() {}
}

data class Transcript(
    val kind: String,
    val text: String,
    val tool: String = "",
    val status: String = "",
    val photo: Boolean = false,
    val provider: String = "",
    val model: String = "",
    val output: String = "",
)

class HeroModel(private val context: Context) : AppControls {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val analytics = UsageAnalytics(context)
    private val contentReports = ContentReports()
    private val prefs = HeroPrefs(context)
    private val secrets: ProviderSecrets? = try { ProviderSecrets(context) } catch (_: Exception) { null }
    private val http = UrlHttp()
    private val pipe = ActiveFlipper()
    internal val editionRuntime: EditionRuntime = createEditionRuntime(context, scope) { requestPermissions }
    private val fileAudit = FileAuditLog(File(context.filesDir, "audit.jsonl"))
    private val profileStore = DeviceProfileStore(File(context.filesDir, "profiles"))
    private val speaker = ReadAloud(context)
    private var loadedPrefs = false

    val nav = HeroNav()
    var usageAnalyticsEnabled by mutableStateOf(analytics.enabled)
        private set

    var yolo by mutableStateOf(false)
    var yoloAsksAfterReading by mutableStateOf(true)
    var autoApproveMedium by mutableStateOf(false)
    var autoConnect by mutableStateOf(true)
    var readAloud by mutableStateOf(false)
    var modelId by mutableStateOf("anthropic/claude-sonnet-4.5")
    var provider by mutableStateOf("openrouter")
    var apiBaseURL by mutableStateOf("https://openrouter.ai/api/v1")
    val availableModels = mutableStateListOf<AIModel>()
    var modelListStatus by mutableStateOf<String?>(null)
    var keyStored by mutableStateOf(false)
    var keyDraft by mutableStateOf("")
    var keySaving by mutableStateOf(false)
    var keyStatus by mutableStateOf<String?>(null)
    var engagement by mutableStateOf(EngagementState())
    val auditLines = mutableStateListOf<String>()
    var pending by mutableStateOf<ApprovalRequest?>(null)

    private var approvalWaiter: CompletableDeferred<Boolean>? = null
    private val approvalMutex = Mutex()
    private val audit = object : AuditSink {
        override suspend fun record(record: AuditRecord) {
            fileAudit.record(record)
            withContext(Dispatchers.Main) {
                auditLines.add(0, "${record.tool} ${record.decision.name} ${record.summary}")
                while (auditLines.size > 50) auditLines.removeAt(auditLines.lastIndex)
            }
        }
        override suspend fun recent(limit: Int) = fileAudit.recent(limit)
    }

    private val gate = ApprovalGate { request ->
        approvalMutex.withLock {
            val waiter = CompletableDeferred<Boolean>()
            withContext(Dispatchers.Main.immediate) {
                pending = request
                nav.showApproval()
                approvalWaiter = waiter
            }
            try {
                waiter.await()
            } finally {
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    if (approvalWaiter === waiter) {
                        pending = null
                        approvalWaiter = null
                        nav.denyApproval()
                    }
                }
            }
        }
    }

    private val llm = object : LlmClient {
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
            val key = secrets?.read(provider) ?: throw ProviderError.MissingKey()
            if (modelId.isBlank()) throw ProviderError.MissingModel()
            val chosen = AIProvider.from(provider) ?: AIProvider.OpenRouter
            return CompletingClient(http, key, modelId, chosen, apiBaseURL).complete(messages, tools)
        }
    }

    private val deviceController: DeviceController = DeviceController(
        context = context,
        scope = scope,
        pipe = pipe,
        profileStore = profileStore,
        getAutoConnect = { autoConnect },
        onSavePrefs = { savePrefs() },
        onStartForeground = { startForeground() },
        onConnectedRefreshExtras = {
            if (nav.section == HeroSection.Files) filesController.refreshFiles()
            if (shortcutKind == HeroShortcut.Emulate || shortcutKind == HeroShortcut.Send) {
                chatController.loadShortcutFiles()
            }
        },
        onCheckFirmwareNotice = { client, info, uid ->
            firmwareController.checkNotice(client = client, info = info, hardwareUID = uid)
        },
        onProfileUpdated = { updated -> chatController.updateProfile(updated) },
        onDropped = { firmwareCompleted -> handleDropCleanup(firmwareCompleted) },
    )

    private val remoteController: RemoteController = RemoteController(
        scope = scope,
        pipe = pipe,
        getConnected = { connected },
        getRpc = { deviceController.rpc },
    )

    private val filesController: FilesController = FilesController(
        localize = { key, args -> Catalog.text(context, key, *args) },
        formatSize = { bytes -> formatBytes(context, bytes) },
        scope = scope,
        pipe = pipe,
        nav = nav,
        getConnected = { connected },
    )

    private val chatController: ChatController = ChatController(
        context = context,
        scope = scope,
        pipe = pipe,
        nav = nav,
        trackEvent = { analytics.event(it) },
        speakText = { speaker.speak(it) },
        localize = { key -> Catalog.text(context, key) },
        permissionCheck = { perm, host -> deviceController.permission(perm, host) },
        getRequestPermissions = { requestPermissions },
        getOpenCamera = { openCamera },
        getConnected = { canChat },
        getKeyStored = { keyStored },
        getProvider = { provider },
        getModelId = { modelId },
        getReadAloud = { readAloud },
        getProfile = { profile },
        getEngagement = { engagement },
        createSession = { onProfileRefreshed ->
            val executor = newExecutor(AuditDecision.approved)
            executor.onProfileRefreshed = { refreshed ->
                if (refreshed.deviceName.isNotEmpty()) deviceController.deviceTitle = refreshed.deviceName
                deviceController.profile = refreshed
                onProfileRefreshed(refreshed)
            }
            AgentSession(llm, executor, editionRuntime.edition(), profile = profile, engagement = engagement)
        },
        createExecutor = { approvedAs -> newExecutor(approvedAs) },
        onProfileRefreshed = { refreshed -> deviceController.profile = refreshed },
        onStatusMessage = { msg -> statusMessage = msg },
        onRefreshForeground = { refreshForeground() },
        onRefreshDevice = { deviceController.refreshDevice() },
    )

    private val firmwareController: FirmwareController = FirmwareController(
        localize = { key -> Catalog.text(context, key) },
        scope = scope,
        http = http,
        pipe = pipe,
        getConnected = { connected },
        getRpc = { deviceController.rpc },
        getDeviceUID = { deviceController.deviceUID },
        onRefreshForeground = { refreshForeground() },
        onDropAfterFirmware = { deviceController.drop(reconnect = false, firmwareCompleted = true) },
    )

    init {
        scope.launch { restore() }
    }

    // Preserved as a harmless compatibility method for existing UI/instrumentation tests.
    fun touch() {}

    // Device state delegates
    internal val activeRpc: hero.flipper.kit.FlipperRpcClient? get() = deviceController.rpc
    var connection: String
        get() = deviceController.connection
        set(value) { deviceController.connection = value }
    var connected: Boolean
        get() = deviceController.connected
        set(value) { deviceController.connected = value }
    val canChat: Boolean
        get() = connected || editionRuntime.hasCompanionDevice
    var scanning: Boolean
        get() = deviceController.scanning
        set(value) { deviceController.scanning = value }
    var deviceTitle: String
        get() = deviceController.deviceTitle
        set(value) { deviceController.deviceTitle = value }
    var firmwareLine: String
        get() = deviceController.firmwareLine
        set(value) { deviceController.firmwareLine = value }
    var firmwareCommit: String
        get() = deviceController.firmwareCommit
        set(value) { deviceController.firmwareCommit = value }
    var profile: DeviceProfile?
        get() = deviceController.profile
        set(value) { deviceController.profile = value }
    var batterySummary: String
        get() = deviceController.batterySummary
        set(value) { deviceController.batterySummary = value }
    var batteryFraction: Float?
        get() = deviceController.batteryFraction
        set(value) { deviceController.batteryFraction = value }
    var batteryCharging: Boolean
        get() = deviceController.batteryCharging
        set(value) { deviceController.batteryCharging = value }
    var sdSummary: String
        get() = deviceController.sdSummary
        set(value) { deviceController.sdSummary = value }
    var sdFraction: Float?
        get() = deviceController.sdFraction
        set(value) { deviceController.sdFraction = value }
    var statusMessage: String?
        get() = deviceController.statusMessage
        set(value) { deviceController.statusMessage = value }
    var renamePending: Boolean
        get() = deviceController.renamePending
        set(value) { deviceController.renamePending = value }
    val found: SnapshotStateList<FoundFlipper> get() = deviceController.found
    var renameDraft: String
        get() = deviceController.renameDraft
        set(value) { deviceController.renameDraft = value }
    var requestPermissions: ((Array<String>, () -> Unit) -> Unit)?
        get() = deviceController.requestPermissions
        set(value) { deviceController.requestPermissions = value }

    // Firmware state delegates
    var firmwareNotice: String?
        get() = firmwareController.firmwareNotice
        set(value) { firmwareController.firmwareNotice = value }
    var firmwareStatus: String
        get() = firmwareController.firmwareStatus
        set(value) { firmwareController.firmwareStatus = value }
    val firmwareJobRunning: Boolean get() = firmwareController.firmwareJobRunning

    // Files state delegates
    var filePath: String
        get() = filesController.filePath
        set(value) { filesController.filePath = value }
    val fileEntries: SnapshotStateList<FlipperDirEntry> get() = filesController.fileEntries
    var fileSpace: String
        get() = filesController.fileSpace
        set(value) { filesController.fileSpace = value }
    var fileError: String?
        get() = filesController.fileError
        set(value) { filesController.fileError = value }
    var fileLoading: Boolean
        get() = filesController.fileLoading
        set(value) { filesController.fileLoading = value }
    var fileStorageFraction: Float?
        get() = filesController.fileStorageFraction
        set(value) { filesController.fileStorageFraction = value }
    var previewTitle: String
        get() = filesController.previewTitle
        set(value) { filesController.previewTitle = value }
    var previewText: String
        get() = filesController.previewText
        set(value) { filesController.previewText = value }

    // Remote state delegates
    var screenBitmap: Bitmap?
        get() = remoteController.screenBitmap
        set(value) { remoteController.screenBitmap = value }
    var screenLive: Boolean
        get() = remoteController.screenLive
        set(value) { remoteController.screenLive = value }
    var remoteError: String?
        get() = remoteController.remoteError
        set(value) { remoteController.remoteError = value }

    // Chat state delegates
    val transcript: SnapshotStateList<Transcript> get() = chatController.transcript
    var draft: String
        get() = chatController.draft
        set(value) { chatController.draft = value }
    var busy: Boolean
        get() = chatController.busy
        set(value) { chatController.busy = value }
    var photoAttached: Boolean
        get() = chatController.photoAttached
        set(value) { chatController.photoAttached = value }
    var shortcutKind: HeroShortcut?
        get() = chatController.shortcutKind
        set(value) { chatController.shortcutKind = value }
    val shortcutFiles: SnapshotStateList<String> get() = chatController.shortcutFiles
    var shortcutStatus: String?
        get() = chatController.shortcutStatus
        set(value) { chatController.shortcutStatus = value }
    var shortcutButton: String
        get() = chatController.shortcutButton
        set(value) { chatController.shortcutButton = value }
    var activeOperation: String?
        get() = chatController.activeOperation
        set(value) { chatController.activeOperation = value }
    var openCamera: (() -> Unit)? = null
    var voiceContext: Context?
        get() = chatController.voiceContext
        set(value) { chatController.voiceContext = value }

    val speakerActive: Boolean get() = speaker.speaking

    // Analytics & reporting
    fun changeUsageAnalyticsEnabled(enabled: Boolean) {
        analytics.setEnabled(enabled)
        usageAnalyticsEnabled = enabled
    }

    fun trackScreen(section: HeroSection) {
        analytics.screen(section)
    }

    internal suspend fun reportReply(reply: ReportedReply, category: ContentReports.Category, comment: String): String {
        val receipt = contentReports.submit(reply, category, comment)
        analytics.event(UsageAnalytics.Event.report_submitted)
        return receipt
    }

    suspend fun auditRecords(limit: Int): List<AuditRecord> = audit.recent(limit)

    fun resolveApproval(allow: Boolean) {
        if (allow) nav.approveHeld() else nav.denyApproval()
        pending = null
        approvalWaiter?.complete(allow)
        approvalWaiter = null
    }

    // Device actions
    fun scan() = deviceController.scan()
    fun connect(device: FoundFlipper) = deviceController.connect(device)
    fun connectDebugBridge(host: String = "127.0.0.1", port: Int = 23420) = deviceController.connectDebugBridge(host, port)
    fun disconnect() {
        editionRuntime.onDeviceDisconnected()
        deviceController.disconnect()
    }
    fun refreshStatus() = deviceController.refreshStatus()
    fun rescanDevice() = deviceController.rescanDevice()
    fun applyRename() = deviceController.applyRename()
    fun beginRestart() = deviceController.beginRestart()

    // Firmware actions
    fun beginFirmware() = firmwareController.beginFirmware()
    fun cancelFirmware() = firmwareController.cancelFirmware()

    // Files actions
    fun refreshFiles() = filesController.refreshFiles()
    fun openEntry(entry: FlipperDirEntry) = filesController.openEntry(entry)
    fun popDirectory(): Boolean = filesController.popDirectory()

    // Remote actions
    fun pressPad(key: FlipperKey, long: Boolean) = remoteController.pressPad(key, long)
    fun watchScreen(active: Boolean) = remoteController.watchScreen(active)

    // Chat & shortcut actions
    fun sendDraft() = chatController.sendDraft()
    fun cancelChat() = chatController.cancelChat()
    fun newChat() = chatController.newChat()
    fun openShortcut(kind: HeroShortcut) = chatController.openShortcut(kind)
    fun closeShortcut() = chatController.closeShortcut()
    fun selectShortcutFile(path: String) = chatController.selectShortcutFile(path)
    fun listen() = chatController.listen()
    fun stopVoice() = chatController.stopVoice()
    fun capturePhoto() = chatController.capturePhoto()
    fun attachPhoto(bitmap: Bitmap) = chatController.attachPhoto(bitmap)
    fun attachPhotoBytes(bytes: ByteArray) = chatController.attachPhotoBytes(bytes)
    fun clearPhoto() = chatController.clearPhoto()
    fun stopSpeaking() = speaker.stop()

    // Engagement
    fun disarm() {
        engagement = EngagementState()
        chatController.updateEngagement(engagement)
        auditEngagementChange(this, false, "")
        refreshForeground()
    }

    fun arm(state: EngagementState, auditChange: Boolean = true) {
        if (state.active && !connected) {
            statusMessage = "Connect to a Flipper before arming engagement mode."
            return
        }
        engagement = state
        chatController.updateEngagement(state)
        if (auditChange) auditEngagementChange(this, true, state.profile.note)
        refreshForeground()
    }

    internal fun recordEngagementChange(tool: String, summary: String, high: Boolean, note: String) {
        scope.launch {
            audit.record(
                AuditRecord(
                    tool = tool,
                    summary = summary,
                    risk = if (high) RiskLevel.High else RiskLevel.Low,
                    decision = AuditDecision.approved,
                    succeeded = true,
                    detail = note,
                ),
            )
        }
    }

    // Provider & settings actions
    fun beginConnectionTest(onNote: (String) -> Unit) {
        scope.launch {
            val note = try {
                testConnection()
                "The selected model replied."
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                error.message ?: "Test failed"
            }
            onNote(note)
        }
    }

    fun saveKey() {
        val value = keyDraft.trim().ifEmpty { secrets?.read(provider).orEmpty() }
        val selectedProvider = provider
        val selectedModel = modelId
        val selectedURL = apiBaseURL
        val box = secrets
        if (value.isEmpty() || box == null) {
            keyStatus = if (box == null) "Key storage is unavailable" else null
            return
        }
        if (keySaving) return
        keySaving = true
        scope.launch {
            try {
                val chosen = AIProvider.from(selectedProvider) ?: AIProvider.OpenRouter
                val reply = CompletingClient(http, value, selectedModel, chosen, selectedURL, connectionTest = true)
                    .complete(listOf(ChatMessage(ChatRole.user, "Reply with the word ok.")), emptyList())
                if (reply.content.isNullOrBlank() && reply.toolCalls.isEmpty()) throw ProviderError.EmptyReply()
                box.store(selectedProvider, value)
                if (provider == selectedProvider) {
                    keyDraft = ""
                    keyStored = true
                    keyStatus = "Connection verified"
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                keyStatus = error.message ?: "Could not save key"
            } finally {
                keySaving = false
            }
        }
    }

    fun removeKey() {
        secrets?.remove(provider)
        keyStored = false
        keyDraft = ""
        keyStatus = null
        chatController.resetSession()
    }

    fun chooseProvider(id: String) {
        if (AIProvider.from(id) == null || provider == id || busy || keySaving) return
        scope.launch {
            savePrefs()
            val (savedModel, savedURL) = prefs.providerSettings(id)
            provider = id
            modelId = savedModel
            apiBaseURL = savedURL
            keyStored = secrets?.stored(id) == true
            keyDraft = ""
            availableModels.clear()
            modelListStatus = null
            keyStatus = null
            chatController.resetSession()
            savePrefs()
        }
    }

    fun chooseModel(id: String) {
        val trimmed = id.trim()
        if (modelId != trimmed) {
            modelId = trimmed
            chatController.resetSession()
        }
        scope.launch { savePrefs() }
    }

    fun chooseBaseURL(url: String) {
        val trimmed = url.trim()
        if (apiBaseURL != trimmed) {
            apiBaseURL = trimmed
            chatController.resetSession()
        }
        scope.launch { savePrefs() }
    }

    fun refreshModels() {
        val selectedProvider = provider
        val selectedURL = apiBaseURL
        val candidateKey = keyDraft.trim().ifEmpty { secrets?.read(selectedProvider).orEmpty() }
        modelListStatus = "Loading models…"
        availableModels.clear()
        scope.launch {
            try {
                val models = fetchModels(selectedProvider, selectedURL, candidateKey).sortedBy { it.name.lowercase() }
                if (provider != selectedProvider) return@launch
                availableModels.addAll(models)
                modelListStatus = if (availableModels.isEmpty()) "No matching models" else null
            } catch (error: Exception) {
                if (provider == selectedProvider) modelListStatus = error.message ?: "Could not load models"
            }
        }
    }

    fun setAutoApprove(enabled: Boolean) {
        autoApproveMedium = enabled
        scope.launch { savePrefs() }
    }

    fun requestSettingChange(tool: String, enabled: Boolean) {
        scope.launch {
            val result = newExecutor(AuditDecision.approved).execute(
                ToolCall("settings", tool, JSONObject().put("enabled", enabled).toString()),
            )
            if (result.kind == ToolResultKind.error || result.kind == ToolResultKind.blocked) {
                statusMessage = result.content
            }
        }
    }

    fun setAutoConnectEnabled(enabled: Boolean) {
        autoConnect = enabled
        scope.launch { savePrefs() }
    }

    fun setReadAloudEnabled(enabled: Boolean) {
        readAloud = enabled
        if (!enabled) speaker.stop()
        scope.launch { savePrefs() }
    }

    fun setYoloEnabled(enabled: Boolean) { yolo = enabled }
    fun setYoloAsks(enabled: Boolean) { yoloAsksAfterReading = enabled }

    // AppControls implementation
    override suspend fun settings(): AppSettingsSnapshot = AppSettingsSnapshot(
        yolo = yolo,
        yoloAsksAfterReading = yoloAsksAfterReading,
        autoApproveMedium = autoApproveMedium,
        readAloud = readAloud,
        autoConnect = autoConnect,
        model = modelId,
        apiKeyStored = secrets?.stored(provider) == true,
        provider = provider,
        apiBaseURL = apiBaseURL,
        engagementActive = engagement.active,
        engagementSummary = if (engagement.active) editionRuntime.edition().engagementSummary(engagement.profile) else "off",
        usageAnalytics = usageAnalyticsEnabled,
    )

    override suspend fun setReadAloud(enabled: Boolean) = setReadAloudEnabled(enabled)
    override suspend fun setAutoConnect(enabled: Boolean) = setAutoConnectEnabled(enabled)
    override suspend fun setUsageAnalytics(enabled: Boolean) = changeUsageAnalyticsEnabled(enabled)
    override suspend fun setYolo(enabled: Boolean) = setYoloEnabled(enabled)
    override suspend fun setYoloAsksAfterReading(enabled: Boolean) = setYoloAsks(enabled)
    override suspend fun setAutoApproveMedium(enabled: Boolean) = setAutoApprove(enabled)
    override suspend fun setModel(model: String) = chooseModel(model)

    override suspend fun setProvider(provider: AIProvider, baseURL: String?) {
        val resolved = if (baseURL.isNullOrBlank()) prefs.providerSettings(provider.wire).second else provider.validatedBaseURL(baseURL)
        if (this.provider != provider.wire) savePrefs()
        val (savedModel, _) = prefs.providerSettings(provider.wire)
        this.provider = provider.wire
        modelId = savedModel
        apiBaseURL = resolved
        keyStored = secrets?.stored(provider.wire) == true
        chatController.resetSession()
        savePrefs()
    }

    override suspend fun listModels(): List<AIModel> =
        fetchModels(provider, apiBaseURL, secrets?.read(provider).orEmpty())

    override suspend fun testConnection() {
        val chosen = AIProvider.from(provider) ?: AIProvider.OpenRouter
        val key = secrets?.read(provider) ?: throw ProviderError.MissingKey()
        val reply = CompletingClient(http, key, modelId, chosen, apiBaseURL, connectionTest = true)
            .complete(listOf(ChatMessage(ChatRole.user, "Reply with the word ok.")), emptyList())
        if (reply.content.isNullOrBlank() && reply.toolCalls.isEmpty()) throw ProviderError.EmptyReply()
    }

    override suspend fun setEngagement(state: EngagementState) {
        withContext(Dispatchers.Main) { arm(state, auditChange = false) }
    }

    override suspend fun restartDevice() = beginRestart()
    override suspend fun startFirmwareUpdate(): String = firmwareController.startFirmwareUpdate()
    override suspend fun firmwareUpdateStatus(): String = firmwareStatus
    override suspend fun cancelFirmwareUpdate(): String {
        cancelFirmware()
        return "Cancelled"
    }

    fun shutdown() {
        editionRuntime.shutdown()
        deviceController.shutdown()
        chatController.shutdown()
        speaker.shutdown()
        scope.cancel()
    }

    private fun handleDropCleanup(firmwareCompleted: Boolean) {
        editionRuntime.onDeviceDisconnected()
        remoteController.reset()
        filesController.reset()
        chatController.resetOnDisconnect()
        firmwareController.reset(firmwareCompleted)
        approvalWaiter?.complete(false)
        approvalWaiter = null
        pending = null
        nav.denyApproval()
        engagement = EngagementState()
    }

    private suspend fun fetchModels(providerID: String, baseURL: String, key: String): List<AIModel> {
        if (key.isBlank()) throw ProviderError.MissingKey()
        val chosen = AIProvider.from(providerID) ?: AIProvider.OpenRouter
        val response = http.request(
            chosen.validatedBaseURL(baseURL).trimEnd('/') + "/models",
            mapOf("Authorization" to "Bearer $key"),
        )
        if (response.status !in 200..299) throw ProviderError.ModelsUnavailable()
        val data = JSONObject(response.body.decodeToString()).optJSONArray("data") ?: throw ProviderError.ModelsUnavailable()
        val models = ArrayList<AIModel>()
        for (index in 0 until data.length()) {
            val item = data.optJSONObject(index) ?: continue
            val id = item.optString("id")
            if (id.isNotEmpty()) models.add(AIModel(id, item.optString("name", id)))
        }
        if (models.isEmpty()) throw ProviderError.ModelsUnavailable()
        return models
    }

    private fun newExecutor(approvedAs: AuditDecision): ToolExecutor = ToolExecutor(
        flipper = pipe,
        gate = gate,
        audit = audit,
        forge = PayloadForge(llm),
        profileStore = profileStore,
        fapHub = FapHubClient(http),
        gitHub = GitHubClient(http),
        appControls = this,
        firmwareChecker = FirmwareUpdateChecker(http),
        settings = {
            ApprovalSettings(
                autoApproveMedium = autoApproveMedium,
                yolo = yolo,
                yoloAsksAfterUntrusted = yoloAsksAfterReading,
                engagement = engagement,
            )
        },
        approvedAs = approvedAs,
        edition = editionRuntime.edition(),
    )

    private fun refreshForeground() {
        if (connected) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ConnectedDeviceService::class.java).setAction(ConnectedDeviceService.ACTION_REFRESH),
            )
        }
    }

    private fun startForeground() {
        if (Build.VERSION.SDK_INT >= 33 && !deviceController.permission(android.Manifest.permission.POST_NOTIFICATIONS, context)) {
            requestPermissions?.invoke(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS)) { }
        }
        ContextCompat.startForegroundService(context, Intent(context, ConnectedDeviceService::class.java))
    }

    private suspend fun restore() {
        val stored = try { prefs.load() } catch (_: Exception) { StoredPrefs() }
        autoApproveMedium = stored.autoApproveMedium
        autoConnect = stored.autoConnect
        readAloud = stored.readAloud
        modelId = stored.model
        provider = stored.provider
        apiBaseURL = stored.baseURL
        deviceController.lastDeviceAddress = stored.lastDeviceAddress
        keyStored = secrets?.stored(provider) == true
        auditLines.clear()
        auditLines.addAll(fileAudit.recent(50).asReversed().map { "${it.tool} ${it.decision.name} ${it.summary}" })
        loadedPrefs = true
        if (autoConnect && deviceController.lastDeviceAddress.isNotEmpty()) scan()
    }

    private suspend fun savePrefs() {
        if (!loadedPrefs) return
        prefs.save(
            StoredPrefs(
                autoApproveMedium = autoApproveMedium,
                autoConnect = autoConnect,
                readAloud = readAloud,
                model = modelId,
                provider = provider,
                baseURL = apiBaseURL,
                lastDeviceAddress = deviceController.lastDeviceAddress,
            ),
        )
    }
}
