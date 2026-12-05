package hero.flipper.agent

import java.util.Locale

sealed class Pm5Error(message: String) : Exception(message) {
    class NotConnected : Pm5Error("Proxmark 5 is not connected")
    class Timeout : Pm5Error("Proxmark 5 did not answer in time")
    class FrameTooLarge(size: Int) : Pm5Error("Proxmark 5 frame too large ($size bytes)")
    class UnexpectedResponse : Pm5Error("Proxmark 5 returned an unexpected response")
    class InvalidArgument(reason: String) : Pm5Error("Invalid Proxmark 5 argument: $reason")
    class CommandFailed(cmd: Int, status: Int) :
        Pm5Error("Proxmark 5 command 0x${cmd.toString(16).uppercase(Locale.US)} failed with status $status")
    class Transport(reason: String) : Pm5Error("Proxmark 5 transport error: $reason")
}

object Pm5Command {
    const val DEBUG_PRINT_STRING = 0x0100
    const val VERSION = 0x0107
    const val PING = 0x0109
    const val CAPABILITIES = 0x0112
    const val RGB_SET = 0x0178
    const val BWM_AUTOOFF = 0x017B
    const val BWM_WIFI = 0x017C
    const val BWM_BLE_NAME = 0x017F
    const val BWM_POWERSAVE = 0x0181
    const val BWM_BLE = 0x0183
    const val BWM_GET_BATTERY = 0x0184
    const val CEP_STATUS = 0x0185
    const val RTTTL = 0x0186
    const val HF_ISO14443A_READER = 0x0385
    const val MEASURE_ANTENNA_TUNING = 0x0400

    const val BWM_AUTOOFF_ACTION_GET: Byte = 0x01
    const val BWM_AUTOOFF_ACTION_SET: Byte = 0x02
    const val BWM_AUTOOFF_KEEP_U8: Byte = 0xFF.toByte()
    const val BWM_AUTOOFF_KEEP_U32: Long = 0xFFFFFFFFL

    const val BWM_WIFI_ACTION_START: Byte = 0x00
    const val BWM_WIFI_ACTION_STOP: Byte = 0x01
    const val BWM_WIFI_ACTION_STATUS: Byte = 0x02
    const val BWM_WIFI_STATE_OFF = 0xFF

    const val BWM_BLE_NAME_ACTION_GET: Byte = 0x00
    const val BWM_BLE_NAME_ACTION_SET: Byte = 0x01
    const val BWM_BLE_NAME_MAX_LEN = 15

    const val BWM_POWERSAVE_ACTION_GET: Byte = 0x00
    const val BWM_POWERSAVE_ACTION_SET: Byte = 0x01

    const val BWM_BLE_ACTION_STATUS: Byte = 0x00

    const val ISO14A_CONNECT = 1 shl 0
    const val ISO14A_CLEARTRACE = 1 shl 17

    const val PM3_SUCCESS: Byte = 0
}

fun stripPm5Ansi(input: String): String {
    val out = StringBuilder(input.length)
    var i = 0
    while (i < input.length) {
        val ch = input[i]
        if (ch == '\u001B') {
            if (i + 1 < input.length && input[i + 1] == '[') {
                i += 2
                while (i < input.length) {
                    val code = input[i].code
                    i++
                    if (code in 0x40..0x7E) break
                }
                continue
            }
            i++
            continue
        }
        if (ch != '\r') {
            out.append(ch)
        }
        i++
    }
    return out.toString()
}

