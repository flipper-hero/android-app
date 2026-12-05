package hero.flipper.agent

import java.io.ByteArrayOutputStream

object Pm5FrameConstants {
    const val CMD_MAGIC = 0x61334D50 // "PM3a" LE
    const val RESP_MAGIC = 0x62334D50 // "PM3b" LE
    const val CMD_POSTAMBLE_MAGIC = 0x3361 // "a3" LE
    const val RESP_POSTAMBLE_MAGIC = 0x3362 // "b3" LE
    const val MAX_NG_DATA_SIZE = 4064
    const val MAX_RESP_DATA_SIZE = 4096
    const val MAX_BUFFER_BYTES = 64 * 1024

    const val CMD_HEADER_LEN = 8
    const val RESP_HEADER_LEN = 10
    const val POSTAMBLE_LEN = 2
}

/** ISO/IEC 14443-A 16-bit CRC (init 0x6363, reflected polynomial 0x8408). Wire postamble is big-endian. */
fun pm5Crc14443a(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
    var crc = 0x6363
    for (i in offset until (offset + length)) {
        var ch = (data[i].toInt() and 0xFF) xor (crc and 0xFF)
        ch = (ch xor (ch shl 4)) and 0xFF
        crc = ((crc ushr 8) xor (ch shl 8) xor (ch shl 3) xor (ch ushr 4)) and 0xFFFF
    }
    return crc
}

fun encodePm5NgCommand(cmd: Int, payload: ByteArray = ByteArray(0), useCrc: Boolean = true): ByteArray {
    if (payload.size > Pm5FrameConstants.MAX_NG_DATA_SIZE) {
        throw Pm5Error.FrameTooLarge(payload.size)
    }
    val lenNg = (payload.size and 0x7FFF) or 0x8000
    val frame = ByteArray(Pm5FrameConstants.CMD_HEADER_LEN + payload.size + Pm5FrameConstants.POSTAMBLE_LEN)
    frame[0] = 0x50 // 'P'
    frame[1] = 0x4D // 'M'
    frame[2] = 0x33 // '3'
    frame[3] = 0x61 // 'a'
    frame[4] = (lenNg and 0xFF).toByte()
    frame[5] = ((lenNg ushr 8) and 0xFF).toByte()
    frame[6] = (cmd and 0xFF).toByte()
    frame[7] = ((cmd ushr 8) and 0xFF).toByte()
    if (payload.isNotEmpty()) {
        System.arraycopy(payload, 0, frame, Pm5FrameConstants.CMD_HEADER_LEN, payload.size)
    }
    val postOff = Pm5FrameConstants.CMD_HEADER_LEN + payload.size
    if (useCrc) {
        val crc = pm5Crc14443a(frame, 0, postOff)
        frame[postOff] = ((crc ushr 8) and 0xFF).toByte()
        frame[postOff + 1] = (crc and 0xFF).toByte()
    } else {
        frame[postOff] = (Pm5FrameConstants.CMD_POSTAMBLE_MAGIC and 0xFF).toByte()
        frame[postOff + 1] = ((Pm5FrameConstants.CMD_POSTAMBLE_MAGIC ushr 8) and 0xFF).toByte()
    }
    return frame
}

data class Pm5Response(
    val cmd: Int,
    val ng: Boolean,
    val status: Byte,
    val reason: Byte,
    val data: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Pm5Response) return false
        return cmd == other.cmd && ng == other.ng && status == other.status && reason == other.reason && data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = cmd
        result = 31 * result + ng.hashCode()
        result = 31 * result + status
        result = 31 * result + reason
        result = 31 * result + data.contentHashCode()
        return result
    }
}

class Pm5Decoder {
    private val buf = ByteArrayOutputStream()

    val buffered: Int get() = buf.size()

    fun push(chunk: ByteArray): List<Pm5Response> {
        if (buf.size() + chunk.size > Pm5FrameConstants.MAX_BUFFER_BYTES) {
            buf.reset()
            throw Pm5Error.FrameTooLarge(Pm5FrameConstants.MAX_BUFFER_BYTES)
        }
        buf.write(chunk)

        var bytes = buf.toByteArray()
        var pos = 0
        val frames = ArrayList<Pm5Response>()
        val placeholder0 = (Pm5FrameConstants.RESP_POSTAMBLE_MAGIC and 0xFF).toByte()
        val placeholder1 = ((Pm5FrameConstants.RESP_POSTAMBLE_MAGIC ushr 8) and 0xFF).toByte()

        while (true) {
            val magicIdx = findRespMagic(bytes, pos)
            if (magicIdx < 0) {
                pos = maxOf(pos, bytes.size - 3)
                break
            }
            pos = magicIdx
            if (bytes.size - pos < Pm5FrameConstants.RESP_HEADER_LEN) {
                break
            }
            val lenNg = (bytes[pos + 4].toInt() and 0xFF) or ((bytes[pos + 5].toInt() and 0xFF) shl 8)
            val length = lenNg and 0x7FFF
            if (length > Pm5FrameConstants.MAX_RESP_DATA_SIZE) {
                pos += 1
                continue
            }
            val total = Pm5FrameConstants.RESP_HEADER_LEN + length + Pm5FrameConstants.POSTAMBLE_LEN
            if (bytes.size - pos < total) {
                break
            }
            val postOff = pos + Pm5FrameConstants.RESP_HEADER_LEN + length
            val p0 = bytes[postOff]
            val p1 = bytes[postOff + 1]
            val expectedCrc = pm5Crc14443a(bytes, pos, Pm5FrameConstants.RESP_HEADER_LEN + length)
            val c0 = ((expectedCrc ushr 8) and 0xFF).toByte()
            val c1 = (expectedCrc and 0xFF).toByte()
            val validPost = (p0 == placeholder0 && p1 == placeholder1) || (p0 == c0 && p1 == c1)
            if (!validPost) {
                pos += 1
                continue
            }
            val status = bytes[pos + 6]
            val reason = bytes[pos + 7]
            val cmd = (bytes[pos + 8].toInt() and 0xFF) or ((bytes[pos + 9].toInt() and 0xFF) shl 8)
            val payload = bytes.copyOfRange(pos + Pm5FrameConstants.RESP_HEADER_LEN, postOff)
            frames.add(
                Pm5Response(
                    cmd = cmd,
                    ng = (lenNg and 0x8000) != 0,
                    status = status,
                    reason = reason,
                    data = payload,
                ),
            )
            pos += total
        }

        buf.reset()
        if (pos < bytes.size) {
            buf.write(bytes, pos, bytes.size - pos)
        }
        return frames
    }

    private fun findRespMagic(bytes: ByteArray, start: Int): Int {
        for (i in start..(bytes.size - 4)) {
            if (bytes[i] == 0x50.toByte() &&
                bytes[i + 1] == 0x4D.toByte() &&
                bytes[i + 2] == 0x33.toByte() &&
                bytes[i + 3] == 0x62.toByte()
            ) {
                return i
            }
        }
        return -1
    }
}
