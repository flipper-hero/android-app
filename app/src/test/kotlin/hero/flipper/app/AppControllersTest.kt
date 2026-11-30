package hero.flipper.app

import com.flipperdevices.protobuf.CommandStatus
import com.flipperdevices.protobuf.Empty
import com.flipperdevices.protobuf.Main
import com.flipperdevices.protobuf.screen.ScreenFrame
import hero.flipper.agent.AuditDecision
import hero.flipper.agent.AuditRecord
import hero.flipper.agent.AuditSink
import hero.flipper.agent.AgentSession
import hero.flipper.agent.ApprovalGate
import hero.flipper.agent.ChatMessage
import hero.flipper.agent.ChatRole
import hero.flipper.agent.FlipperControlling
import hero.flipper.agent.HttpClient
import hero.flipper.agent.HttpResponse
import hero.flipper.agent.LlmClient
import hero.flipper.agent.ToolCall
import hero.flipper.agent.ToolExecutor
import hero.flipper.agent.ToolSpec
import hero.flipper.app.nav.FilesRoute
import hero.flipper.app.nav.HeroNav
import hero.flipper.app.nav.HeroSection
import hero.flipper.app.ui.filterFlipperName
import hero.flipper.kit.FlipperApp
import hero.flipper.kit.FlipperDirEntry
import hero.flipper.kit.FlipperKey
import hero.flipper.kit.FlipperName
import hero.flipper.kit.FlipperRpcClient
import hero.flipper.kit.FlipperScreenFrame
import hero.flipper.kit.FlipperStorageInfo
import hero.flipper.kit.FlipperTransport
import hero.flipper.kit.FrameCodec
import hero.flipper.kit.FrameDecoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import okio.ByteString.Companion.toByteString
import java.net.ServerSocket
import kotlin.concurrent.thread

private class FakeFlipper : FlipperControlling {
    val entriesByDir = HashMap<String, List<FlipperDirEntry>>()
    val fileContents = HashMap<String, ByteArray>()
    var storage = FlipperStorageInfo(totalSpace = 1_000uL, freeSpace = 400uL)
    val pressCalls = ArrayList<Pair<FlipperKey, Boolean>>()
    val readPaths = ArrayList<String>()

    override suspend fun deviceInfo(): Map<String, String> = mapOf("hardware_model" to "Flipper Zero")
    override suspend fun powerInfo(): Map<String, String> = mapOf("charge_level" to "90")
    override suspend fun storageInfo(path: String): FlipperStorageInfo = storage
    override suspend fun list(path: String): List<FlipperDirEntry> = entriesByDir[path].orEmpty()
    override suspend fun stat(path: String): FlipperDirEntry = FlipperDirEntry("file", false, 0)
    override suspend fun read(path: String, maxBytes: Int): ByteArray {
        readPaths.add(path)
        return fileContents[path] ?: ByteArray(0)
    }
    override suspend fun write(path: String, data: ByteArray) { fileContents[path] = data }
    override suspend fun makeDirectory(path: String) {}
    override suspend fun delete(path: String, recursive: Boolean) {}
    override suspend fun rename(from: String, to: String) {}
    override suspend fun startApp(name: String, args: String) {}
    override suspend fun transmitOnce(app: FlipperApp, path: String, button: String, hold: Duration) {}
    override suspend fun emulate(app: FlipperApp, path: String) {}
    override suspend fun loadBadKeyboardScript(path: String) {}
    override suspend fun exitApp() {}
    override suspend fun playAlert() {}
    override suspend fun setDeviceName(name: String) {}
    override suspend fun customDeviceName(): String? = null
    override suspend fun captureScreen(timeout: Duration): FlipperScreenFrame =
        FlipperScreenFrame(ByteArray(FlipperScreenFrame.width * FlipperScreenFrame.height / 8))
    override suspend fun press(key: FlipperKey, long: Boolean) {
        pressCalls.add(key to long)
    }
}

private class FakeHttpClient(
    private val responder: (url: String, headers: Map<String, String>) -> HttpResponse,
) : HttpClient {
    val visited = ArrayList<Pair<String, Map<String, String>>>()

    override suspend fun request(url: String, headers: Map<String, String>, body: ByteArray?): HttpResponse {
        visited.add(url to headers)
        return responder(url, headers)
    }
}