data class Pm5Capabilities(
    val version: Int,
    val baudrate: Long,
    val bigbufSize: Long,
    val viaFpc: Boolean,
    val viaUsb: Boolean,
    val hwAvailableFpgaFlash: Boolean,
    val hwAvailableI2cEeprom: Boolean,
    val isPm5: Boolean,
    val isPm5StdAnt: Boolean,
    val maxCmdDataSize: Int,
    val emSize: Int,
    val emAllocated: Boolean,
    val compiledWithBwm: Boolean,
    val compiledWithCep: Boolean,
) {
    companion object {
        fun parse(data: ByteArray): Pm5Capabilities {
            if (data.size < 13) throw Pm5Error.UnexpectedResponse()
            val bits = pm5U32LE(data, 9)
            val maxCmd = if (data.size >= 15) pm5U16LE(data, 13) else 512
            val emSize = if (data.size >= 17) pm5U16LE(data, 15) else 0
            val flags2 = if (data.size >= 18) (data[17].toInt() and 0xFF) else 0
            return Pm5Capabilities(
                version = data[0].toInt() and 0xFF,
                baudrate = pm5U32LE(data, 1),
                bigbufSize = pm5U32LE(data, 5),
                viaFpc = (bits and (1L shl 0)) != 0L,
                viaUsb = (bits and (1L shl 1)) != 0L,
                hwAvailableFpgaFlash = (bits and (1L shl 26)) != 0L,
                hwAvailableI2cEeprom = (bits and (1L shl 27)) != 0L,
                isPm5 = (bits and (1L shl 28)) != 0L,
                isPm5StdAnt = (bits and (1L shl 29)) != 0L,
                maxCmdDataSize = maxCmd,
                emSize = emSize,
                emAllocated = (flags2 and (1 shl 0)) != 0,
                compiledWithBwm = (flags2 and (1 shl 1)) != 0,
                compiledWithCep = (flags2 and (1 shl 2)) != 0,
            )
        }
    }
}

data class Pm5Version(
    val chipId: Long,
    val sectionSize: Long,
    val flashSize: Long,
    val armText: String,
    val bootrom: String?,
    val os: String?,
    val fpgaUsercode: String?,
) {
    companion object {
        fun parse(data: ByteArray): Pm5Version {
            if (data.size < 12) throw Pm5Error.UnexpectedResponse()
            val chipId = pm5U32LE(data, 0)
            val sectionSize = pm5U32LE(data, 4)
            val textLen = pm5U32LE(data, 8).toInt()
            if (textLen < 0 || data.size < 12 + textLen) throw Pm5Error.UnexpectedResponse()
            val rawText = pm5CString(data, 12, textLen)
            val armText = stripPm5Ansi(rawText).trim()
            val flashSize = if (data.size >= 12 + textLen + 4) pm5U32LE(data, 12 + textLen) else 0L

            var bootrom: String? = null
            var os: String? = null
            var fpgaUsercode: String? = null
            for (line in armText.split('\n')) {
                val trimmed = line.trim()
                when {
                    trimmed.startsWith("Bootrom....") -> bootrom = trimmed.removePrefix("Bootrom....").trim()
                    trimmed.startsWith("OS.........") -> os = trimmed.removePrefix("OS.........").trim()
                    trimmed.startsWith("Usercode...") -> fpgaUsercode = trimmed.removePrefix("Usercode...").trim()
                }
            }
            return Pm5Version(
                chipId = chipId,
                sectionSize = sectionSize,
                flashSize = flashSize,
                armText = armText,
                bootrom = bootrom,
                os = os,
                fpgaUsercode = fpgaUsercode,
            )
        }
    }
}

data class Pm5Battery(
    val bwmPresent: Boolean,
    val gaugeOk: Boolean,
    val socPct: Int,
    val voltageMv: Int,
    val currentMa: Int,
    val remainingMah: Int,
    val fullChargeMah: Int,
    val designCapMah: Int,
    val tempC: Float,
    val chargerFault: Int,
    val chargeStatus: String,
    val healthPct: Int,
) {
    companion object {
        fun parse(data: ByteArray, offset: Int = 0): Pm5Battery {
            if (data.size - offset < 19) throw Pm5Error.UnexpectedResponse()
            val tempC10 = pm5I16LE(data, offset + 14)
            val statusName = when (data[offset + 17].toInt() and 0xFF) {
                0 -> "not_charging"
                1 -> "pre_charge"
                2 -> "charging"
                3 -> "done"
                else -> "unknown"
            }
            return Pm5Battery(
                bwmPresent = data[offset].toInt() != 0,
                gaugeOk = data[offset + 1].toInt() != 0,
                socPct = pm5U16LE(data, offset + 2),
                voltageMv = pm5U16LE(data, offset + 4),
                currentMa = pm5I16LE(data, offset + 6),
                remainingMah = pm5U16LE(data, offset + 8),
                fullChargeMah = pm5U16LE(data, offset + 10),
                designCapMah = pm5U16LE(data, offset + 12),
                tempC = tempC10 / 10.0f,
                chargerFault = data[offset + 16].toInt() and 0xFF,
                chargeStatus = statusName,
                healthPct = data[offset + 18].toInt() and 0xFF,
            )
        }
    }
}

