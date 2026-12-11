package dev.musaed.app.data

import android.content.Context
import dev.musaed.app.data.extensions.ExtensionGateway
import dev.musaed.app.data.extensions.ExtensionSkills
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** What the chat screen shows above the composer. */
sealed interface ChatStatus {
    data object Idle : ChatStatus
    data class Thinking(val keyLabel: String) : ChatStatus
    data class Switching(val from: String, val to: String, val reason: String) : ChatStatus
    data class RunningTool(val name: String) : ChatStatus
    data class Failed(val message: String) : ChatStatus
    data object NoKeys : ChatStatus
}

/**
 * Owns conversations and the key failover loop.
 *
 * Failover rules:
 *  - The key picked in the composer is tried first, then the rest in the order set in Settings.
 *  - A key that fails before producing any text is skipped for the next one, and the switch is
 *    written into the transcript so it is visible.
 *  - If a key fails after partial text, the partial answer is kept and the error is shown.
 *  - Non-retryable failures (HTTP 400, bad request) stop the loop.
 */
class ChatRepository(
    context: Context,
    private val client: OpenAiClient,
    private val settings: SettingsStore,
    private val skills: SkillsRepository,
    private val addOns: AddOnStore,
    private val mcp: McpRuntime,
    private val projects: ProjectStore,
    private val audit: AuditStore,
    /** Installed components whose declared tools the model may call. Empty when none. */
    private val gateway: ExtensionGateway = ExtensionGateway(),
    /** Skills an imported Claude plugin brought; read from the installed copy on disk. */
    private val pluginSkills: ExtensionSkills = ExtensionSkills()
) {
    private val appContext = context.applicationContext
    private val storeFile = File(appContext.filesDir, "conversations.json")

    /** One writer thread for the transcript file, so writes land in the order they were taken. */
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "musaed-transcripts").apply { isDaemon = true }
    }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()

    private val _currentId = MutableStateFlow("")
    val currentId: StateFlow<String> = _currentId.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _status = MutableStateFlow<ChatStatus>(ChatStatus.Idle)
    val status: StateFlow<ChatStatus> = _status.asStateFlow()

    private val _approval = MutableStateFlow<ToolApproval?>(null)
    val approval: StateFlow<ToolApproval?> = _approval.asStateFlow()
    private var approvalGate: kotlinx.coroutines.CompletableDeferred<Boolean>? = null

    init {
        load()
    }

    // ---------------------------------------------------------------- conversations

    private fun load() {
        val saved = runCatching {
            val text = JsonFile.read(storeFile)
            if (text == null) emptyList() else
            json.decodeFromString(ListSerializer(Conversation.serializer()), text)
        }.getOrDefault(emptyList())

        if (saved.isEmpty()) {
            val fresh = Conversation()
            _conversations.value = listOf(fresh)
            _currentId.value = fresh.id
            _messages.value = emptyList()
        } else {
            _conversations.value = saved.sortedByDescending { it.updatedAt }
            val newest = saved.maxByOrNull { it.updatedAt } ?: saved.first()
            _currentId.value = newest.id
            _messages.value = newest.messages
        }
        persist()
    }

    fun newChat(projectId: String? = null) {
        stop()
        val current = _conversations.value.firstOrNull { it.id == _currentId.value }
        if (current != null && current.messages.isEmpty() && current.projectId == projectId) {
            _messages.value = emptyList()
            _status.value = ChatStatus.Idle
            return
        }
        val fresh = Conversation(projectId = projectId)
        _conversations.value = listOf(fresh) + _conversations.value
        _currentId.value = fresh.id
        _messages.value = emptyList()
        _status.value = ChatStatus.Idle
        persist()
    }

    fun openChat(id: String) {
        if (id == _currentId.value) return
        stop()
        val target = _conversations.value.firstOrNull { it.id == id } ?: return
        _currentId.value = target.id
        _messages.value = target.messages
        _status.value = ChatStatus.Idle
    }

    /** Moves the open conversation into a project, or out of one when [projectId] is null. */
    fun setProject(projectId: String?) {
        val id = _currentId.value
        _conversations.value = _conversations.value.map {
            if (it.id == id) it.copy(projectId = projectId) else it
        }
        persist()
    }

    fun deleteChat(id: String) {
        stop()
        val remaining = _conversations.value.filterNot { it.id == id }
        if (remaining.isEmpty()) {
            val fresh = Conversation()
            _conversations.value = listOf(fresh)
            _currentId.value = fresh.id
            _messages.value = emptyList()
        } else {
            _conversations.value = remaining
            if (_currentId.value == id) {
                val next = remaining.first()
                _currentId.value = next.id
                _messages.value = next.messages
            }
        }
        persist()
    }

    /**
     * Updates the visible transcript. [persist] is false while tokens stream in: writing the
     * whole conversation to disk on every delta would hammer storage, so the file is written
     * once when the answer settles.
     */
    private fun setMessages(messages: List<ChatMessage>, persist: Boolean = true) {
        _messages.value = messages
        val id = _currentId.value
        val updated = _conversations.value.map { conversation ->
            if (conversation.id != id) conversation
            else conversation.copy(
                messages = messages,
                title = titleFor(messages, conversation.title),
                updatedAt = System.currentTimeMillis()
            )
        }
        _conversations.value = if (persist) updated.sortedByDescending { it.updatedAt } else updated
        if (persist) persist()
    }

    private fun titleFor(messages: List<ChatMessage>, fallback: String): String {
        val first = messages.firstOrNull { it.role == ChatMessage.Role.USER }?.content?.trim()
        if (first.isNullOrBlank()) return fallback
        return first.replace("\n", " ").take(42)
    }

    // ---------------------------------------------------------------- chat

    fun stop() {
        approvalGate?.complete(false)
        approvalGate = null
        _approval.value = null
        client.cancelActive()
        setMessages(_messages.value.map { if (it.streaming) it.copy(streaming = false) else it })
        if (_status.value !is ChatStatus.Failed) _status.value = ChatStatus.Idle
    }

    suspend fun send(text: String, attachments: List<Attachment> = emptyList()) {
        val raw = text.trim()
        if (raw.isEmpty() && attachments.isEmpty()) return
        if (_status.value is ChatStatus.Thinking) return

        val (prompt, skillToken) = SkillMention.split(raw)
        if (prompt.isBlank() && skillToken != null) return
        if (prompt.isBlank() && attachments.isEmpty()) return

        val keys = orderedKeys()
        if (keys.isEmpty()) {
            _status.value = ChatStatus.NoKeys
            return
        }

        val userMessage = ChatMessage(
            role = ChatMessage.Role.USER,
            content = prompt.ifBlank { "شوف الملفات المرفقة." },
            attachments = attachments
        )
        val assistantId = java.util.UUID.randomUUID().toString()
        setMessages(
            _messages.value + userMessage + ChatMessage(
                id = assistantId,
                role = ChatMessage.Role.ASSISTANT,
                content = "",
                streaming = true
            )
        )

        val systemPrompt = buildSystemPrompt(userText = prompt, mentionedSkill = skillToken)
        val autoFailover = settings.settings.value.autoFailover
        // Never let a slow connector delay the first token: tools are looked up with a short cap.
        val tools = runCatching {
            kotlinx.coroutines.withTimeoutOrNull(8_000) { mcp.tools() } ?: emptyMap()
        }.getOrDefault(emptyMap()) + gateway.tools() + (SkillFiles.SERVER to listOf(SkillFiles.declaration))

        var lastError: String? = null
        // Every key that failed this turn, so the final line can say which were tried and why.
        val attempts = mutableListOf<Pair<String, String>>()

        val turnDeadline = System.currentTimeMillis() + TURN_BUDGET_MS

        try {
            for ((index, key) in keys.withIndex()) {
                val isLastKey = index == keys.lastIndex
                _status.value = ChatStatus.Thinking(key.label)
                var textFromThisKey = 0
                var assistantForRound = assistantId

                try {
                    var round = 0
                    while (true) {
                        if (System.currentTimeMillis() > turnDeadline) {
                            updateMessage(assistantForRound) {
                                it.copy(streaming = false, error = "الدور خد وقت أطول من المسموح (٥ دقايق).")
                            }
                            _status.value = ChatStatus.Failed("الدور خد وقت أطول من المسموح (٥ دقايق).")
                            return
                        }
                        val toolUses = mutableListOf<StreamEvent.ToolUse>()
                        val history = _messages.value.filter {
                            it.id != assistantForRound && it.role != ChatMessage.Role.SYSTEM
                        }

                        client.stream(key, systemPrompt, history, tools).collect { event ->
                            when (event) {
                                is StreamEvent.Delta -> {
                                    textFromThisKey += event.text.length
                                    updateMessage(assistantForRound) { current ->
                                        current.copy(content = current.content + event.text, servedBy = key.label)
                                    }
                                }

                                is StreamEvent.ToolUse -> toolUses += event
                                else -> Unit
                            }
                        }

                        if (toolUses.isEmpty()) {
                            val answer = _messages.value.firstOrNull { it.id == assistantForRound }?.content.orEmpty()
                            val promptChars = history.sumOf { it.content.length + it.toolCalls.sumOf { call -> call.argumentsJson.length } }
                            val inTokens = (promptChars / 4.0).toInt()
                            val outTokens = (answer.length / 4.0).toInt()
                            val cost = key.estimateCost(inTokens, outTokens)
                            updateMessage(assistantForRound) {
                                it.copy(
                                    streaming = false,
                                    servedBy = key.label,
                                    inputTokens = inTokens,
                                    outputTokens = outTokens,
                                    costUsd = cost
                                )
                            }
                            settings.recordSpend(cost)
                            settings.markKeyHealth(key.id, "ok")
                            _status.value = ChatStatus.Idle
                            return
                        }

                        // Keep the request in the transcript so the next turn can replay it,
                        // then run each call and append its result as a tool turn.
                        val records = toolUses.map {
                            ToolCallRecord(id = it.callId, name = it.name, argumentsJson = it.argumentsJson)
                        }
                        updateMessage(assistantForRound) {
                            it.copy(toolCalls = it.toolCalls + records, streaming = false, servedBy = key.label)
                        }

                        toolUses.forEach { use ->
                            _status.value = ChatStatus.RunningTool(use.name)
                            val startedAt = System.currentTimeMillis()
                            val result = runTool(use, tools)
                            val parsed = ToolBridge.parseCall(use.name, use.argumentsJson)
                            audit.record(
                                ToolCallEntry(
                                    connector = parsed?.server ?: use.name.substringBefore("__"),
                                    tool = parsed?.tool ?: use.name,
                                    argumentsJson = use.argumentsJson.take(4000),
                                    result = result.text.take(2000),
                                    isError = result.isError,
                                    decision = if (result.text.contains("declined")) "deny" else "allow",
                                    durationMs = System.currentTimeMillis() - startedAt
                                )
                            )
                            setMessages(
                                _messages.value + ChatMessage(
                                    role = ChatMessage.Role.TOOL,
                                    content = result.text,
                                    toolCallId = use.callId
                                )
                            )
                        }

                        round += 1
                        if (round >= MAX_TOOL_ROUNDS) {
                            setMessages(
                                _messages.value + ChatMessage(
                                    role = ChatMessage.Role.SYSTEM,
                                    content = "وقفت بعد $MAX_TOOL_ROUNDS جولة أدوات عشان ميفضلش يلف. ابعت تاني لو محتاج تكمل."
                                )
                            )
                            _status.value = ChatStatus.Idle
                            return
                        }

                        assistantForRound = java.util.UUID.randomUUID().toString()
                        setMessages(
                            _messages.value + ChatMessage(
                                id = assistantForRound,
                                role = ChatMessage.Role.ASSISTANT,
                                content = "",
                                streaming = true
                            )
                        )
                        _status.value = ChatStatus.Thinking(key.label)
                    }
                } catch (failure: KeyFailureException) {
                    val reason = failure.message ?: "Key failed"
                    lastError = reason
                    attempts += key.label to reason
                    // 401/403 mean the key itself is bad, so it is switched off until it is edited.
                    // 402 is an empty balance, which resets on its own: the key stays on.
                    val rejected = reason.contains("401") || reason.contains("403")
                    // A rate limit clears on its own, so the key sits out a short cooldown
                    // instead of being tried first and failing again on the next turn.
                    val rateLimited = reason.contains("429") || reason.contains("Rate limited")
                    val cooldown = if (rateLimited) System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS else 0L
                    settings.markKeyHealth(
                        key.id,
                        if (rejected) "rejected" else "limited",
                        reason,
                        cooldown
                    )
                    if (rejected) settings.upsertKey(key.copy(enabled = false))
                    val canFailOver = autoFailover &&
                        failure.retryableOnAnotherKey &&
                        !isLastKey &&
                        textFromThisKey == 0

                    if (canFailOver) {
                        val nextKey = keys[index + 1]
                        _status.value = ChatStatus.Switching(key.label, nextKey.label, reason)
                        setMessages(
                            _messages.value + ChatMessage(
                                role = ChatMessage.Role.SYSTEM,
                                content = "المفتاح «${key.label}» واقع، فمساعد كمّل بـ «${nextKey.label}» · " +
                                        ErrorText.arabic(reason)
                            )
                        )
                        continue
                    }

                    updateMessage(assistantForRound) { it.copy(streaming = false, error = reason) }
                    _status.value = ChatStatus.Failed(reason)
                    return
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) {
                        updateMessage(assistantForRound) { it.copy(streaming = false) }
                        _status.value = ChatStatus.Idle
                        return
                    }
                    val message = t.message ?: t.javaClass.simpleName
                    lastError = message
                    updateMessage(assistantForRound) { it.copy(streaming = false, error = message) }
                    _status.value = ChatStatus.Failed(message)
                    return
                }
            }

            val summary = FailoverText.summary(attempts, lastError)
            updateMessage(assistantId) {
                it.copy(streaming = false, error = summary, servedBy = null)
            }
            _status.value = ChatStatus.Failed(summary)
        } finally {
            persist()
        }
    }

    /**
     * Runs one tool call. When the user asked to be asked, the coroutine parks on a gate until
     * they answer in the sheet; a decline is returned to the model as a tool error so it can
     * explain instead of silently pretending the tool worked.
     */
    private suspend fun runTool(
        use: StreamEvent.ToolUse,
        tools: Map<String, List<McpTool>>
    ): McpToolResult {
        val call = ToolBridge.parseCall(use.name, use.argumentsJson)
            ?: return McpToolResult("Unknown tool ${use.name}.", true)

        val key = ToolBridge.qualified(call.server, call.tool)
        val policy = settings.settings.value.toolPolicies[key]
        if (policy == "block") {
            return McpToolResult("The user blocked ${call.tool}.", true)
        }
        val tool = tools.entries
            .firstOrNull { ToolBridge.normalize(it.key) == call.server }
            ?.value?.firstOrNull { it.name == call.tool }
        val mustAsk = settings.settings.value.confirmToolCalls &&
            (tool == null || ToolBridge.needsApproval(tool, policy))

        if (mustAsk) {
            val gate = kotlinx.coroutines.CompletableDeferred<Boolean>()
            approvalGate = gate
            _approval.value = ToolApproval(
                id = use.callId,
                server = call.server,
                tool = call.tool,
                argumentsJson = use.argumentsJson,
                policyKey = key
            )
            val allowed = try {
                kotlinx.coroutines.withTimeoutOrNull(APPROVAL_TIMEOUT_MS) { gate.await() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } finally {
                approvalGate = null
                _approval.value = null
            }
            if (allowed != true) {
                return McpToolResult(
                    if (allowed == null) "No answer in time, so ${call.tool} was not run."
                    else "The user declined to run ${call.tool}.",
                    true
                )
            }
        }

        // A skill's own reference file is local data, so it is read here instead of over MCP.
        if (call.server == SkillFiles.SERVER) {
            return skills.readSkillFileTool(call.tool, call.arguments.toString())
        }

        return try {
            // One dispatch point, after the approval gate: a component's tool is not a second
            // way in, it is the same way in with a different runner behind it.
            if (gateway.canRun(call.server)) gateway.execute(call) else mcp.execute(call)
        } catch (e: McpException) {
            McpToolResult(e.message ?: "Connector failed", true)
        }
    }

    /**
     * Sends the same question to a different enabled key and stores its answer next to the
     * original, with a plain note about any numbers the two disagree on.
     */
    suspend fun verifyWithAnotherKey(originalId: String) {
        val original = _messages.value.firstOrNull { it.id == originalId } ?: return
        val index = _messages.value.indexOfFirst { it.id == originalId }
        if (index <= 0) return
        val question = _messages.value.take(index).lastOrNull { it.role == ChatMessage.Role.USER } ?: return

        val used = original.servedBy
        val candidates = settings.settings.value.enabledKeys.filter { it.label != used }
        val key = candidates.firstOrNull() ?: run {
            _status.value = ChatStatus.Failed("محتاج مفتاح تاني من مزوّد مختلف عشان تقدر تقارن.")
            return
        }

        val id = java.util.UUID.randomUUID().toString()
        setMessages(
            _messages.value + ChatMessage(
                id = id,
                role = ChatMessage.Role.ASSISTANT,
                content = "",
                streaming = true,
                verificationOf = originalId
            )
        )
        _status.value = ChatStatus.Thinking(key.label)
        try {
            val history = listOf(question)
            client.stream(key, buildSystemPrompt(userText = question.content), history, emptyMap())
                .collect { event ->
                    if (event is StreamEvent.Delta) {
                        updateMessage(id) { it.copy(content = it.content + event.text, servedBy = key.label) }
                    }
                }
            val answer = _messages.value.firstOrNull { it.id == id }?.content.orEmpty()
            updateMessage(id) {
                it.copy(
                    streaming = false,
                    servedBy = key.label,
                    crossCheckNote = CrossCheck.summary(original.content, answer)
                )
            }
            settings.markKeyHealth(key.id, "ok")
            _status.value = ChatStatus.Idle
        } catch (e: KeyFailureException) {
            settings.markKeyHealth(key.id, "limited", e.message.orEmpty())
            updateMessage(id) { it.copy(streaming = false, error = e.message) }
            _status.value = ChatStatus.Failed(e.message ?: "المفتاح التاني فشل")
        } catch (t: Throwable) {
            updateMessage(id) { it.copy(streaming = false, error = t.message) }
            _status.value = ChatStatus.Failed(t.message ?: "فشل التحقق")
        } finally {
            persist()
        }
    }

    /** The card's answer. "Always allow" records a policy for this connector tool only. */
    fun resolveApproval(allow: Boolean, always: Boolean = false) {
        if (allow && always) {
            _approval.value?.policyKey?.let { settings.setToolPolicy(it, "allow") }
        }
        approvalGate?.complete(allow)
    }

    /**
     * Builds the system prompt in two layers, the way skill systems are meant to work:
     *  - a catalogue of every enabled skill (name + one line), always included
     *  - full SKILL.md bodies only for the skill the user invoked with "/" and for skills
     *    whose name appears in the message
     * That keeps a chat with twenty installed skills from paying for twenty documents.
     */
    fun buildSystemPrompt(userText: String = "", mentionedSkill: String? = null): String {
        val base = settings.settings.value.systemPrompt.ifBlank { DEFAULT_SYSTEM_PROMPT }
        // The rule is added after the base prompt and cannot be edited away from the UI.
        val parts = mutableListOf(base, UNTRUSTED_CONTENT_RULE)

        val projectId = _conversations.value.firstOrNull { it.id == _currentId.value }?.projectId
        projects.find(projectId)?.let { project ->
            if (project.instructions.isNotBlank()) {
                parts += "## Project: ${project.name}\n${project.instructions}"
            }
        }

        val catalog = buildList {
            skills.catalog().takeIf { it.isNotBlank() }?.let { add(it) }
            addOns.catalog().takeIf { it.isNotBlank() }?.let { add(it) }
            pluginSkills.catalog().takeIf { it.isNotBlank() }?.let { add(it) }
        }.joinToString("\n")
        if (catalog.isNotBlank()) {
            parts += "## Available skills\n$catalog\n\nInvoke one by starting your message with " +
                "/skill-name. If a skill points at a reference file, read that one file with " +
                "${SkillFiles.qualifiedName()}."
        }

        val lower = userText.lowercase()
        val mentioned = mentionedSkill?.lowercase()
        val loaded = mutableListOf<String>()

        skills.enabledSkills().forEach { skill ->
            val name = skill.name.lowercase()
            val hit = name == mentioned || (lower.isNotBlank() && lower.contains(name))
            if (hit) loaded += skill.promptBlock()
        }
        addOns.enabledSkillBodies().forEach { skill ->
            val name = skill.name.lowercase()
            val hit = name == mentioned || (lower.isNotBlank() && lower.contains(name))
            if (hit) loaded += "## Skill: ${skill.name}\n${skill.body}"
        }
        pluginSkills.bodies(lower, mentioned).forEach { loaded += it }
        mentioned?.let { token ->
            if (loaded.isEmpty()) resolveSkillBlock(token)?.let { loaded += it }
        }
        if (loaded.isNotEmpty()) {
            parts += "## Loaded skills\n" + loaded.joinToString("\n\n")
        }
        return parts.joinToString("\n\n")
    }

    private fun resolveSkillBlock(token: String?): String? {
        if (token == null) return null
        val needle = token.lowercase()
        skills.all().firstOrNull {
            it.name.lowercase() == needle || it.id.substringAfterLast(':').lowercase() == needle
        }?.let { return it.promptBlock() }
        addOns.addOns.value.asSequence()
            .filter { it.kind == AddOnKind.SKILL && it.enabled }
            .flatMap { it.skills.asSequence() }
            .firstOrNull { it.name.lowercase() == needle }
            ?.let { return "## Skill: ${it.name}\n${it.body}" }
        pluginSkills.resolve(token)?.let { return it }
        return null
    }

    private fun orderedKeys(): List<ApiKey> {
        val current = settings.settings.value
        return KeyOrder.ordered(
            keys = current.enabledKeys,
            health = current.keyHealth,
            activeId = current.activeKeyId,
            now = System.currentTimeMillis()
        )
    }

    private fun updateMessage(id: String, transform: (ChatMessage) -> ChatMessage) {
        setMessages(_messages.value.map { if (it.id == id) transform(it) else it }, persist = false)
    }

    /**
     * Encoding is cheap and stays on the caller's thread so the snapshot is taken now; the write
     * itself goes to one background thread. A whole transcript is too much to touch on the main
     * thread every time a message lands, and a single writer keeps the snapshots in order.
     */
    private fun persist() {
        val text = runCatching {
            json.encodeToString(ListSerializer(Conversation.serializer()), forDisk(_conversations.value))
        }.getOrNull() ?: return
        runCatching { writer.execute { JsonFile.writeAtomic(storeFile, text) } }
    }

    private companion object {
        /** Guard against a model that keeps calling tools forever. */
        const val MAX_TOOL_ROUNDS = 6

        /** One turn, including every tool round, gets five minutes and then stops with a reason. */
        const val TURN_BUDGET_MS = 5 * 60 * 1000L

        /** How long a 429 keeps a key out of the front of the queue. */
        const val RATE_LIMIT_COOLDOWN_MS = 60 * 1000L

        /** An unanswered approval card expires rather than holding the turn open all night. */
        const val APPROVAL_TIMEOUT_MS = 10 * 60 * 1000L
    }
}

/**
 * The transcript as it is written to disk: the same conversations with the image bytes dropped.
 *
 * A phone photo becomes megabytes of base64, and it stayed in the history forever, so a chat with
 * a few pictures turned into a huge file that was re-encoded on every message and parsed on every
 * launch. The name, size and note stay, so the transcript still shows what was attached; only the
 * bytes go. The cost of that trade is that a picture from an earlier session cannot be re-sent or
 * saved again, which is why the chip stops offering it.
 */
internal fun forDisk(conversations: List<Conversation>): List<Conversation> =
    conversations.map { conversation ->
        conversation.copy(
            messages = conversation.messages.map { message ->
                if (message.attachments.none { it.imageBase64.isNotEmpty() }) message
                else message.copy(
                    attachments = message.attachments.map { attachment ->
                        if (attachment.imageBase64.isEmpty()) attachment
                        else attachment.copy(imageBase64 = "")
                    }
                )
            }
        )
    }

/** A tool call waiting for the user's yes/no. */
data class ToolApproval(
    val id: String,
    val server: String,
    val tool: String,
    val argumentsJson: String,
    val policyKey: String = ""
)