private class FakeTransport : FlipperTransport {
    private val channel = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = channel.receiveAsFlow()
    private val decoder = FrameDecoder()
    private val lock = Any()
    private val recorded = ArrayList<Main>()
    var responder: (Main) -> List<Main> = { request ->
        listOf(Main(command_id = request.command_id, command_status = CommandStatus.OK, empty = Empty()))
    }

    val requests: List<Main> get() = synchronized(lock) { recorded.toList() }

    override suspend fun send(data: ByteArray) {
        val messages = synchronized(lock) { decoder.append(data) }
        for (message in messages) {
            synchronized(lock) { recorded.add(message) }
            for (reply in responder(message)) {
                channel.send(FrameCodec.encode(reply))
            }
        }
    }

    override suspend fun close() {
        channel.close()
    }

    suspend fun inject(message: Main) {
        channel.send(FrameCodec.encode(message))
    }
}

private class FakeLlmClient(
    private val responder: suspend (List<ChatMessage>, List<ToolSpec>) -> ChatMessage,
) : LlmClient {
    override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage =
        responder(messages, tools)
}

private object NoopAuditSink : AuditSink {
    override suspend fun record(record: AuditRecord) {}
    override suspend fun recent(limit: Int): List<AuditRecord> = emptyList()
}

class AppControllersTest {
    @Test
    fun readAloudStripsMarkdownCleanly() {
        val raw = """
            # Heading
            > Quote with **bold**, *italic*, and ~~strike~~
            - First item with `inline()` and [link](https://example.com)
            ```kotlin
            val x = 1
            ```
            1. Numbered step
        """.trimIndent()
        assertEquals(
            "Heading Quote with bold, italic, and strike First item with inline() and link val x = 1 Numbered step",
            ReadAloud.stripMarkdown(raw),
        )
    }

    @Test
    fun filterFlipperNameStripsInvalidCharactersAndCapsLength() {
        assertEquals("MyFlpper", filterFlipperName("My Fl!pper_12345"))
        assertEquals("A_B-9z", filterFlipperName("A_B-9z").take(FlipperName.maxLength))
        assertEquals(FlipperName.maxLength, filterFlipperName("ABCDEFGHIJKLMNOP").length)
    }

    @Test
    fun chatControllerStripsUntrustedMarkerLines() {
        val wrapped = "<<<UNTRUSTED_FLIPPER_DATA id=abc>>>\nhello world\n<<<END_UNTRUSTED_FLIPPER_DATA id=abc>>>\n"
        assertEquals("hello world", ChatController.stripUntrustedMarkers(wrapped))
    }