data class Pm5CepStatus(
    val cepActive: Boolean,
    val battery: Pm5Battery,
    val fwVersion: String,
) {
    companion object {
        fun parse(data: ByteArray): Pm5CepStatus {
            if (data.size < 44) throw Pm5Error.UnexpectedResponse()
            return Pm5CepStatus(
                cepActive = data[0].toInt() != 0,
                battery = Pm5Battery.parse(data, 1),
                fwVersion = pm5CString(data, 20, 24),
            )
        }
    }
}

data class Pm5BleStatus(
    val enabled: Boolean?,
    val state: String,
    val bonding: Boolean?,
    val passkey: String?,
    val txpAdvDbm: Int?,
    val txpConnDbm: Int?,
    val address: String?,
    val name: String,
    val bondedCount: Int?,
) {
    companion object {
        fun parse(data: ByteArray): Pm5BleStatus {
            if (data.size < 34) throw Pm5Error.UnexpectedResponse()
            val b0 = data[0].toInt() and 0xFF
            val enabled = if (b0 == 0xFF) null else (b0 != 0)
            val state = when (data[1].toInt() and 0xFF) {
                0 -> "off"
                1 -> "advertising"
                2 -> "connected"
                else -> "unknown"
            }
            val b2 = data[2].toInt() and 0xFF
            val bonding = if (b2 == 0xFF) null else (b2 != 0)
            val passkeyBytes = data.copyOfRange(3, 9)
            val passkey = if (passkeyBytes.all { (it.toInt() and 0xFF) in 0x30..0x39 }) {
                String(passkeyBytes, Charsets.UTF_8)
            } else {
                null
            }
            val addrBytes = data.copyOfRange(11, 17)
            val address = if (addrBytes.all { (it.toInt() and 0xFF) == 0xFF }) {
                null
            } else {
                addrBytes.joinToString(":") { "%02X".format(Locale.US, it.toInt() and 0xFF) }
            }
            val name = pm5CString(data, 17, 16)
            val b33 = data[33].toInt() and 0xFF
            val bondedCount = if (b33 == 0xFF) null else b33
            return Pm5BleStatus(
                enabled = enabled,
                state = state,
                bonding = bonding,
                passkey = passkey,
                txpAdvDbm = espTxPowerDbm(data[9].toInt() and 0xFF),
                txpConnDbm = espTxPowerDbm(data[10].toInt() and 0xFF),
                address = address,
                name = name,
                bondedCount = bondedCount,
            )
        }
    }
}

data class Pm5WifiStatus(
    val connected: Boolean,
    val state: Int,
    val stateName: String,
    val ip: String?,
) {
    companion object {
        fun parseStatus(data: ByteArray): Pm5WifiStatus {
            if (data.size < 5) throw Pm5Error.UnexpectedResponse()
            val state = data[0].toInt() and 0xFF
            val ipRaw = pm5U32LE(data, 1)
            val ip = if (ipRaw == 0L) {
                null
            } else {
                "${data[1].toInt() and 0xFF}.${data[2].toInt() and 0xFF}.${data[3].toInt() and 0xFF}.${data[4].toInt() and 0xFF}"
            }
            val stateName = when (state) {
                0 -> "disconnected"
                1 -> "connecting"
                2 -> "connected"
                3 -> "reconnecting"
                4 -> "stopped"
                Pm5Command.BWM_WIFI_STATE_OFF -> "off"
                else -> "unknown"
            }
            return Pm5WifiStatus(
                connected = state == 2 && ip != null,
                state = state,
                stateName = stateName,
                ip = ip,
            )
        }
    }
}

data class Pm5AutoOffStatus(
    val enabled: Boolean,
    val idleSeconds: Long,
    val idleNowSeconds: Long,
    val link: Int,
    val bleLive: Int,
    val usb: Boolean,
    val usbSeen: Boolean,
    val persisted: Boolean,
    val unplugEnabled: Boolean,
) {
    companion object {
        fun parse(data: ByteArray): Pm5AutoOffStatus {
            if (data.size < 15) throw Pm5Error.UnexpectedResponse()
            return Pm5AutoOffStatus(
                enabled = data[0].toInt() != 0,
                idleSeconds = pm5U32LE(data, 1),
                idleNowSeconds = pm5U32LE(data, 5),
                link = data[9].toInt() and 0xFF,
                bleLive = data[10].toInt() and 0xFF,
                usb = data[11].toInt() != 0,
                usbSeen = data[12].toInt() != 0,
                persisted = data[13].toInt() != 0,
                unplugEnabled = data[14].toInt() != 0,
            )
        }
    }
}

