package hero.flipper.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var afterPermission: (() -> Unit)? = null
    private var requestedPermissions = emptyArray<String>()
    private val cameraFile get() = File(cacheDir, "camera/chat.jpg")
    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        if (!saved) {
            cameraFile.delete()
            return@registerForActivityResult
        }
        val path = cameraFile.path
        lifecycleScope.launch {
            val encoded = try {
                withContext(Dispatchers.IO) { decodeAndCompressCameraImage(path) }
            } finally {
                withContext(Dispatchers.IO) { cameraFile.delete() }
            }
            if (encoded != null) {
                (application as HeroApp).model.attachPhotoBytes(encoded)
            }
        }
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val continuation = afterPermission
        afterPermission = null
        if (requestedPermissions.all { result[it] == true }) continuation?.invoke()
        else (application as HeroApp).model.statusMessage = getString(R.string.permission_denied)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        val model = (application as HeroApp).model
        model.voiceContext = this
        model.requestPermissions = { requested, continuation ->
            if (afterPermission == null) {
                requestedPermissions = requested
                afterPermission = continuation
                permissions.launch(requested)
            }
        }
        model.openCamera = {
            cameraFile.parentFile?.mkdirs()
            camera.launch(FileProvider.getUriForFile(this, "$packageName.files", cameraFile))
        }
        setContent { HeroAppRoot(model) }
        handleIntent(intent)
    }

    override fun onDestroy() {
        val model = (application as HeroApp).model
        if (model.voiceContext === this) {
            model.voiceContext = null
            model.requestPermissions = null
            model.openCamera = null
        }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (BuildConfig.DEBUG) {
            val port = intent?.getIntExtra("debug_bridge_port", 0) ?: 0
            if (port in 1..65535) {
                (application as HeroApp).model.connectDebugBridge(port = port)
            }
        }
        val kind = intent?.getStringExtra(HeroShortcuts.extra)?.let { raw ->
            HeroShortcut.entries.firstOrNull { it.name == raw }
        } ?: return
        (application as HeroApp).model.openShortcut(kind)
    }

    private fun decodeAndCompressCameraImage(path: String): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > 2048) inSampleSize *= 2
        }
        val decoded = BitmapFactory.decodeFile(path, options) ?: return null
        val matrix = Matrix().apply {
            when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(270f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
            }
        }
        val photo = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (photo !== decoded) decoded.recycle()
        return ByteArrayOutputStream().use { stream ->
            photo.compress(Bitmap.CompressFormat.JPEG, 85, stream)
            photo.recycle()
            stream.toByteArray()
        }
    }
}