    @Test
    fun firmwareDownloadFollowsAllowedRedirectsAndPreservesHeaders() = runBlocking {
        val http = FakeHttpClient { url, _ ->
            when (url) {
                "https://github.com/Next-Flipper/Momentum-Firmware/releases/download/mntm-010/update.tgz" ->
                    HttpResponse(302, ByteArray(0), location = "/redirected/step")
                "https://github.com/redirected/step" ->
                    HttpResponse(301, ByteArray(0), location = "https://objects.githubusercontent.com/pkg/fw.tgz")
                "https://objects.githubusercontent.com/pkg/fw.tgz" ->
                    HttpResponse(200, "firmware-bytes".encodeToByteArray())
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val controller = FirmwareController(
            localize = { it },
            scope = this,
            http = http,
            pipe = FakeFlipper(),
            getConnected = { false },
            getRpc = { null },
            getDeviceUID = { "" },
            onRefreshForeground = {},
            onDropAfterFirmware = {},
        )
        val bytes = controller.downloadFromGitHub(
            "https://github.com/Next-Flipper/Momentum-Firmware/releases/download/mntm-010/update.tgz",
            accept = "application/vnd.github+json",
        )
        assertEquals("firmware-bytes", bytes.decodeToString())
        assertEquals(3, http.visited.size)
        for ((_, headers) in http.visited) {
            assertEquals("FlipperHero", headers["User-Agent"])
            assertEquals("application/vnd.github+json", headers["Accept"])
        }
    }

    @Test
    fun firmwareDownloadRejectsOffDomainNonHttpsMissingLocationAndExcessRedirects() = runBlocking<Unit> {
        val http = FakeHttpClient { url, _ ->
            when (url) {
                "https://github.com/off-domain-redirect" ->
                    HttpResponse(302, ByteArray(0), location = "https://evil.example/fw.tgz")
                "https://github.com/http-redirect" ->
                    HttpResponse(302, ByteArray(0), location = "http://github.com/fw.tgz")
                "https://github.com/missing-location" ->
                    HttpResponse(302, ByteArray(0), location = " ")
                "https://github.com/loop" ->
                    HttpResponse(302, ByteArray(0), location = "https://github.com/loop")
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val controller = FirmwareController(
            localize = { it },
            scope = this,
            http = http,
            pipe = FakeFlipper(),
            getConnected = { false },
            getRpc = { null },
            getDeviceUID = { "" },
            onRefreshForeground = {},
            onDropAfterFirmware = {},
        )
        assertFailsWith<IllegalStateException> { controller.downloadFromGitHub("https://evil.example/fw.tgz") }
        assertFailsWith<IllegalStateException> { controller.downloadFromGitHub("https://api.github.com/repos/foo/bar/releases/latest") }
        assertFailsWith<IllegalStateException> { controller.downloadFromGitHub("https://github.com/off-domain-redirect") }
        assertFailsWith<IllegalStateException> { controller.downloadFromGitHub("https://github.com/http-redirect") }
        assertFailsWith<IllegalStateException> { controller.downloadFromGitHub("https://github.com/missing-location") }
        assertFailsWith<IllegalStateException> { controller.downloadFromGitHub("https://github.com/loop") }
    }

    @Test
    fun latestPackageSelectsF7UpdateArchiveOnAllowedGitHubHost() = runBlocking {
        val releaseJson = """
            {
              "tag_name": "mntm-010",
              "assets": [
                { "name": "momentum-f7-sdk.tgz", "browser_download_url": "https://github.com/Next-Flipper/Momentum-Firmware/releases/download/mntm-010/sdk.tgz" },
                { "name": "momentum-f18-update.tgz", "browser_download_url": "https://github.com/Next-Flipper/Momentum-Firmware/releases/download/mntm-010/f18.tgz" },
                { "name": "momentum-f7-update.zip", "browser_download_url": "https://github.com/Next-Flipper/Momentum-Firmware/releases/download/mntm-010/update.zip" },
                { "name": "momentum-f7-update.tgz", "browser_download_url": "https://evil.example/update.tgz" },
                { "name": "momentum-f7-update.tgz", "browser_download_url": "https://github.com/Next-Flipper/Momentum-Firmware/releases/download/mntm-010/update-f7.tgz" }
              ]
            }
        """.trimIndent().encodeToByteArray()
        val http = FakeHttpClient { _, _ -> HttpResponse(200, releaseJson) }
        val controller = FirmwareController(
            localize = { it },
            scope = this,
            http = http,
            pipe = FakeFlipper(),
            getConnected = { false },
            getRpc = { null },
            getDeviceUID = { "" },
            onRefreshForeground = {},
            onDropAfterFirmware = {},
        )
        val (tag, assetUrl) = controller.latestPackage("Next-Flipper/Momentum-Firmware")
        assertEquals("mntm-010", tag)
        assertEquals(
            "https://github.com/Next-Flipper/Momentum-Firmware/releases/download/mntm-010/update-f7.tgz",
            assetUrl,
        )
    }

    @Test
    fun remoteControllerPressAndLiveScreenStreamLifecycle() = runBlocking {
        val fake = FakeFlipper()
        val transport = FakeTransport()
        val client = FlipperRpcClient(transport, defaultTimeout = 2.seconds)
        client.start()
        try {
            val controller = RemoteController(
                scope = this,
                pipe = fake,
                getConnected = { true },
                getRpc = { client },
                renderFrame = { null },
            )
            controller.pressPad(FlipperKey.Ok, long = true)
            withContext(Dispatchers.Default) {
                var attempts = 0
                while (fake.pressCalls.isEmpty() && attempts < 100) {
                    delay(10)
                    attempts++
                }
            }
            assertEquals(listOf(FlipperKey.Ok to true), fake.pressCalls)

            controller.watchScreen(true)
            withContext(Dispatchers.Default) {
                var attempts = 0
                while (transport.requests.none { it.gui_start_screen_stream_request != null } && attempts < 100) {
                    delay(10)
                    attempts++
                }
            }
            assertTrue(transport.requests.any { it.gui_start_screen_stream_request != null })

            val rawScreen = ByteArray(FlipperScreenFrame.width * FlipperScreenFrame.height / 8)
            transport.inject(Main(gui_screen_frame = ScreenFrame(data_ = rawScreen.toByteString())))
            withContext(Dispatchers.Default) {
                var attempts = 0
                while (!controller.screenLive && attempts < 100) {
                    delay(10)
                    attempts++
                }
            }
            assertTrue(controller.screenLive)

            controller.watchScreen(false)
            assertFalse(controller.screenLive)
            withContext(Dispatchers.Default) {
                var attempts = 0
                while (transport.requests.none { it.gui_stop_screen_stream_request != null } && attempts < 100) {
                    delay(10)
                    attempts++
                }
            }
            assertTrue(transport.requests.any { it.gui_stop_screen_stream_request != null })

            controller.remoteError = "stale"
            controller.reset()
            assertNull(controller.remoteError)
            assertNull(controller.screenBitmap)
            assertFalse(controller.screenLive)
        } finally {
            client.stop()
        }
    }

    @Test
    fun filesControllerSortsNavigatesRejectsLargeFilesPreviewsBinaryAndResets() = runBlocking {
        val fake = FakeFlipper().apply {
            entriesByDir["/ext"] = listOf(
                FlipperDirEntry("zebra.txt", isDirectory = false, size = 5),
                FlipperDirEntry("nfc", isDirectory = true, size = 0),
                FlipperDirEntry("big.bin", isDirectory = false, size = 33L * 1024L),
                FlipperDirEntry("raw.bin", isDirectory = false, size = 4),
            )
            entriesByDir["/ext/nfc"] = listOf(
                FlipperDirEntry("card.nfc", isDirectory = false, size = 4),
            )
            fileContents["/ext/raw.bin"] = byteArrayOf(0, 1, 2, 3)
        }
        val nav = HeroNav(HeroSection.Files)
        val controller = FilesController(
            localize = { key, args ->
                var out = key
                for (arg in args) {
                    out = out.replaceFirst(Regex("%(?:@|u|lld)"), arg.toString())
                }
                out
            },
            formatSize = { "$it B" },
            scope = this,
            pipe = fake,
            nav = nav,
            getConnected = { true },
        )

        controller.refreshFiles()
        delay(50)
        assertEquals(listOf("nfc", "big.bin", "raw.bin", "zebra.txt"), controller.fileEntries.map { it.name })
        assertEquals("400 B free of 1000 B", controller.fileSpace)
        assertEquals(0.6f, controller.fileStorageFraction!!, 0.001f)

        controller.openEntry(FlipperDirEntry("big.bin", isDirectory = false, size = 33L * 1024L))
        assertEquals("big.bin", controller.previewTitle)
        assertEquals("File is ${33L * 1024L} bytes. Only files up to 32 KB are shown here.", controller.previewText)
        assertEquals(FilesRoute.Preview, nav.filesRoute())
        assertTrue(fake.readPaths.isEmpty())

        nav.clearFilesPreview()
        controller.openEntry(FlipperDirEntry("raw.bin", isDirectory = false, size = 4))
        delay(50)
        assertEquals("raw.bin", controller.previewTitle)
        assertEquals("Binary file, 4 bytes.", controller.previewText)

        controller.openEntry(FlipperDirEntry("nfc", isDirectory = true, size = 0))
        delay(50)
        assertEquals("/ext/nfc", controller.filePath)
        assertEquals(listOf("card.nfc"), controller.fileEntries.map { it.name })

        assertTrue(controller.popDirectory())
        delay(50)
        assertEquals("/ext", controller.filePath)
        assertFalse(controller.popDirectory())

        controller.reset()
        assertEquals("/ext", controller.filePath)
        assertTrue(controller.fileEntries.isEmpty())
        assertEquals("", controller.fileSpace)
        assertNull(controller.fileStorageFraction)
        assertEquals("", controller.previewTitle)
        assertEquals("", controller.previewText)
        assertEquals(FilesRoute.List, nav.filesRoute())
    }

    @Test
    fun chatControllerSendDraftCancelAndResetSession() = runBlocking {
        val fake = FakeFlipper()
        val tracked = ArrayList<UsageAnalytics.Event>()
        val spoken = ArrayList<String>()
        var sessionCreations = 0
        val gate = ApprovalGate { true }
        val replyGate = CompletableDeferred<Unit>()
        var blockNextReply = false

        val controller = ChatController(
            context = null,
            scope = this,
            pipe = fake,
            nav = HeroNav(HeroSection.Agent),
            trackEvent = { tracked.add(it) },
            speakText = { spoken.add(it) },
            localize = { it },
            permissionCheck = { _, _ -> false },
            getRequestPermissions = { null },
            getOpenCamera = { null },
            getConnected = { true },
            getKeyStored = { true },
            getProvider = { "ai2342" },
            getModelId = { "test-model" },
            getReadAloud = { true },
            getProfile = { null },
            getEngagement = { hero.flipper.agent.EngagementState.inactive },
            createSession = { _ ->
                sessionCreations++
                val llm = FakeLlmClient { _, _ ->
                    if (blockNextReply) replyGate.await()
                    ChatMessage(ChatRole.assistant, "Flipper battery is 90%.")
                }
                AgentSession(
                    llm = llm,
                    executor = ToolExecutor(fake, gate, NoopAuditSink),
                )
            },
            createExecutor = { ToolExecutor(fake, gate, NoopAuditSink, approvedAs = it) },
            onProfileRefreshed = {},
            onStatusMessage = {},
            onRefreshForeground = {},
            onRefreshDevice = {},
        )

        controller.draft = "Check battery"
        controller.sendDraft()
        delay(50)
        assertFalse(controller.busy)
        assertEquals("", controller.draft)
        assertEquals(1, sessionCreations)
        assertEquals(listOf("user", "assistant"), controller.transcript.map { it.kind })
        assertEquals("Flipper battery is 90%.", controller.transcript[1].text)
        assertEquals(listOf(UsageAnalytics.Event.agent_completed), tracked)
        assertEquals(listOf("Flipper battery is 90%."), spoken)

        controller.resetSession()
        blockNextReply = true
        controller.draft = "Long task"
        controller.sendDraft()
        yield()
        controller.transcript.add(Transcript("tool", "Reading /ext", tool = "read_file", status = "running"))
        assertTrue(controller.busy)
        controller.cancelChat()
        assertFalse(controller.busy)
        assertEquals("denied", controller.transcript.last().status)
        assertEquals(2, sessionCreations)
    }

    @Test
    fun debugTcpTransportRoundTripsLoopbackAndRejectsNonLoopback() = runBlocking<Unit> {
        val server = ServerSocket(0)
        val serverThread = thread(start = true) {
            server.use { srv ->
                srv.accept().use { sock ->
                    val buf = ByteArray(16)
                    val read = sock.getInputStream().read(buf)
                    if (read > 0) {
                        sock.getOutputStream().write(buf, 0, read)
                        sock.getOutputStream().flush()
                    }
                }
            }
        }
        val received = CompletableDeferred<ByteArray>()
        val transport = openDebugBridgeTransport("127.0.0.1", server.localPort) {}
        try {
            transport.send("ping".encodeToByteArray())
            withContext(Dispatchers.Default) {
                transport.incoming.collect { chunk ->
                    received.complete(chunk)
                    throw kotlinx.coroutines.CancellationException("done")
                }
            }
        } catch (_: kotlinx.coroutines.CancellationException) {
        } finally {
            transport.close()
        }
        assertEquals("ping", received.await().decodeToString())
        serverThread.join(2_000)

        assertFailsWith<IllegalArgumentException> {
            openDebugBridgeTransport("192.168.1.1", 23420) {}
        }
    }
}