data class Pm5AntennaTuning(
    val lf134Mv: Long,
    val lf125Mv: Long,
    val lfConfiguredMv: Long,
    val hfMv: Long,
    val peakMv: Long,
    val peakDivisor: Long,
    val peakKhz: Float,
    val configuredDivisor: Int,
    val lfOk: Boolean,
    val hfOk: Boolean,
    val sweep: ByteArray,
) {
    companion object {
        fun parse(data: ByteArray): Pm5AntennaTuning {
            if (data.size < 284) throw Pm5Error.UnexpectedResponse()
            val lf134 = pm5U32LE(data, 0)
            val lf125 = pm5U32LE(data, 4)
            val lfConfigured = pm5U32LE(data, 8)
            val hf = pm5U32LE(data, 12)
            val peakMv = pm5U32LE(data, 16)
            val peakDivisor = pm5U32LE(data, 20)
            val configuredDivisor = pm5I32LE(data, 24)
            val peakKhz = 12_000.0f / (peakDivisor.toFloat() + 1.0f)
            return Pm5AntennaTuning(
                lf134Mv = lf134,
                lf125Mv = lf125,
                lfConfiguredMv = lfConfigured,
                hfMv = hf,
                peakMv = peakMv,
                peakDivisor = peakDivisor,
                peakKhz = peakKhz,
                configuredDivisor = configuredDivisor,
                lfOk = lf125 >= 10_000L || peakMv >= 10_000L,
                hfOk = hf >= 5_000L,
                sweep = data.copyOfRange(28, 284),
            )
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Pm5AntennaTuning) return false
        return lf134Mv == other.lf134Mv && lf125Mv == other.lf125Mv && lfConfiguredMv == other.lfConfiguredMv &&
            hfMv == other.hfMv && peakMv == other.peakMv && peakDivisor == other.peakDivisor &&
            peakKhz == other.peakKhz && configuredDivisor == other.configuredDivisor &&
            lfOk == other.lfOk && hfOk == other.hfOk && sweep.contentEquals(other.sweep)
    }

    override fun hashCode(): Int = sweep.contentHashCode()
}

data class Pm5Iso14aCard(
    val uidBytes: ByteArray,
    val uidHex: String,
    val atqaWire: ByteArray,
    val atqaHex: String,
    val sak: Int,
    val sakHex: String,
    val atsHex: String?,
    val selectStatus: Int,
) {
    /** Formats the read tag as a Flipper Zero `.nfc` v4 ISO14443-3A file (MSB ATQA order). */
    fun toFlipperNfc(): String {
        val atqaMsb = byteArrayOf(atqaWire[1], atqaWire[0])
        return buildString {
            appendLine("Filetype: Flipper NFC device")
            appendLine("Version: 4")
            appendLine("# Generated from Proxmark 5 ISO14443-A read")
            appendLine("Device type: ISO14443-3A")
            appendLine("UID: ${pm5HexSpaced(uidBytes)}")
            appendLine("ATQA: ${pm5HexSpaced(atqaMsb)}")
            appendLine("SAK: %02X".format(Locale.US, sak))
        }
    }

    companion object {
        fun parseReaderReply(data: ByteArray): Pm5Iso14aCard? {
            if (data.size < 4) throw Pm5Error.UnexpectedResponse()
            val selectStatus = data[2].toInt() and 0xFF
            if (selectStatus == 0) return null
            if (data.size - 4 < 15) throw Pm5Error.UnexpectedResponse()
            val uidLen = minOf(data[4 + 10].toInt() and 0xFF, 10)
            if (uidLen == 0) return null
            val uidBytes = data.copyOfRange(4, 4 + uidLen)
            val atqaWire = byteArrayOf(data[4 + 11], data[4 + 12])
            val atqaMsb = byteArrayOf(atqaWire[1], atqaWire[0])
            val sak = data[4 + 13].toInt() and 0xFF
            val atsAvail = maxOf(0, (data.size - 4) - 15)
            val atsLen = minOf(data[4 + 14].toInt() and 0xFF, atsAvail)
            val atsHex = if (atsLen > 0) pm5HexSpaced(data.copyOfRange(4 + 15, 4 + 15 + atsLen)) else null
            return Pm5Iso14aCard(
                uidBytes = uidBytes,
                uidHex = pm5HexSpaced(uidBytes),
                atqaWire = atqaWire,
                atqaHex = pm5HexSpaced(atqaMsb),
                sak = sak,
                sakHex = "%02X".format(Locale.US, sak),
                atsHex = atsHex,
                selectStatus = selectStatus,
            )
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Pm5Iso14aCard) return false
        return uidBytes.contentEquals(other.uidBytes) && atqaWire.contentEquals(other.atqaWire) &&
            sak == other.sak && atsHex == other.atsHex && selectStatus == other.selectStatus
    }

    override fun hashCode(): Int = uidBytes.contentHashCode()
}

