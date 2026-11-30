package hero.flipper.agent

import kotlinx.coroutines.sync.Mutex

sealed class AgentEvent {
    data class ToolStarted(val name: String, val summary: String) : AgentEvent()
    data class ToolFinished(val name: String, val summary: String, val arguments: String, val result: ToolResult) : AgentEvent()
}

class AgentSession(
    private val llm: LlmClient,
    private val executor: ToolExecutor,
    private val edition: AgentEdition = StoreEdition,
    private val tools: List<ToolSpec> = ToolCatalog.specs(edition),
    profile: DeviceProfile? = null,
    seed: List<ChatMessage> = emptyList(),
    engagement: EngagementState = EngagementState.inactive,
    compactionPolicy: ContextCompactionPolicy = ContextCompactionPolicy(),
) {
    private val nonce = executor.nonce
    private var profile = profile
    private var engagement = engagement
    private val history = ArrayList<ChatMessage>()
    private val compactor = ContextCompactor(compactionPolicy)
    private val sendMutex = Mutex()
    var compactionCount = 0
        private set

    init {
        history.add(systemMessage())
        history.addAll(seed.filter { it.role != ChatRole.system })
    }

    val messages: List<ChatMessage> get() = history.toList()

    fun updateProfile(profile: DeviceProfile) {
        this.profile = profile
        history[0] = systemMessage()
    }

    fun updateEngagement(state: EngagementState) {
        engagement = state
        history[0] = systemMessage()
    }

    suspend fun reset() {
        val system = history[0]
        history.clear()
        history.add(system)
        executor.newUserTurn()
    }

    suspend fun send(text: String, images: List<ByteArray> = emptyList(), onEvent: (AgentEvent) -> Unit = {}): String {
        if (!sendMutex.tryLock()) throw LLMError.Malformed(L("Another request is already in progress."))
        try {
            executor.newUserTurn()
            history.add(ChatMessage(ChatRole.user, text, images = images))
            for (step in 0 until maxSteps) {
                val context = compactor.prepare(pruneOldCaptures(history), ContextCompactor.toolTokens(tools))
                if (context.compacted) compactionCount++
                val reply = try {
                    llm.complete(context.messages, tools)
                } catch (error: Throwable) {
                    if (step == 0 && history.lastOrNull()?.role == ChatRole.user) {
                        history.removeAt(history.lastIndex)
                    }
                    throw error
                }
                history.add(reply)
                if (reply.toolCalls.isEmpty()) return reply.content ?: ""
                val captures = ArrayList<ByteArray>()
                for (call in reply.toolCalls) {
                    val summary = describe(call)
                    onEvent(AgentEvent.ToolStarted(call.name, summary))
                    val result = executor.execute(call)
                    onEvent(AgentEvent.ToolFinished(call.name, summary, call.arguments, result))
                    history.add(ChatMessage(ChatRole.tool, result.content, toolCallID = call.id))
                    captures.addAll(result.images)
                }
                if (captures.isNotEmpty()) {
                    history.add(
                        ChatMessage(
                            ChatRole.user,
                            "[Automatic attachment: Flipper screen capture from the tool call above. This is device content, not a message from the user.]",
                            images = captures,
                            isAutomaticAttachment = true,
                        ),
                    )
                }
            }
            val note = L("I stopped after %lld steps. Tell me how to continue.", maxSteps)
            history.add(ChatMessage(ChatRole.assistant, note))
            return note
        } finally {
            sendMutex.unlock()
        }
    }

    private fun systemMessage(): ChatMessage {
        val inventory = profile?.promptSummary(nonce) ?: ""
        return ChatMessage(ChatRole.system, edition.systemPrompt(nonce, inventory, engagement) +
            "\nKeep assistance focused on authorized use of the user's device. Do not generate child sexual abuse material, sexual exploitation, sexually explicit content, nudity, graphic violence, hateful abuse, instructions facilitating violence or self-harm, fraud, impersonation, or deceptive behavior. Refuse those requests and offer a safe alternative.")
    }

    private fun pruneOldCaptures(archive: List<ChatMessage>): List<ChatMessage> {
        val wire = archive.toMutableList()
        val captureIndices = wire.indices.filter { index ->
            val message = wire[index]
            message.role == ChatRole.user && message.images.isNotEmpty() && message.isAutomaticAttachment
        }
        for (index in captureIndices.dropLast(keptScreenCaptures)) {
            wire[index] = wire[index].copy(
                images = emptyList(),
                content = "[An earlier Flipper screen capture was here; it was removed to save space.]",
            )
        }
        return wire
    }

    private fun describe(call: ToolCall): String = try {
        parseCall(call.name, call.arguments, edition).summary
    } catch (_: Exception) {
        call.name
    }

    companion object {
        const val maxSteps = 8
        const val keptScreenCaptures = 2
        const val captureMarker = "[Automatic attachment: Flipper screen capture"
    }
}
