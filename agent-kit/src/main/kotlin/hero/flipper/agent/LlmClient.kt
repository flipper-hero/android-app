package hero.flipper.agent

import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class AIProvider(val wire: String, val displayName: String, val baseURL: String, val defaultModel: String) {
    OpenRouter("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "anthropic/claude-sonnet-4.5"),
    Ai2342("ai2342", "2342.ai", "https://2342.ai/v1", ""),
    Blackbit("blackbit", "Blackbit", "https://void.blackbit.sh/v1", "zai_glm_5_2"),
    OrcaRouter("orcarouter", "OrcaRouter", "https://api.orcarouter.ai/v1", "orcarouter/auto"),
    Zai("zai", "Z.ai", "https://api.z.ai/api/paas/v4", "glm-5.3-flash"),
    Kimi("kimi", "Kimi", "https://api.moonshot.ai/v1", "kimi-k3"),
    Qwen("qwen", "Qwen Cloud", "https://dashscope-intl.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
    Minimax("minimax", "MiniMax", "https://api.minimax.io/v1", "MiniMax-M3"),
    ;

    val documentationURL: String get() = when (this) {
        OpenRouter -> "https://openrouter.ai/docs"
        Ai2342 -> "https://2342.ai/en/messages-responses-api-proxy"
        Blackbit -> "https://docs.blackbit.sh"
        OrcaRouter -> "https://docs.orcarouter.ai/introduction"
        Zai -> "https://docs.z.ai/guides/overview/quick-start"
        Kimi -> "https://platform.moonshot.ai/docs/guide/start-using-kimi-api"
        Qwen -> "https://www.alibabacloud.com/help/en/model-studio/compatibility-of-openai-with-dashscope"
        Minimax -> "https://platform.minimax.io/docs/api-reference/text-openai-api"
    }

    fun validatedBaseURL(address: String): String {
        val trimmed = address.trim()
        val uri = try { URI(trimmed) } catch (_: Exception) { throw ProviderError.InvalidEndpoint() }
        val host = uri.host?.lowercase() ?: throw ProviderError.InvalidEndpoint()
        if (uri.scheme != "https" || uri.userInfo != null || uri.query != null || uri.fragment != null) {
            throw ProviderError.InvalidEndpoint()
        }
        if (uri.port != -1 && uri.port != 443) throw ProviderError.InvalidEndpoint()
        val allowed = when (this) {
            OpenRouter -> host == "openrouter.ai"
            Ai2342 -> host == "2342.ai"
            Blackbit -> host == "void.blackbit.sh"
            OrcaRouter -> host == "api.orcarouter.ai"
            Zai -> host == "api.z.ai" || host == "open.bigmodel.cn"
            Kimi -> host == "api.moonshot.ai" || host == "api.moonshot.cn"
            Qwen -> host == "dashscope-intl.aliyuncs.com" || host == "dashscope-us.aliyuncs.com" ||
                host == "dashscope.aliyuncs.com" || host.endsWith(".maas.aliyuncs.com")
            Minimax -> host == "api.minimax.io" || host == "api.minimaxi.com"
        }
        if (!allowed) throw ProviderError.InvalidEndpoint()
        return trimmed
    }

    companion object {
        fun from(raw: String): AIProvider? = entries.firstOrNull { it.wire == raw }
    }
}

sealed class ProviderError(message: String) : Exception(message) {
    class InvalidEndpoint : ProviderError(L("Use an HTTPS API URL from this provider."))
    class MissingKey : ProviderError(L("Add an API key in Settings first."))
    class MissingModel : ProviderError(L("Choose a model first."))
    class EmptyReply : ProviderError(L("The model did not reply. Try another model."))
    class ModelsUnavailable : ProviderError(L("No model list is available. Enter a model ID from the provider documentation."))
    class Status(code: Int) : ProviderError(L("API request failed (HTTP %lld). Check your key, model and account credit.", code))
}

data class AIModel(val id: String, val name: String)

enum class ChatRole { system, user, assistant, tool }

data class ToolCall(val id: String, val name: String, val arguments: String)

data class ChatMessage(
    val role: ChatRole,
    val content: String? = null,
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallID: String? = null,
    val images: List<ByteArray> = emptyList(),
    val reasoning: Map<String, Any> = emptyMap(),
    val isAutomaticAttachment: Boolean = false,
)

interface LlmClient {
    suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage
}

class ChatCompletionsClient(
    val apiKey: String,
    val model: String,
    val provider: AIProvider = AIProvider.OpenRouter,
    var connectionTest: Boolean = false,
) {
    fun makeRequestBody(messages: List<ChatMessage>, tools: List<ToolSpec>): ByteArray {
        val wire = JSONArray()
        for (message in messages) {
            val item = JSONObject().put("role", message.role.name)
            if (message.images.isNotEmpty()) {
                val parts = JSONArray()
                if (!message.content.isNullOrEmpty()) {
                    parts.put(JSONObject().put("type", "text").put("text", message.content))
                }
                for (image in message.images) {
                    val mime = if (image.size >= 4 && image[0] == 0x89.toByte() && image[1] == 0x50.toByte()) "image/png" else "image/jpeg"
                    val b64 = java.util.Base64.getEncoder().encodeToString(image)
                    parts.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:$mime;base64,$b64")))
                }
                item.put("content", parts)
            } else if (message.content != null) {
                item.put("content", message.content)
            } else if (message.role == ChatRole.assistant) {
                item.put("content", JSONObject.NULL)
            }
            if (message.toolCalls.isNotEmpty()) {
                val calls = JSONArray()
                for (call in message.toolCalls) {
                    calls.put(
                        JSONObject()
                            .put("id", call.id)
                            .put("type", "function")
                            .put("function", JSONObject().put("name", call.name).put("arguments", call.arguments)),
                    )
                }
                item.put("tool_calls", calls)
            }
            if (message.toolCallID != null) item.put("tool_call_id", message.toolCallID)
            if (message.role == ChatRole.assistant) {
                for ((key, value) in message.reasoning) {
                    if (key in reasoningKeys) item.put(key, value)
                }
            }
            wire.put(item)
        }
        val body = JSONObject().put("model", model).put("messages", wire)
        if (provider == AIProvider.Ai2342) body.put("max_tokens", 8192)
        if (provider == AIProvider.OpenRouter) body.put("temperature", 0.2)
        if (provider == AIProvider.Minimax) body.put("reasoning_split", true)
        if (connectionTest) {
            body.put("max_tokens", 1024)
            if (provider == AIProvider.Minimax && model == "MiniMax-M3") body.put("thinking", JSONObject().put("type", "disabled"))
            if (provider == AIProvider.Kimi && model == "kimi-k3") body.put("reasoning_effort", "low")
        }
        if (tools.isNotEmpty()) {
            val encoded = JSONArray()
            for (spec in tools) {
                encoded.put(
                    JSONObject().put("type", "function").put(
                        "function",
                        JSONObject().put("name", spec.name).put("description", spec.description).put("parameters", spec.parameters),
                    ),
                )
            }
            body.put("tools", encoded)
            body.put("tool_choice", "auto")
        }
        return body.toString().encodeToByteArray()
    }

    companion object {
        private val reasoningKeys = setOf("reasoning_content", "reasoning_details", "reasoning")

        fun parseResponse(data: ByteArray): ChatMessage {
            val root = try { JSONObject(data.decodeToString()) } catch (_: Exception) {
                throw LLMError.Malformed("not JSON")
            }
            val choices = root.optJSONArray("choices") ?: throw LLMError.Malformed("no choices")
            if (choices.length() == 0) throw LLMError.Malformed("no choices")
            val message = choices.getJSONObject(0).optJSONObject("message") ?: throw LLMError.Malformed("no choices")
            val calls = ArrayList<ToolCall>()
            val rawCalls = message.optJSONArray("tool_calls")
            if (rawCalls != null) {
                for (i in 0 until rawCalls.length()) {
                    val raw = rawCalls.getJSONObject(i)
                    val fn = raw.optJSONObject("function") ?: continue
                    val id = raw.optString("id", "")
                    val name = fn.optString("name", "")
                    if (id.isEmpty() || name.isEmpty()) continue
                    calls.add(ToolCall(id, name, fn.optString("arguments", "{}")))
                }
            }
            val content = if (message.isNull("content")) null else message.optString("content", null)
            val reasoning = reasoningKeys.filter { message.has(it) && !message.isNull(it) }
                .associateWith { message.get(it) }
            return ChatMessage(ChatRole.assistant, content, calls, reasoning = reasoning)
        }
    }
}

sealed class LLMError(message: String) : Exception(message) {
    class Malformed(why: String) : LLMError(L("Unexpected model response: %@", why))
}

data class HttpResponse(val status: Int, val body: ByteArray, val location: String? = null)

interface HttpClient {
    suspend fun request(
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
    ): HttpResponse

    suspend fun requestNoRedirects(
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
    ): HttpResponse = request(url, headers, body)
}

/** POST or GET through HttpURLConnection. Used by the app. */
class UrlHttp : HttpClient {
    override suspend fun request(url: String, headers: Map<String, String>, body: ByteArray?): HttpResponse =
        execute(url, headers, body, followRedirects = true)

    override suspend fun requestNoRedirects(url: String, headers: Map<String, String>, body: ByteArray?): HttpResponse =
        execute(url, headers, body, followRedirects = false)

    private suspend fun execute(
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        followRedirects: Boolean,
    ): HttpResponse = withContext(Dispatchers.IO) {
        val connection = (URI(url).toURL().openConnection() as HttpURLConnection)
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.requestMethod = if (body == null) "GET" else "POST"
            val hasAuth = headers.keys.any { it.equals("Authorization", ignoreCase = true) }
            // Never forward Authorization keys or bypass caller redirect checks.
            connection.instanceFollowRedirects = followRedirects && !hasAuth
            headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            HttpResponse(status, bytes, connection.getHeaderField("Location"))
        } finally {
            connection.disconnect()
        }
    }
}

class CompletingClient(
    private val http: HttpClient,
    private val apiKey: String,
    private val model: String,
    private val provider: AIProvider,
    private val baseURL: String = provider.baseURL,
    private val connectionTest: Boolean = false,
) : LlmClient {
    override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
        val wire = ChatCompletionsClient(apiKey, model, provider)
        if (model.isBlank()) throw ProviderError.MissingModel()
        wire.connectionTest = connectionTest
        val url = provider.validatedBaseURL(baseURL).trimEnd('/') + "/chat/completions"
        val headers = HashMap<String, String>()
        headers["Authorization"] = "Bearer $apiKey"
        headers["Content-Type"] = "application/json"
        if (provider == AIProvider.OpenRouter) {
            headers["X-Title"] = "FlipperHero"
        }
        val response = http.request(url, headers, wire.makeRequestBody(messages, tools))
        if (response.status !in 200..299) throw ProviderError.Status(response.status)
        return ChatCompletionsClient.parseResponse(response.body)
    }
}
