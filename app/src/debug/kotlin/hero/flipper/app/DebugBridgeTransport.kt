package hero.flipper.app

import hero.flipper.kit.FlipperTransport
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class DebugTcpTransport(
    private val host: String,
    private val port: Int,
) : FlipperTransport {
    private val channel = Channel<ByteArray>(Channel.BUFFERED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closed = AtomicBoolean(false)
    private val writeLock = Any()
    @Volatile private var socket: Socket? = null
    private var readerJob: Job? = null

    var onDisconnected: ((FlipperTransport) -> Unit)? = null

    override val incoming: Flow<ByteArray> = channel.receiveAsFlow()

    suspend fun connect() = withContext(Dispatchers.IO) {
        require(host == "127.0.0.1" || host == "localhost") {
            "Debug bridge only allows loopback connections"
        }
        require(port in 1..65535) { "Invalid debug bridge port: $port" }
        val client = Socket()
        try {
            client.tcpNoDelay = true
            client.connect(InetSocketAddress(host, port), 5_000)
        } catch (error: Throwable) {
            runCatching { client.close() }
            throw error
        }
        socket = client
        readerJob = scope.launch {
            val buffer = ByteArray(4096)
            try {
                val input = client.getInputStream()
                while (!closed.get()) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > 0) channel.send(buffer.copyOf(count))
                }
            } catch (_: Exception) {
            } finally {
                val selfClosed = closed.getAndSet(true)
                runCatching { client.close() }
                channel.close()
                if (!selfClosed) onDisconnected?.invoke(this@DebugTcpTransport)
            }
        }
    }

    override suspend fun send(data: ByteArray) = withContext(Dispatchers.IO) {
        val active = socket ?: throw IllegalStateException("Debug bridge not connected")
        synchronized(writeLock) {
            val output = active.getOutputStream()
            output.write(data)
            output.flush()
        }
    }

    override suspend fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { socket?.close() }
            socket = null
            readerJob?.cancel()
            channel.close()
            scope.cancel()
        }
    }
}

internal suspend fun openDebugBridgeTransport(
    host: String,
    port: Int,
    onDisconnected: (FlipperTransport) -> Unit,
): FlipperTransport {
    val transport = DebugTcpTransport(host, port)
    transport.onDisconnected = onDisconnected
    transport.connect()
    return transport
}
