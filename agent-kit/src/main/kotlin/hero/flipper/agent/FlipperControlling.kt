package hero.flipper.agent

import hero.flipper.kit.FlipperApp
import hero.flipper.kit.FlipperDirEntry
import hero.flipper.kit.FlipperKey
import hero.flipper.kit.FlipperScreenFrame
import hero.flipper.kit.FlipperStorageInfo
import hero.flipper.kit.ScreenPng
import kotlin.time.Duration

interface FlipperControlling {
    suspend fun deviceInfo(): Map<String, String>
    suspend fun powerInfo(): Map<String, String>
    suspend fun storageInfo(path: String): FlipperStorageInfo
    suspend fun list(path: String): List<FlipperDirEntry>
    suspend fun stat(path: String): FlipperDirEntry
    suspend fun read(path: String, maxBytes: Int): ByteArray
    suspend fun write(path: String, data: ByteArray)
    suspend fun makeDirectory(path: String)
    suspend fun delete(path: String, recursive: Boolean)
    suspend fun rename(from: String, to: String)
    suspend fun startApp(name: String, args: String)
    suspend fun transmitOnce(app: FlipperApp, path: String, button: String, hold: Duration)
    suspend fun emulate(app: FlipperApp, path: String)
    suspend fun loadBadKeyboardScript(path: String)
    suspend fun exitApp()
    suspend fun playAlert()
    suspend fun setDeviceName(name: String)
    suspend fun customDeviceName(): String?
    suspend fun captureScreen(timeout: Duration): FlipperScreenFrame
    suspend fun press(key: FlipperKey, long: Boolean)
    suspend fun headerSetMode(pin: String, output: Boolean, pullUp: Boolean?) {
        throw UnsupportedOperationException("not in this edition")
    }
    suspend fun headerRead(pin: String): Boolean = throw UnsupportedOperationException("not in this edition")
    suspend fun headerWrite(pin: String, level: Boolean) {
        throw UnsupportedOperationException("not in this edition")
    }
    suspend fun sendRaw(request: String): String = throw UnsupportedOperationException("not in this edition")
    suspend fun marauder(action: String, mode: String, seconds: Int, index: Int?): String =
        throw UnsupportedOperationException("not in this edition")
}

data class AppSettingsSnapshot(
    var yolo: Boolean,
    var yoloAsksAfterReading: Boolean,
    var autoApproveMedium: Boolean,
    var readAloud: Boolean,
    var autoConnect: Boolean,
    var model: String,
    var apiKeyStored: Boolean,
    var provider: String = "openrouter",
    var apiBaseURL: String = "https://openrouter.ai/api/v1",
    var engagementActive: Boolean = false,
    var engagementSummary: String = "off",
    var usageAnalytics: Boolean = false,
)

interface AppControls {
    suspend fun settings(): AppSettingsSnapshot
    suspend fun setReadAloud(enabled: Boolean)
    suspend fun setAutoConnect(enabled: Boolean)
    suspend fun setUsageAnalytics(enabled: Boolean)
    suspend fun setYolo(enabled: Boolean)
    suspend fun setYoloAsksAfterReading(enabled: Boolean)
    suspend fun setAutoApproveMedium(enabled: Boolean)
    suspend fun setModel(model: String)
    suspend fun setProvider(provider: AIProvider, baseURL: String?)
    suspend fun listModels(): List<AIModel>
    suspend fun testConnection()
    suspend fun setEngagement(state: EngagementState)
    suspend fun restartDevice()
    suspend fun startFirmwareUpdate(): String
    suspend fun firmwareUpdateStatus(): String
    suspend fun cancelFirmwareUpdate(): String
}

fun renderScreen(frame: FlipperScreenFrame): ByteArray? = try {
    ScreenPng.png(frame)
} catch (_: Exception) {
    null
}
