package hero.flipper.agent

import hero.flipper.kit.FlipperTransport
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object Pm5TcpTarget {
    const val DEFAULT_PORT = 18888

    fun parse(raw: String): Pair<String, Int> {
        var trimmed = raw.trim()
        if (trimmed.startsWith("tcp:")) {
            trimmed = trimmed.removePrefix("tcp:")
        }
        if (trimmed.isEmpty()) throw Pm5Error.InvalidArgument("TCP host cannot be empty")
        if (trimmed.startsWith("[")) {
            val close = trimmed.indexOf(']')
            if (close < 0) throw Pm5Error.InvalidArgument("Invalid IPv6 host syntax")
            val host = trimmed.substring(1, close)
            val rest = trimmed.substring(close + 1)
            if (rest.isEmpty()) return host to DEFAULT_PORT
            if (!rest.startsWith(":")) throw Pm5Error.InvalidArgument("Invalid TCP port")
            val port = rest.drop(1).toIntOrNull()
            if (port == null || port !in 1..65535) throw Pm5Error.InvalidArgument("Invalid TCP port")
            return host to port
        }
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx >= 0 && trimmed.indexOf(':', colonIdx + 1) < 0) {
            val host = trimmed.substring(0, colonIdx)
            val port = trimmed.substring(colonIdx + 1).toIntOrNull()
            if (host.isEmpty() || port == null || port !in 1..65535) {
                throw Pm5Error.InvalidArgument("Invalid TCP host or port")
            }
            return host to port
        }
        return trimmed to DEFAULT_PORT
    }
}

/** Raw TCP byte-stream transport for Proxmark 5 BWM Wi-Fi (`host[:18888]`). */
class Pm5TcpTransport private constructor(
    private val socket: Socket,
    private val input: InputStream,
    private val output: OutputStream,
) : FlipperTransport {
    private val incomingChannel = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = incomingChannel.receiveAsFlow()
    private val writeMutex = Mutex()
    private val closed = AtomicBoolean(false)

    init {
        thread(isDaemon = true, name = "pm5-tcp-read") {
            val buf = ByteArray(4096)
            try {
                while (!closed.get()) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    incomingChannel.trySend(buf.copyOf(n))
                }
            } catch (_: Exception) {
                // Socket closed or reset.
            } finally {
                closed.set(true)
                incomingChannel.close()
            }
        }
    }

    override suspend fun send(data: ByteArray) {
        writeMutex.withLock {
            if (closed.get()) throw Pm5Error.NotConnected()
            withContext(Dispatchers.IO) {
                try {
                    output.write(data)
                    output.flush()
                } catch (e: Exception) {
                    throw Pm5Error.Transport(e.message ?: "TCP write failed")
                }
            }
        }
    }

    override suspend fun close() {
        if (!closed.compareAndSet(false, true)) return
        withContext(Dispatchers.IO) {
            runCatching { socket.close() }
        }
        incomingChannel.close()
    }

    companion object {
        suspend fun connect(target: String, timeoutMs: Int = 8_000): Pm5TcpTransport {
            val (host, port) = Pm5TcpTarget.parse(target)
            return withContext(Dispatchers.IO) {
                val socket = Socket()
                try {
                    socket.connect(InetSocketAddress(host, port), timeoutMs)
                    socket.tcpNoDelay = true
                    Pm5TcpTransport(socket, socket.getInputStream(), socket.getOutputStream())
                } catch (e: Exception) {
                    runCatching { socket.close() }
                    throw Pm5Error.Transport("tcp connect $host:$port: ${e.message ?: "failed"}")
                }
            }
        }
    }
}