data class Pm5Info(
    val version: Pm5Version,
    val capabilities: Pm5Capabilities,
    val battery: Pm5Battery?,
    val cep: Pm5CepStatus?,
    val ble: Pm5BleStatus?,
    val wifi: Pm5WifiStatus?,
)

sealed interface Pm5Operation {
    val auditName: String

    data object Info : Pm5Operation {
        override val auditName = "info"
    }
    data object Battery : Pm5Operation {
        override val auditName = "battery"
    }
    data object BleStatus : Pm5Operation {
        override val auditName = "ble_status"
    }
    data object WifiStatus : Pm5Operation {
        override val auditName = "wifi_status"
    }
    data object AutooffStatus : Pm5Operation {
        override val auditName = "autooff_status"
    }
    data object PowersaveStatus : Pm5Operation {
        override val auditName = "powersave_status"
    }
    data object Tune : Pm5Operation {
        override val auditName = "tune"
    }
    data object Hf14aRead : Pm5Operation {
        override val auditName = "hf14a_read"
    }
    data object Alert : Pm5Operation {
        override val auditName = "alert"
    }
    data class Rgb(val r: Int, val g: Int, val b: Int) : Pm5Operation {
        override val auditName = "rgb $r,$g,$b"
    }
    data class BleSetName(val name: String) : Pm5Operation {
        override val auditName = "ble_set_name $name"
    }
    data class WifiStart(val ssid: String, val password: String, val hostname: String, val port: Int) : Pm5Operation {
        override val auditName = "wifi_start $ssid port $port"
    }
    data object WifiStop : Pm5Operation {
        override val auditName = "wifi_stop"
    }
    data class AutooffSet(val enabled: Boolean?, val idleSeconds: Long?, val unplug: Boolean?) : Pm5Operation {
        override val auditName = "autooff_set"
    }
    data class PowersaveSet(val enabled: Boolean) : Pm5Operation {
        override val auditName = "powersave_set ${if (enabled) "on" else "off"}"
    }
}

interface Pm5Controlling {
    suspend fun run(operation: Pm5Operation): String
}

private fun espTxPowerDbm(level: Int): Int? = when {
    level in 0..14 -> -24 + level * 3
    level == 15 -> 20
    else -> null
}

private fun pm5HexSpaced(bytes: ByteArray): String =
    bytes.joinToString(" ") { "%02X".format(Locale.US, it.toInt() and 0xFF) }

private fun pm5CString(data: ByteArray, offset: Int, count: Int): String {
    val end = minOf(data.size, offset + count)
    if (offset >= end) return ""
    var nul = end
    for (i in offset until end) {
        if (data[i].toInt() == 0) {
            nul = i
            break
        }
    }
    return String(data, offset, nul - offset, Charsets.UTF_8)
}

internal fun pm5U16LE(data: ByteArray, offset: Int): Int =
    (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)

internal fun pm5I16LE(data: ByteArray, offset: Int): Int =
    ((data[offset].toInt() and 0xFF) or (data[offset + 1].toInt() shl 8))

internal fun pm5U32LE(data: ByteArray, offset: Int): Long =
    (data[offset].toLong() and 0xFFL) or
        ((data[offset + 1].toLong() and 0xFFL) shl 8) or
        ((data[offset + 2].toLong() and 0xFFL) shl 16) or
        ((data[offset + 3].toLong() and 0xFFL) shl 24)

internal fun pm5I32LE(data: ByteArray, offset: Int): Int =
    (data[offset].toInt() and 0xFF) or
        ((data[offset + 1].toInt() and 0xFF) shl 8) or
        ((data[offset + 2].toInt() and 0xFF) shl 16) or
        (data[offset + 3].toInt() shl 24)
