package hero.flipper.agent

import hero.flipper.kit.FlipperTransport
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/** Async Proxmark 5 NG client layered over `FlipperTransport`. */
class Pm5Client(
    private val transport: FlipperTransport,
    private val scope: CoroutineScope,
    private val defaultTimeoutMs: Long = 10_000L,
    private val useCrc: Boolean = true,
    private val onClosed: (() -> Unit)? = null,
) : Pm5Controlling {
    private class PendingExchange(
        val expectedCmd: Int,
        val debugLines: MutableList<String> = ArrayList(),
        val deferred: CompletableDeferred<Pair<Pm5Response, List<String>>> = CompletableDeferred(),
    )

    private val decoder = Pm5Decoder()
    private val callMutex = Mutex()
    private val pendingLock = Any()
    private var pending: PendingExchange? = null
    private val closed = AtomicBoolean(false)
    private var readerJob: Job? = null

    fun start() {
        if (readerJob != null || closed.get()) return
        readerJob = scope.launch {
            try {
                transport.incoming.collect { chunk ->
                    val frames = synchronized(decoder) { decoder.push(chunk) }
                    for (frame in frames) {
                        dispatch(frame)
                    }
                }
            } catch (_: Exception) {
                // Stream terminated or buffer cap exceeded.
            } finally {
                handleDisconnect()
            }
        }
    }

    suspend fun stop() {
        readerJob?.cancel()
        readerJob = null
        handleDisconnect()
        transport.close()
    }

    private fun handleDisconnect() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(pendingLock) {
            pending?.deferred?.completeExceptionally(Pm5Error.NotConnected())
            pending = null
        }
        onClosed?.invoke()
    }

    private fun dispatch(frame: Pm5Response) {
        synchronized(pendingLock) {
            val active = pending ?: return
            if (frame.cmd == Pm5Command.DEBUG_PRINT_STRING) {
                val text = if (frame.data.size >= 2) {
                    String(frame.data, 2, frame.data.size - 2, Charsets.UTF_8)
                } else {
                    ""
                }
                active.debugLines.add(stripPm5Ansi(text))
                return
            }
            if (frame.cmd == active.expectedCmd) {
                pending = null
                active.deferred.complete(frame to active.debugLines.toList())
            }
        }
    }

    suspend fun exchange(
        cmd: Int,
        payload: ByteArray = ByteArray(0),
        timeoutMs: Long = defaultTimeoutMs,
    ): Pair<Pm5Response, List<String>> {
        start()
        return callMutex.withLock {
            if (closed.get()) throw Pm5Error.NotConnected()
            val encoded = encodePm5NgCommand(cmd, payload, useCrc)
            val entry = PendingExchange(cmd)
            synchronized(pendingLock) {
                if (closed.get()) throw Pm5Error.NotConnected()
                pending = entry
            }
            try {
                transport.send(encoded)
                withTimeout(timeoutMs) { entry.deferred.await() }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                throw Pm5Error.Timeout()
            } finally {
                synchronized(pendingLock) {
                    if (pending === entry) pending = null
                }
            }
        }
    }

    private suspend fun callChecked(
        cmd: Int,
        payload: ByteArray = ByteArray(0),
        timeoutMs: Long = defaultTimeoutMs,
    ): Pm5Response {
        val (resp, _) = exchange(cmd, payload, timeoutMs)
        if (resp.status != Pm5Command.PM3_SUCCESS) {
            throw Pm5Error.CommandFailed(cmd, resp.status.toInt())
        }
        return resp
    }

    suspend fun ping(token: ByteArray): ByteArray = callChecked(Pm5Command.PING, token).data

    suspend fun version(): Pm5Version = Pm5Version.parse(callChecked(Pm5Command.VERSION).data)

    suspend fun capabilities(): Pm5Capabilities = Pm5Capabilities.parse(callChecked(Pm5Command.CAPABILITIES).data)

    suspend fun battery(): Pm5Battery = Pm5Battery.parse(callChecked(Pm5Command.BWM_GET_BATTERY).data)

    suspend fun cepStatus(): Pm5CepStatus = Pm5CepStatus.parse(callChecked(Pm5Command.CEP_STATUS).data)

    suspend fun bleStatus(): Pm5BleStatus =
        Pm5BleStatus.parse(callChecked(Pm5Command.BWM_BLE, byteArrayOf(Pm5Command.BWM_BLE_ACTION_STATUS)).data)

    suspend fun bleGetName(): String {
        val resp = callChecked(Pm5Command.BWM_BLE_NAME, byteArrayOf(Pm5Command.BWM_BLE_NAME_ACTION_GET))
        val end = resp.data.indexOfFirst { it.toInt() == 0 }.let { if (it < 0) resp.data.size else it }
        return String(resp.data, 0, end, Charsets.UTF_8)
    }

    suspend fun bleSetName(name: String) {
        val utf8 = name.encodeToByteArray()
        if (utf8.isEmpty() || utf8.size > Pm5Command.BWM_BLE_NAME_MAX_LEN) {
            throw Pm5Error.InvalidArgument("BLE name must be 1..${Pm5Command.BWM_BLE_NAME_MAX_LEN} bytes")
        }
        val payload = ByteArray(1 + utf8.size)
        payload[0] = Pm5Command.BWM_BLE_NAME_ACTION_SET
        System.arraycopy(utf8, 0, payload, 1, utf8.size)
        callChecked(Pm5Command.BWM_BLE_NAME, payload)
    }

    suspend fun wifiStatus(): Pm5WifiStatus =
        Pm5WifiStatus.parseStatus(callChecked(Pm5Command.BWM_WIFI, byteArrayOf(Pm5Command.BWM_WIFI_ACTION_STATUS)).data)

    suspend fun wifiStart(
        ssid: String,
        password: String = "",
        hostname: String = "Proxmark5",
        port: Int = Pm5TcpTarget.DEFAULT_PORT,
    ): Pm5WifiStatus {
        if (ssid.isEmpty()) throw Pm5Error.InvalidArgument("Wi-Fi SSID cannot be empty")
        val out = ByteArrayOutputStream()
        out.write(Pm5Command.BWM_WIFI_ACTION_START.toInt())
        out.write(port and 0xFF)
        out.write((port ushr 8) and 0xFF)
        out.write(ssid.encodeToByteArray())
        out.write(0)
        out.write(password.encodeToByteArray())
        out.write(0)
        out.write(hostname.encodeToByteArray())
        out.write(0)

        val resp = callChecked(Pm5Command.BWM_WIFI, out.toByteArray(), timeoutMs = 30_000L)
        if (resp.data.size < 4) throw Pm5Error.UnexpectedResponse()
        val ip = "${resp.data[0].toInt() and 0xFF}.${resp.data[1].toInt() and 0xFF}.${resp.data[2].toInt() and 0xFF}.${resp.data[3].toInt() and 0xFF}"
        return Pm5WifiStatus(
            connected = ip != "0.0.0.0",
            state = 2,
            stateName = "connected",
            ip = if (ip == "0.0.0.0") null else ip,
        )
    }

    suspend fun wifiStop() {
        callChecked(Pm5Command.BWM_WIFI, byteArrayOf(Pm5Command.BWM_WIFI_ACTION_STOP), timeoutMs = 20_000L)
    }

    suspend fun autooffStatus(): Pm5AutoOffStatus =
        Pm5AutoOffStatus.parse(callChecked(Pm5Command.BWM_AUTOOFF, byteArrayOf(Pm5Command.BWM_AUTOOFF_ACTION_GET)).data)

    suspend fun autooffSet(enabled: Boolean?, idleSeconds: Long?, unplug: Boolean?): Pm5AutoOffStatus {
        val out = ByteArrayOutputStream()
        out.write(Pm5Command.BWM_AUTOOFF_ACTION_SET.toInt())
        out.write(enabled?.let { if (it) 1 else 0 } ?: (Pm5Command.BWM_AUTOOFF_KEEP_U8.toInt() and 0xFF))
        val idle = idleSeconds ?: Pm5Command.BWM_AUTOOFF_KEEP_U32
        out.write((idle and 0xFF).toInt())
        out.write(((idle ushr 8) and 0xFF).toInt())
        out.write(((idle ushr 16) and 0xFF).toInt())
        out.write(((idle ushr 24) and 0xFF).toInt())
        if (unplug != null) out.write(if (unplug) 1 else 0)
        return Pm5AutoOffStatus.parse(callChecked(Pm5Command.BWM_AUTOOFF, out.toByteArray()).data)
    }

    suspend fun powersaveStatus(): Boolean {
        val resp = callChecked(Pm5Command.BWM_POWERSAVE, byteArrayOf(Pm5Command.BWM_POWERSAVE_ACTION_GET))
        return resp.data.firstOrNull()?.toInt() != 0
    }

    suspend fun powersaveSet(enabled: Boolean): Boolean {
        val resp = callChecked(
            Pm5Command.BWM_POWERSAVE,
            byteArrayOf(Pm5Command.BWM_POWERSAVE_ACTION_SET, if (enabled) 1 else 0),
        )
        return resp.data.firstOrNull()?.toInt() != 0
    }

    suspend fun rgbSet(r: Int, g: Int, b: Int) {
        callChecked(Pm5Command.RGB_SET, byteArrayOf(r.toByte(), g.toByte(), b.toByte()))
    }

    suspend fun rtttl(tune: String) {
        val utf8 = tune.encodeToByteArray()
        if (utf8.isEmpty() || utf8.size > 2047) {
            throw Pm5Error.InvalidArgument("RTTTL tune must be 1..2047 bytes")
        }
        val payload = ByteArray(utf8.size + 1)
        System.arraycopy(utf8, 0, payload, 0, utf8.size)
        payload[utf8.size] = 0
        callChecked(Pm5Command.RTTTL, payload, timeoutMs = 20_000L)
    }

    suspend fun tune(): Pm5AntennaTuning =
        Pm5AntennaTuning.parse(callChecked(Pm5Command.MEASURE_ANTENNA_TUNING, timeoutMs = 25_000L).data)

    suspend fun hf14aRead(): Pm5Iso14aCard? {
        val flags = Pm5Command.ISO14A_CONNECT or Pm5Command.ISO14A_CLEARTRACE
        val payload = ByteArray(16)
        payload[0] = (flags and 0xFF).toByte()
        payload[1] = ((flags ushr 8) and 0xFF).toByte()
        payload[2] = ((flags ushr 16) and 0xFF).toByte()
        payload[3] = ((flags ushr 24) and 0xFF).toByte()
        return Pm5Iso14aCard.parseReaderReply(callChecked(Pm5Command.HF_ISO14443A_READER, payload).data)
    }

    suspend fun info(): Pm5Info {
        val ver = version()
        val caps = capabilities()
        val bat = if (caps.compiledWithBwm) runCatching { battery() }.getOrNull() else null
        val cep = if (caps.compiledWithCep) runCatching { cepStatus() }.getOrNull() else null
        val ble = if (caps.compiledWithBwm) runCatching { bleStatus() }.getOrNull() else null
        val wifi = if (caps.compiledWithBwm) runCatching { wifiStatus() }.getOrNull() else null
        return Pm5Info(version = ver, capabilities = caps, battery = bat, cep = cep, ble = ble, wifi = wifi)
    }

    override suspend fun run(operation: Pm5Operation): String = when (operation) {
        Pm5Operation.Info -> {
            val s = info()
            buildString {
                appendLine(s.version.armText)
                appendLine("capabilities: pm5=${s.capabilities.isPm5} bwm=${s.capabilities.compiledWithBwm} cep=${s.capabilities.compiledWithCep} bigbuf=${s.capabilities.bigbufSize} max_cmd=${s.capabilities.maxCmdDataSize}")
                s.battery?.let { bat ->
                    appendLine("battery: ${bat.socPct}% (${bat.voltageMv} mV, ${bat.currentMa} mA, ${bat.chargeStatus}, ${bat.remainingMah}/${bat.fullChargeMah} mAh, health ${bat.healthPct}%, %.1f C)".format(Locale.US, bat.tempC))
                }
                s.cep?.let { cep -> appendLine("cep: active=${cep.cepActive} fw=${cep.fwVersion}") }
                s.ble?.let { ble ->
                    val pairing = ble.bonding?.let { if (it) "on" else "off" } ?: "?"
                    appendLine("ble: ${ble.state} (name=${ble.name}, addr=${ble.address ?: "?"}, pairing=$pairing)")
                }
                s.wifi?.let { wifi -> appendLine("wifi: ${wifi.stateName} (${wifi.ip ?: "no ip"})") }
            }.trimEnd()
        }
        Pm5Operation.Battery -> {
            val bat = battery()
            "battery: ${bat.socPct}% (${bat.voltageMv} mV, ${bat.currentMa} mA, ${bat.chargeStatus}, ${bat.remainingMah}/${bat.fullChargeMah} mAh, health ${bat.healthPct}%, %.1f C)".format(Locale.US, bat.tempC)
        }
        Pm5Operation.BleStatus -> {
            val ble = bleStatus()
            val pairing = ble.bonding?.let { if (it) "on" else "off" } ?: "?"
            "BLE: ${ble.state} (name=${ble.name}, addr=${ble.address ?: "?"}, pairing=$pairing, bonded=${ble.bondedCount?.toString() ?: "?"})"
        }
        Pm5Operation.WifiStatus -> {
            val wifi = wifiStatus()
            "WiFi: ${wifi.stateName} (${wifi.ip ?: "no ip"})"
        }
        Pm5Operation.AutooffStatus -> {
            val a = autooffStatus()
            "autooff: enabled=${a.enabled}, idle=${a.idleSeconds}s, unplug=${a.unplugEnabled}, usb=${a.usb}"
        }
        Pm5Operation.PowersaveStatus -> {
            val ps = powersaveStatus()
            "BWM powersave: ${if (ps) "on" else "off"}"
        }
        Pm5Operation.Tune -> {
            val t = tune()
            """
            LF 125 kHz: ${"%.2f".format(Locale.US, t.lf125Mv / 1000.0f)} V
            LF 134 kHz: ${"%.2f".format(Locale.US, t.lf134Mv / 1000.0f)} V
            LF peak: ${"%.2f".format(Locale.US, t.peakMv / 1000.0f)} V @ ${"%.2f".format(Locale.US, t.peakKhz)} kHz (${if (t.lfOk) "ok" else "low"})
            HF 13.56 MHz: ${"%.2f".format(Locale.US, t.hfMv / 1000.0f)} V (${if (t.hfOk) "ok" else "low"})
            """.trimIndent()
        }
        Pm5Operation.Hf14aRead -> {
            val card = hf14aRead() ?: return "No ISO 14443-A tag found in the HF field."
            buildString {
                appendLine("UID: ${card.uidHex}")
                appendLine("ATQA: ${card.atqaHex}")
                appendLine("SAK: ${card.sakHex}")
                card.atsHex?.let { appendLine("ATS: $it") }
                appendLine("flipper_nfc:")
                append(card.toFlipperNfc())
            }.trimEnd()
        }
        Pm5Operation.Alert -> {
            rgbSet(255, 110, 0)
            try {
                rtttl("fh:d=8,o=6,b=200:c,e,g")
            } finally {
                runCatching { rgbSet(0, 0, 0) }
            }
            "Flashed PM5 RGB LED and played chime."
        }
        is Pm5Operation.Rgb -> {
            rgbSet(operation.r, operation.g, operation.b)
            "PM5 RGB LED set to (${operation.r}, ${operation.g}, ${operation.b})."
        }
        is Pm5Operation.BleSetName -> {
            bleSetName(operation.name)
            "PM5 BLE name set to '${operation.name}' (BWM rebooted)."
        }
        is Pm5Operation.WifiStart -> {
            val s = wifiStart(operation.ssid, operation.password, operation.hostname, operation.port)
            "PM5 Wi-Fi connected: ip=${s.ip ?: "unknown"} port=${operation.port} hostname=${operation.hostname}"
        }
        Pm5Operation.WifiStop -> {
            wifiStop()
            "PM5 Wi-Fi stopped (BLE only)."
        }
        is Pm5Operation.AutooffSet -> {
            val a = autooffSet(operation.enabled, operation.idleSeconds, operation.unplug)
            "autooff updated: enabled=${a.enabled}, idle=${a.idleSeconds}s, unplug=${a.unplugEnabled}"
        }
        is Pm5Operation.PowersaveSet -> {
            val ps = powersaveSet(operation.enabled)
            "BWM powersave set to: ${if (ps) "on" else "off"}"
        }
    }
}
