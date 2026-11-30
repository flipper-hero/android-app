package hero.flipper.app

import android.content.Context
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.first

private val Context.heroStore by preferencesDataStore(name = "hero")

data class StoredPrefs(
    val autoApproveMedium: Boolean = false,
    val autoConnect: Boolean = true,
    val readAloud: Boolean = false,
    val model: String = "anthropic/claude-sonnet-4.5",
    val provider: String = "openrouter",
    val baseURL: String = "https://openrouter.ai/api/v1",
    val lastDeviceAddress: String = "",
)

class HeroPrefs(private val context: Context) {
    private val autoApprove = booleanPreferencesKey("auto_approve_medium")
    private val autoConnect = booleanPreferencesKey("auto_connect")
    private val readAloud = booleanPreferencesKey("read_aloud")
    private val model = stringPreferencesKey("model")
    private val provider = stringPreferencesKey("provider")
    private fun modelFor(id: String) = stringPreferencesKey("model.$id")
    private fun urlFor(id: String) = stringPreferencesKey("base_url.$id")
    private val lastDeviceAddress = stringPreferencesKey("last_device_address")

    suspend fun load(): StoredPrefs {
        val prefs = context.heroStore.data.first()
        val chosenProvider = prefs[provider] ?: "openrouter"
        val fallbackProvider = hero.flipper.agent.AIProvider.from(chosenProvider)
        return StoredPrefs(
            autoApproveMedium = prefs[autoApprove] ?: false,
            autoConnect = prefs[autoConnect] ?: true,
            readAloud = prefs[readAloud] ?: false,
            model = prefs[modelFor(chosenProvider)]
                ?: prefs[model]
                ?: (fallbackProvider?.defaultModel ?: ""),
            provider = chosenProvider,
            baseURL = prefs[urlFor(chosenProvider)]
                ?: (fallbackProvider?.baseURL ?: ""),
            lastDeviceAddress = prefs[lastDeviceAddress] ?: "",
        )
    }

    suspend fun providerSettings(id: String): Pair<String, String> {
        val prefs = context.heroStore.data.first()
        val selected = hero.flipper.agent.AIProvider.from(id) ?: hero.flipper.agent.AIProvider.OpenRouter
        return (prefs[modelFor(id)] ?: selected.defaultModel) to (prefs[urlFor(id)] ?: selected.baseURL)
    }

    suspend fun save(value: StoredPrefs) {
        context.heroStore.edit { prefs ->
            prefs[autoApprove] = value.autoApproveMedium
            prefs[autoConnect] = value.autoConnect
            prefs[readAloud] = value.readAloud
            prefs[model] = value.model
            prefs[provider] = value.provider
            prefs[modelFor(value.provider)] = value.model
            prefs[urlFor(value.provider)] = value.baseURL
            prefs[lastDeviceAddress] = value.lastDeviceAddress
        }
    }
}

/** Android Keystore AES-256-GCM backed provider keys. Tool results never receive these values. */
class ProviderSecrets(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun store(provider: String, key: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, secretKey())
        }
        val iv = cipher.iv
        require(iv.isNotEmpty() && iv.size <= 64) { "Unexpected GCM IV length" }
        val ciphertext = cipher.doFinal(key.toByteArray(Charsets.UTF_8))
        val payload = byteArrayOf(iv.size.toByte()) + iv + ciphertext
        prefs.edit().putString(provider, Base64.encodeToString(payload, Base64.NO_WRAP)).apply()
    }

    @Synchronized
    fun remove(provider: String) {
        prefs.edit().remove(provider).apply()
    }

    @Synchronized
    fun stored(provider: String): Boolean = !prefs.getString(provider, null).isNullOrEmpty()

    @Synchronized
    fun read(provider: String): String? {
        val encoded = prefs.getString(provider, null) ?: return null
        return try {
            val payload = Base64.decode(encoded, Base64.DEFAULT)
            if (payload.isEmpty()) return null
            val ivLength = payload[0].toInt() and 0xFF
            if (ivLength !in 12..64 || payload.size <= 1 + ivLength) return null
            val iv = payload.copyOfRange(1, 1 + ivLength)
            val ciphertext = payload.copyOfRange(1 + ivLength, payload.size)
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            }
            cipher.doFinal(ciphertext).toString(Charsets.UTF_8).takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = store.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val PREFS_NAME = "provider_keys_v2"
        const val KEY_ALIAS = "hero_provider_key_v2"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
    }
}

class ReadAloud(context: Context) {
    private val tts = TextToSpeech(context) { }
    @Volatile
    var speaking: Boolean = false
        private set

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { speaking = true }
            override fun onDone(utteranceId: String?) { speaking = false }
            override fun onError(utteranceId: String?) { speaking = false }
        })
    }

    fun speak(text: String) {
        val plain = stripMarkdown(text)
        if (plain.isNotEmpty()) tts.speak(plain, TextToSpeech.QUEUE_FLUSH, null, "hero")
    }

    fun stop() {
        tts.stop()
        speaking = false
    }

    fun shutdown() { tts.shutdown() }

    companion object {
        internal fun stripMarkdown(markdown: String): String = markdown
            .replace(Regex("```[a-zA-Z0-9_-]*\\n?"), " ")
            .replace("```", " ")
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex("`([^`]*)`"), "$1")
            .replace(Regex("(?m)^\\s{0,3}#{1,6}\\s+"), "")
            .replace(Regex("(?m)^\\s{0,3}>+\\s?"), "")
            .replace(Regex("(?m)^\\s{0,3}(?:[-*+]|\\d+\\.)\\s+"), "")
            .replace(Regex("[*_~]{1,3}"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}

class VoiceInput(context: Context) {
    private val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
    private var listening = false

    fun listen(onText: (String) -> Unit, onError: (String) -> Unit) {
        listening = true
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { listening = false }
            override fun onError(error: Int) {
                listening = false
                onError("Speech input failed ($error)")
            }
            override fun onResults(results: Bundle?) {
                listening = false
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isNotEmpty()) onText(text)
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = android.content.Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        recognizer.startListening(intent)
    }

    fun stop() {
        if (!listening) return
        listening = false
        runCatching { recognizer.stopListening() }
    }

    fun destroy() {
        listening = false
        runCatching { recognizer.destroy() }
    }
}
