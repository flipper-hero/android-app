package hero.flipper.app

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import hero.flipper.agent.FlipperControlling
import hero.flipper.kit.FlipperKey
import hero.flipper.kit.FlipperRpcClient
import hero.flipper.kit.FlipperScreenFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class RemoteController(
    private val scope: CoroutineScope,
    private val pipe: FlipperControlling,
    private val getConnected: () -> Boolean,
    private val getRpc: () -> FlipperRpcClient?,
    private val renderFrame: (FlipperScreenFrame) -> Bitmap? = ::renderFrameBitmap,
) {
    var screenBitmap by mutableStateOf<Bitmap?>(null)
    var screenLive by mutableStateOf(false)
    var remoteError by mutableStateOf<String?>(null)

    private var screenJob: Job? = null

    fun pressPad(key: FlipperKey, long: Boolean) {
        scope.launch {
            try {
                pipe.press(key, long)
                remoteError = null
            } catch (error: Exception) {
                remoteError = error.message
            }
        }
    }

    fun watchScreen(active: Boolean) {
        screenJob?.cancel()
        screenJob = null
        if (!active || !getConnected()) {
            screenLive = false
            return
        }
        val client = getRpc() ?: run {
            screenLive = false
            return
        }
        screenJob = scope.launch {
            var started = false
            val framesJob = launch(start = CoroutineStart.UNDISPATCHED) {
                client.screenFrames().collect { frame ->
                    val rendered = withContext(Dispatchers.Default) { renderFrame(frame) }
                    screenBitmap = rendered
                    screenLive = true
                    remoteError = null
                }
            }
            try {
                client.acquireScreenStream()
                started = true
                framesJob.join()
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                screenLive = false
                remoteError = error.message
            } finally {
                withContext(NonCancellable) {
                    framesJob.cancel()
                    if (started) runCatching { client.releaseScreenStream() }
                }
            }
        }
    }

    fun reset() {
        screenJob?.cancel()
        screenJob = null
        screenLive = false
        screenBitmap = null
        remoteError = null
    }
}

private fun renderFrameBitmap(frame: FlipperScreenFrame): Bitmap {
    val (width, height) = frame.displaySize
    val scale = 4
    val outWidth = width * scale
    val outHeight = height * scale
    val bitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
    val pixels = IntArray(outWidth * outHeight)
    val ink = 0xFF160E06.toInt()
    val backlight = 0xFFFF8200.toInt()
    for (y in 0 until height) {
        for (x in 0 until width) {
            val color = if (frame.pixel(x, y)) ink else backlight
            for (dy in 0 until scale) {
                val row = (y * scale + dy) * outWidth
                val startX = x * scale
                for (dx in 0 until scale) {
                    pixels[row + startX + dx] = color
                }
            }
        }
    }
    bitmap.setPixels(pixels, 0, outWidth, 0, 0, outWidth, outHeight)
    return bitmap
}
