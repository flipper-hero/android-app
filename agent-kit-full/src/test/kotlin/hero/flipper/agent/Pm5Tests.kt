package hero.flipper.agent

import com.flipperdevices.protobuf.CommandStatus
import com.flipperdevices.protobuf.Empty
import com.flipperdevices.protobuf.Main
import com.flipperdevices.protobuf.app.AppState
import com.flipperdevices.protobuf.app.AppStateResponse
import com.flipperdevices.protobuf.app.DataExchangeRequest
import hero.flipper.kit.FlipperRpcClient
import hero.flipper.kit.FlipperTransport
import hero.flipper.kit.FrameCodec
import hero.flipper.kit.FrameDecoder
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration.Companion.seconds

private fun hexToBytes(hex: String): ByteArray {
    val out = ByteArray(hex.length / 2)
    for (i in out.indices) {
        out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
    return out
}

private fun encodePm5Response(
    cmd: Int,
    status: Byte = 0,
    reason: Byte = 0,
    payload: ByteArray = ByteArray(0),
    useCrc: Boolean = true,
): ByteArray {
    val lenNg = (payload.size and 0x7FFF) or 0x8000
    val frame = ByteArray(10 + payload.size + 2)
    frame[0] = 0x50; frame[1] = 0x4D; frame[2] = 0x33; frame[3] = 0x62
    frame[4] = (lenNg and 0xFF).toByte()
    frame[5] = ((lenNg ushr 8) and 0xFF).toByte()
    frame[6] = status
    frame[7] = reason
    frame[8] = (cmd and 0xFF).toByte()
    frame[9] = ((cmd ushr 8) and 0xFF).toByte()
    if (payload.isNotEmpty()) System.arraycopy(payload, 0, frame, 10, payload.size)
    val postOff = 10 + payload.size
    if (useCrc) {
        val crc = pm5Crc14443a(frame, 0, postOff)
        frame[postOff] = ((crc ushr 8) and 0xFF).toByte()
        frame[postOff + 1] = (crc and 0xFF).toByte()
    } else {
        frame[postOff] = 0x62
        frame[postOff + 1] = 0x33
    }
    return frame
}

private class SimPm5State {
    @Volatile var cardPresent = true

    fun handle(cmd: Int, payload: ByteArray): List<ByteArray> = when (cmd) {
        Pm5Command.PING -> listOf(encodePm5Response(Pm5Command.PING, payload = payload))
        Pm5Command.CAPABILITIES -> {
            val d = ByteArray(18)
            d[0] = 13
            writeLe32(d, 5, 389_724L)
            writeLe32(d, 9, (1L shl 1) or (1L shl 26) or (1L shl 27) or (1L shl 28) or (1L shl 29))
            d[13] = 0xE0.toByte(); d[14] = 0x0F
            d[17] = 0x06
            listOf(encodePm5Response(Pm5Command.CAPABILITIES, payload = d))
        }
        Pm5Command.VERSION -> {
            val text = "\u001B[32mBootrom.... v4.21611\r\nOS......... v4.21611-pm5\r\nUsercode... 0x0000FF8F\u001B[0m\u0000".encodeToByteArray()
            val out = ByteArrayOutputStream()
            writeLe32Stream(out, 0x289B0960L)
            writeLe32Stream(out, 512L)
            writeLe32Stream(out, text.size.toLong())
            out.write(text)
            writeLe32Stream(out, 1_048_576L)
            listOf(encodePm5Response(Pm5Command.VERSION, payload = out.toByteArray()))
        }
        Pm5Command.BWM_GET_BATTERY -> listOf(encodePm5Response(Pm5Command.BWM_GET_BATTERY, payload = simBattery()))
        Pm5Command.CEP_STATUS -> {
            val d = ByteArray(44)
            d[0] = 0
            System.arraycopy(simBattery(), 0, d, 1, 19)
            System.arraycopy("V5".encodeToByteArray(), 0, d, 20, 2)
            listOf(encodePm5Response(Pm5Command.CEP_STATUS, payload = d))
        }
        Pm5Command.BWM_BLE -> {
            val d = ByteArray(34)
            d[0] = 1; d[1] = 1; d[2] = 0
            System.arraycopy("123456".encodeToByteArray(), 0, d, 3, 6)
            d[9] = 11; d[10] = 11
            System.arraycopy(byteArrayOf(0xF0.toByte(), 0x16, 0x1D, 0xE8.toByte(), 0xD1.toByte(), 0x16), 0, d, 11, 6)
            System.arraycopy("Proxmark5".encodeToByteArray(), 0, d, 17, 9)
            listOf(encodePm5Response(Pm5Command.BWM_BLE, payload = d))
        }
        Pm5Command.BWM_WIFI -> when (payload.firstOrNull()) {
            Pm5Command.BWM_WIFI_ACTION_START -> listOf(encodePm5Response(Pm5Command.BWM_WIFI, payload = byteArrayOf(192.toByte(), 168.toByte(), 1, 55)))
            Pm5Command.BWM_WIFI_ACTION_STOP -> listOf(encodePm5Response(Pm5Command.BWM_WIFI))
            else -> listOf(encodePm5Response(Pm5Command.BWM_WIFI, payload = byteArrayOf(0xFF.toByte(), 0, 0, 0, 0)))
        }
        Pm5Command.BWM_AUTOOFF -> {
            val d = ByteArray(15)
            d[0] = 1
            writeLe32(d, 1, 300L)
            d[11] = 1; d[14] = 1
            listOf(encodePm5Response(Pm5Command.BWM_AUTOOFF, payload = d))
        }
        Pm5Command.BWM_POWERSAVE -> listOf(encodePm5Response(Pm5Command.BWM_POWERSAVE, payload = byteArrayOf(1)))
        Pm5Command.MEASURE_ANTENNA_TUNING -> {
            val d = ByteArray(284)
            writeLe32(d, 0, 21_920L)
            writeLe32(d, 4, 22_620L)
            writeLe32(d, 8, 22_620L)
            writeLe32(d, 12, 40_220L)
            writeLe32(d, 16, 23_600L)
            writeLe32(d, 20, 99L)
            writeLe32(d, 24, 95L)
            listOf(encodePm5Response(Pm5Command.MEASURE_ANTENNA_TUNING, payload = d))
        }
        Pm5Command.HF_ISO14443A_READER -> {
            val dbg = encodePm5Response(
                Pm5Command.DEBUG_PRINT_STRING,
                payload = byteArrayOf(0, 0) + "\u001B[36m[+] tag\u001B[0m".encodeToByteArray(),
            )
            if (!cardPresent) {
                listOf(dbg, encodePm5Response(Pm5Command.HF_ISO14443A_READER, payload = ByteArray(4)))
            } else {
                val d = ByteArray(4 + 271)
                d[2] = 1
                System.arraycopy(byteArrayOf(0x04, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66), 0, d, 4, 7)
                d[4 + 10] = 7
                d[4 + 11] = 0x44; d[4 + 12] = 0x00
                d[4 + 13] = 0x08
                d[4 + 14] = 2
                d[4 + 15] = 0x75; d[4 + 16] = 0x77
                listOf(dbg, encodePm5Response(Pm5Command.HF_ISO14443A_READER, payload = d))
            }
        }
        else -> listOf(encodePm5Response(cmd, status = -1))
    }

    private fun simBattery(): ByteArray {
        val d = ByteArray(19)
        d[0] = 1; d[1] = 1
        d[2] = 99; d[3] = 0
        d[4] = 0x5E; d[5] = 0x10
        d[8] = 0xEF.toByte(); d[9] = 0x01
        d[10] = 0xF4.toByte(); d[11] = 0x01
        d[12] = 0xF4.toByte(); d[13] = 0x01
        d[14] = 0x09; d[15] = 0x01
        d[17] = 3; d[18] = 94
        return d
    }

    private fun writeLe32(d: ByteArray, off: Int, v: Long) {
        d[off] = (v and 0xFF).toByte()
        d[off + 1] = ((v ushr 8) and 0xFF).toByte()
        d[off + 2] = ((v ushr 16) and 0xFF).toByte()
        d[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun writeLe32Stream(out: ByteArrayOutputStream, v: Long) {
        out.write((v and 0xFF).toInt())
        out.write(((v ushr 8) and 0xFF).toInt())
        out.write(((v ushr 16) and 0xFF).toInt())
        out.write(((v ushr 24) and 0xFF).toInt())
    }
}

private class SimulatedPm5Transport(private val state: SimPm5State) : FlipperTransport {
    private val ch = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = ch.receiveAsFlow()

    override suspend fun send(data: ByteArray) {
        val len = ((data[4].toInt() and 0xFF) or ((data[5].toInt() and 0xFF) shl 8)) and 0x7FFF
        val cmd = (data[6].toInt() and 0xFF) or ((data[7].toInt() and 0xFF) shl 8)
        val payload = data.copyOfRange(8, 8 + len)
        for (reply in state.handle(cmd, payload)) {
            for (b in reply) {
                ch.trySend(byteArrayOf(b))
            }
        }
    }

    override suspend fun close() {
        ch.close()
    }
}

class Pm5Tests {
    @Test
    fun crc14443aAndCommandEncodingMatchWireFormat() {
        val headerAndPayload = hexToBytes("504d33610480090148454c4f")
        assertEquals(0x639D, pm5Crc14443a(headerAndPayload))
        assertContentEquals(
            hexToBytes("504d33610480090148454c4f639d"),
            encodePm5NgCommand(Pm5Command.PING, "HELO".encodeToByteArray(), useCrc = true),
        )
        assertContentEquals(
            hexToBytes("504d33610480090148454c4f6133"),
            encodePm5NgCommand(Pm5Command.PING, "HELO".encodeToByteArray(), useCrc = false),
        )
    }

    @Test
    fun decoderResynchronizesAcrossJunkBadCrcAndOneByteChunks() {
        val decoder = Pm5Decoder()
        val f1 = encodePm5Response(Pm5Command.PING, payload = "HELO".encodeToByteArray(), useCrc = true)
        val f2 = encodePm5Response(Pm5Command.PING, payload = "B3".encodeToByteArray(), useCrc = false)
        val stream = ByteArrayOutputStream().apply {
            write(byteArrayOf(0x00, 0xFF.toByte(), 0x13, 0x37))
            write("PM3b".encodeToByteArray())
            write(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0x00, 0x00, 0x09, 0x01))
            write("PM3b".encodeToByteArray())
            write(byteArrayOf(0x01, 0x80.toByte(), 0x00, 0x00, 0x09, 0x01, 0xAA.toByte(), 0x00, 0x00))
            write(f1)
            write(f2)
        }.toByteArray()

        val decoded = ArrayList<Pm5Response>()
        for (b in stream) {
            decoded.addAll(decoder.push(byteArrayOf(b)))
        }
        assertEquals(0, decoder.buffered)
        assertEquals(
            listOf(
                Pm5Response(Pm5Command.PING, true, 0, 0, "HELO".encodeToByteArray()),
                Pm5Response(Pm5Command.PING, true, 0, 0, "B3".encodeToByteArray()),
            ),
            decoded,
        )
    }

    @Test
    fun decoderRejectsBufferOverflow() {
        val decoder = Pm5Decoder()
        val oversized = ByteArray(Pm5FrameConstants.MAX_BUFFER_BYTES + 1) { 0xAA.toByte() }
        assertFailsWith<Pm5Error.FrameTooLarge> { decoder.push(oversized) }
        assertEquals(0, decoder.buffered)
    }

    @Test
    fun clientHandlesSimulatedSessionAndFlipperNfcExport() = runTest {
        val state = SimPm5State()
        val client = Pm5Client(SimulatedPm5Transport(state), backgroundScope)
        client.start()

        assertContentEquals("HELO".encodeToByteArray(), client.ping("HELO".encodeToByteArray()))
        val info = client.info()
        assertTrue(info.capabilities.isPm5)
        assertTrue(info.capabilities.compiledWithBwm)
        assertTrue(info.capabilities.compiledWithCep)
        assertEquals("v4.21611", info.version.bootrom)
        assertEquals("0x0000FF8F", info.version.fpgaUsercode)
        assertEquals(99, info.battery?.socPct)
        assertEquals(4190, info.battery?.voltageMv)
        assertEquals("V5", info.cep?.fwVersion)
        assertEquals("F0:16:1D:E8:D1:16", info.ble?.address)
        assertEquals("off", info.wifi?.stateName)
        assertTrue(client.autooffStatus().enabled)
        assertTrue(client.powersaveStatus())

        val tune = client.tune()
        assertTrue(tune.lfOk && tune.hfOk)
        assertEquals(256, tune.sweep.size)

        val card = client.hf14aRead()!!
        assertEquals("04 11 22 33 44 55 66", card.uidHex)
        assertEquals("00 44", card.atqaHex)
        assertEquals("08", card.sakHex)
        assertEquals("75 77", card.atsHex)
        val nfc = card.toFlipperNfc()
        assertTrue(nfc.contains("Version: 4\n"))
        assertTrue(nfc.contains("ATQA: 00 44\n"))

        state.cardPresent = false
        assertNull(client.hf14aRead())
        client.stop()
    }

    @Test
    fun tcpTargetParsingAndLoopbackRoundtrip() = runBlocking {
        assertEquals("192.168.1.50" to 18888, Pm5TcpTarget.parse("192.168.1.50"))
        assertEquals("10.0.0.5" to 19999, Pm5TcpTarget.parse("tcp:10.0.0.5:19999"))
        assertEquals("::1" to 18888, Pm5TcpTarget.parse("[::1]"))

        val state = SimPm5State()
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            server.use { srv ->
                srv.accept().use { sock ->
                    val ins = sock.getInputStream()
                    val outs = sock.getOutputStream()
                    val acc = ByteArrayOutputStream()
                    val tmp = ByteArray(512)
                    while (true) {
                        val n = ins.read(tmp)
                        if (n <= 0) break
                        acc.write(tmp, 0, n)
                        var bytes = acc.toByteArray()
                        var off = 0
                        while (bytes.size - off >= 10) {
                            val len = ((bytes[off + 4].toInt() and 0xFF) or ((bytes[off + 5].toInt() and 0xFF) shl 8)) and 0x7FFF
                            if (bytes.size - off < 10 + len) break
                            val cmd = (bytes[off + 6].toInt() and 0xFF) or ((bytes[off + 7].toInt() and 0xFF) shl 8)
                            val payload = bytes.copyOfRange(off + 8, off + 8 + len)
                            off += 10 + len
                            for (resp in state.handle(cmd, payload)) {
                                outs.write(resp)
                            }
                            outs.flush()
                        }
                        acc.reset()
                        if (off < bytes.size) acc.write(bytes, off, bytes.size - off)
                    }
                }
            }
        }

        val transport = Pm5TcpTransport.connect("127.0.0.1:${server.localPort}", timeoutMs = 4_000)
        val client = Pm5Client(transport, this)
        client.start()
        assertContentEquals("LOOP".encodeToByteArray(), client.ping("LOOP".encodeToByteArray()))
        assertEquals(99, client.battery().socPct)
        client.stop()
        worker.join(2_000)
    }

    @Test
    fun flipperBridgeTransportRoundtripsPingBatteryAndExitsApp() = runBlocking {
        val state = SimPm5State()
        val exitCount = AtomicInteger(0)
        val mockTransport = object : FlipperTransport {
            private val channel = Channel<ByteArray>(Channel.UNLIMITED)
            override val incoming: Flow<ByteArray> = channel.receiveAsFlow()
            private val decoder = FrameDecoder()
            private val lock = Any()

            private fun push(message: Main) {
                channel.trySend(FrameCodec.encode(message))
            }

            override suspend fun send(data: ByteArray) {
                val messages = synchronized(lock) { decoder.append(data) }
                for (message in messages) {
                    val id = message.command_id
                    when {
                        message.app_start_request != null -> {
                            val req = message.app_start_request!!
                            assertEquals(Pm5FlipperTransport.APP_PATH, req.name)
                            assertEquals("RPC", req.args)
                            push(Main(command_id = id, command_status = CommandStatus.OK, empty = Empty()))
                            push(Main(command_id = 0, command_status = CommandStatus.OK, app_state_response = AppStateResponse(state = AppState.APP_STARTED)))
                        }
                        message.app_data_exchange_request != null -> {
                            push(Main(command_id = id, command_status = CommandStatus.OK, empty = Empty()))
                            val frame = message.app_data_exchange_request!!.data_.toByteArray()
                            assertTrue(frame.size >= 10 && frame.copyOfRange(0, 4).decodeToString() == "PM3a")
                            val len = ((frame[4].toInt() and 0xFF) or ((frame[5].toInt() and 0xFF) shl 8)) and 0x7FFF
                            val cmd = (frame[6].toInt() and 0xFF) or ((frame[7].toInt() and 0xFF) shl 8)
                            val payload = frame.copyOfRange(8, 8 + len)
                            for (reply in state.handle(cmd, payload)) {
                                var off = 0
                                while (off < reply.size) {
                                    val end = minOf(off + 5, reply.size)
                                    push(
                                        Main(
                                            command_id = 0,
                                            command_status = CommandStatus.OK,
                                            app_data_exchange_request = DataExchangeRequest(
                                                data_ = reply.copyOfRange(off, end).toByteString(),
                                            ),
                                        ),
                                    )
                                    off = end
                                }
                            }
                        }
                        message.app_exit_request != null -> {
                            exitCount.incrementAndGet()
                            push(Main(command_id = id, command_status = CommandStatus.OK, empty = Empty()))
                            push(Main(command_id = 0, command_status = CommandStatus.OK, app_state_response = AppStateResponse(state = AppState.APP_CLOSED)))
                        }
                        else -> push(Main(command_id = id, command_status = CommandStatus.OK, empty = Empty()))
                    }
                }
            }

            override suspend fun close() {
                channel.close()
            }
        }

        val flipper = FlipperRpcClient(mockTransport, defaultTimeout = 2.seconds)
        flipper.start()
        val transport = Pm5FlipperTransport.connect(flipper, this, startupTimeoutMs = 2_000L)
        val client = Pm5Client(transport, this, defaultTimeoutMs = 2_000L, useCrc = true)
        client.start()

        assertContentEquals("CEP1".encodeToByteArray(), client.ping("CEP1".encodeToByteArray()))
        assertEquals(99, client.battery().socPct)

        client.stop()
        assertEquals(1, exitCount.get())
        flipper.stop()
    }

    @Test
    fun proxmark5ToolValidationRiskTaintAndDenial() = runTest {
        for (edition in listOf(StoreEdition, FullEdition)) {
            for (bad in listOf(
                """{"action":"unknown"}""",
                """{"action":"rgb","r":256,"g":0,"b":0}""",
                """{"action":"rgb","r":1,"g":2}""",
                """{"action":"ble_set_name","name":"0123456789ABCDEF"}""",
                """{"action":"wifi_start","ssid":""}""",
                """{"action":"wifi_start","ssid":"ap","port":0}""",
                """{"action":"autooff_set"}""",
                """{"action":"powersave_set"}""",
            )) {
                assertFailsWith<ToolError.BadArguments> { parseCall("proxmark5", bad, edition) }
            }

            assertEquals(RiskLevel.Low, RiskAssessor.assess(parseCall("proxmark5", """{"action":"info"}""", edition), edition).level)
            assertEquals(RiskLevel.Low, RiskAssessor.assess(parseCall("proxmark5", """{"action":"alert"}""", edition), edition).level)
            assertEquals(RiskLevel.Medium, RiskAssessor.assess(parseCall("proxmark5", """{"action":"tune"}""", edition), edition).level)
            assertEquals(RiskLevel.Medium, RiskAssessor.assess(parseCall("proxmark5", """{"action":"hf14a_read"}""", edition), edition).level)
            assertEquals(RiskLevel.High, RiskAssessor.assess(parseCall("proxmark5", """{"action":"wifi_start","ssid":"Lab"}""", edition), edition).level)

            val pm5 = FakePm5()
            val gate = ScriptedGate(false)
            val exec = ToolExecutor(FakeFlipper(), gate, InMemoryAuditLog(), pm5 = pm5, edition = edition)
            val denied = exec.execute(ToolCall("wifi", "proxmark5", """{"action":"wifi_start","ssid":"Lab","password":"pw"}"""))
            assertEquals(ToolResultKind.denied, denied.kind)
            assertEquals(1, gate.requests.size)
            assertEquals(RiskLevel.High, gate.requests.single().risk)
            assertTrue(pm5.calls.isEmpty())

            val execAllow = ToolExecutor(FakeFlipper(), ScriptedGate(true), InMemoryAuditLog(), pm5 = pm5, edition = edition)
            val hf = execAllow.execute(ToolCall("hf", "proxmark5", """{"action":"hf14a_read"}"""))
            assertEquals(ToolResultKind.ok, hf.kind)
            assertTrue(hf.content.contains("<<<FLIPPER_DATA"))
            assertTrue(hf.content.contains("ATQA: 00 44"))
            assertTrue(execAllow.isTainted)

            val execDisconnected = ToolExecutor(FakeFlipper(), ScriptedGate(true), InMemoryAuditLog(), edition = edition)
            val err = execDisconnected.execute(ToolCall("pm5", "proxmark5", """{"action":"info"}"""))
            assertEquals(ToolResultKind.error, err.kind)
        }
    }
}
