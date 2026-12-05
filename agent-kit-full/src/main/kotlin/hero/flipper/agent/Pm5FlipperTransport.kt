package hero.flipper.agent

import com.flipperdevices.protobuf.Main
import com.flipperdevices.protobuf.app.AppState
import com.flipperdevices.protobuf.app.DataExchangeRequest
import hero.flipper.kit.FlipperError
import hero.flipper.kit.FlipperRpcClient
import hero.flipper.kit.FlipperTransport
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration.Companion.seconds

/** Proxmark 5 CEP transport bridged through `/ext/apps/GPIO/pm5_bridge.fap` over Flipper RPC. */
class Pm5FlipperTransport private constructor(
    private val rpc: FlipperRpcClient,
    private val scope: CoroutineScope,
    private val incomingChannel: Channel<ByteArray>,
    private val readerJob: Job,
) : FlipperTransport {
    override val incoming: Flow<ByteArray> = incomingChannel.receiveAsFlow()
    private val closed = AtomicBoolean(false)

    override suspend fun send(data: ByteArray) {
        if (closed.get()) throw Pm5Error.NotConnected()
        try {
            rpc.call(
                Main(app_data_exchange_request = DataExchangeRequest(data_ = data.toByteString())),
                timeout = 15.seconds,
            )
        } catch (error: FlipperError) {
            throw Pm5Error.Transport(error.message ?: "Flipper RPC send failed")
        }
    }

    override suspend fun close() {
        if (!closed.compareAndSet(false, true)) return
        val appClosed = CompletableDeferred<Unit>()
        val watcher = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            rpc.unsolicitedMessages.collect { message ->
                if (message.app_state_response?.state == AppState.APP_CLOSED) {
                    appClosed.complete(Unit)
                    cancel()
                }
            }
        }
        try {
            withContext(NonCancellable) {
                val exited = runCatching { rpc.exitApp() }.isSuccess
                if (exited) {
                    withTimeoutOrNull(2_000L) { appClosed.await() }
                }
            }
        } finally {
            watcher.cancel()
            readerJob.cancel()
            incomingChannel.close()
        }
    }

    private enum class StartOutcome {
        STARTED,
        CLOSED,
        STREAM_ENDED,
    }

    companion object {
        const val APP_PATH = "/ext/apps/GPIO/pm5_bridge.fap"

        suspend fun connect(
            rpc: FlipperRpcClient,
            scope: CoroutineScope,
            startupTimeoutMs: Long = 12_000L,
        ): Pm5FlipperTransport {
            val incomingChannel = Channel<ByteArray>(Channel.UNLIMITED)
            val started = CompletableDeferred<StartOutcome>()

            val readerJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    rpc.unsolicitedMessages.collect { message ->
                        message.app_state_response?.let { state ->
                            if (state.state == AppState.APP_STARTED) {
                                started.complete(StartOutcome.STARTED)
                            } else if (state.state == AppState.APP_CLOSED) {
                                started.complete(StartOutcome.CLOSED)
                                cancel()
                            }
                        }
                        val bytes = message.app_data_exchange_request?.data_?.toByteArray()
                        if (bytes != null && bytes.isNotEmpty()) {
                            incomingChannel.trySend(bytes)
                        }
                    }
                } finally {
                    started.complete(StartOutcome.STREAM_ENDED)
                    incomingChannel.close()
                }
            }

            try {
                for (attempt in 0 until 6) {
                    try {
                        rpc.startApp(APP_PATH, "RPC")
                        break
                    } catch (error: FlipperError.Rpc) {
                        val msg = error.message.orEmpty()
                        val locked = msg.contains("APP_SYSTEM_LOCKED") || msg.contains("systemLocked", ignoreCase = true)
                        if (!locked || attempt == 5) throw error
                        delay(150L)
                    }
                }
            } catch (t: Throwable) {
                readerJob.cancel()
                incomingChannel.close()
                throw t
            }

            when (withTimeoutOrNull(startupTimeoutMs) { started.await() }) {
                StartOutcome.STARTED -> return Pm5FlipperTransport(rpc, scope, incomingChannel, readerJob)
                StartOutcome.CLOSED -> {
                    readerJob.cancel()
                    incomingChannel.close()
                    val detail = runCatching { rpc.appError() }.getOrNull()
                    throw Pm5Error.Transport(
                        detail ?: "Proxmark 5 CEP bridge closed before starting (check adapter orientation and side CEP cable)",
                    )
                }
                StartOutcome.STREAM_ENDED -> {
                    readerJob.cancel()
                    incomingChannel.close()
                    throw Pm5Error.NotConnected()
                }
                null -> {
                    readerJob.cancel()
                    incomingChannel.close()
                    withContext(NonCancellable) { runCatching { rpc.exitApp() } }
                    throw Pm5Error.Timeout()
                }
            }
        }
    }
}
