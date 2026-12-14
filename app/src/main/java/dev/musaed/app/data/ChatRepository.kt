package dev.musaed.app.data

import android.content.Context
import dev.musaed.app.data.composer.ConversationSkill
import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.data.composer.SkillInPlay
import dev.musaed.app.data.composer.SkillArguments
import dev.musaed.app.data.composer.SkillResolution
import dev.musaed.app.data.composer.SkillSelection
import dev.musaed.app.data.extensions.ExtensionGateway
import dev.musaed.app.data.extensions.ForkedSkill
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.SkillPolicy
import dev.musaed.app.data.python.CodeRunner
import dev.musaed.app.data.python.PythonRuntime
import dev.musaed.app.data.python.PythonTool
import dev.musaed.app.data.reconcile.ReconcileTool
import dev.musaed.app.data.scale.ScaleTools
import dev.musaed.app.data.scale.SourceFile
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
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
    private val pluginSkills: ExtensionSkills = ExtensionSkills(),
    /** Where a file the model writes lands, so it shows up in the Files screen. */
    private val artifacts: ArtifactStore = ArtifactStore(context),
    /** The files the user brought in, which is where reconcile_files reads its two sides from. */
    private val fileRecords: FileRecordStore = FileRecordStore(context),
    /** How many times the model may be asked in one turn before it is asked to wrap up. */
    private val maxToolRounds: Int = MAX_TOOL_ROUNDS,
    /** How long a turn may run before it is asked to wrap up. Not a kill switch: see [send]. */
    private val turnBudgetMs: Long = TURN_BUDGET_MS,
    /** The clock the budget is measured on, so a test can compress three minutes into a millisecond. */
    private val clock: () -> Long = System::currentTimeMillis,
    /** The Python behind run_python. A test passes a fake so no interpreter is needed. */
    private val codeRunner: CodeRunner = PythonRuntime(context),
    /** How long a connector gets to list its tools before the turn goes on without them. */
    private val toolLookupTimeoutMs: Long = TOOL_LOOKUP_TIMEOUT_MS,
    /** How long an approval card waits for an answer. A test passes a short one. */
    private val approvalTimeoutMs: Long = APPROVAL_TIMEOUT_MS
) {
    private val appContext = context.applicationContext
    private val storeFile = File(appContext.filesDir, "conversations.json")

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * The transcript file's writer: the encode and the write happen on its thread, in the order the
     * changes were made. The caller only takes the snapshot.
     */
    private val writer = TranscriptWriter(
        storeFile = storeFile,
        json = json,
        onFailure = { message -> noteSaveFailure(message) }
    )

    /** True once the transcript's failure has been said, so a full disk does not repeat itself. */
    private var saveFailureNoted = false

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

    /**
     * The steps of the turn in flight, or the settled list of the last one.
     *
     * The chat draws this as the progress panel: what the model said it was going to do, then one
     * row per tool the turn actually ran, with the first line of what each one answered. It is state
     * rather than a transcript entry because it is replaced as the turn moves, not appended to.
     */
    private val _progress = MutableStateFlow(TurnProgress())
    val progress: StateFlow<TurnProgress> = _progress.asStateFlow()

    /** The skill in play for the open conversation, mirrored from the conversation it is stored on. */
    private val _selected = MutableStateFlow<SelectedSkill?>(null)
    val selectedSkill: StateFlow<SelectedSkill?> = _selected.asStateFlow()

    /**
     * Text the composer should put at the cursor, as a one-shot request.
     *
     * Picking a skill happens on another screen, so the request has to outlive the chat screen
     * being off the back stack: it is state, and the composer clears it once it has been inserted.
     */
    private val _composerInsertion = MutableStateFlow<String?>(null)
    val composerInsertion: StateFlow<String?> = _composerInsertion.asStateFlow()

    private val _damaged = MutableStateFlow<DamageReport?>(null)

    /**
     * Set when conversations.json could not be read. The chat screen says so rather than opening on
     * an empty transcript that reads as "all your chats are gone".
     */
    val damaged: StateFlow<DamageReport?> = _damaged.asStateFlow()

    fun dismissDamage() {
        _damaged.value = null
    }

    init {
        load()
    }

    // ---------------------------------------------------------------- conversations

    private fun load() {
        val saved = when (val stored = JsonFile.load(storeFile)) {
            is StoredText.Ok -> runCatching {
                json.decodeFromString(ListSerializer(Conversation.serializer()), stored.text)
            }.getOrElse {
                _damaged.value = DamagedData.report("المحادثات", storeFile)
                emptyList()
            }
            is StoredText.Damaged -> {
                _damaged.value = DamagedData.report("المحادثات", storeFile)
                emptyList()
            }
            StoredText.Missing -> emptyList()
        }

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
        _selected.value = ConversationSkill.of(_conversations.value, _currentId.value)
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
        _selected.value = null
        _status.value = ChatStatus.Idle
        persist()
    }

    fun openChat(id: String) {
        if (id == _currentId.value) return
        stop()
        val target = _conversations.value.firstOrNull { it.id == id } ?: return
        _currentId.value = target.id
        _messages.value = target.messages
        _selected.value = target.skill
        _status.value = ChatStatus.Idle
    }

    // ---------------------------------------------------------------- the skill in play

    /**
     * Puts a skill in play for the open conversation, or clears it with null.
     *
     * It is stored on the conversation, so switching chats switches skills with it, and it
     * survives a restart. The composer shows it and can clear it; nothing else may change it.
     */
    fun selectSkill(skill: SelectedSkill?) {
        val id = _currentId.value
        _conversations.value = ConversationSkill.with(_conversations.value, id, skill)
        _selected.value = skill
        persist()
    }

    /** Asks the composer to insert this text at the cursor. Cleared once it has been inserted. */
    fun insertIntoComposer(text: String) {
        _composerInsertion.value = text
    }

    fun composerInsertionConsumed() {
        _composerInsertion.value = null
    }

    /** The body of a chosen skill, or null when the files behind it are not on the device. */
    fun skillBody(skill: SelectedSkill): String? {
        if (skill.id.startsWith(SkillSelection.LOCAL + ":")) {
            val id = skill.id.removePrefix(SkillSelection.LOCAL + ":")
            val local = skills.all().firstOrNull { it.id == id } ?: return null
            return if (skills.isEnabled(local)) local.body else null
        }
        return SkillResolution.body(skill, addOns.addOns.value) { recordId, entryPath ->
            pluginSkills.body(recordId, entryPath)
        }
    }

    /** Every `/token` that names something installed, so a token in the text can be recognised. */
    fun skillTokens(): Set<String> = buildSet {
        for (skill in skills.all()) {
            add(SkillSelection.token(skill.name))
            add(skill.name.trim().lowercase())
        }
        for (addOn in addOns.addOns.value.filter { it.kind == AddOnKind.SKILL }) {
            for (skill in addOn.skills) {
                add(SkillSelection.token(skill.name))
                add(skill.name.trim().lowercase())
            }
        }
        for (skill in pluginSkills.names()) {
            add(SkillSelection.token(skill.first))
            add(skill.first.trim().lowercase())
            // The component-qualified form, so a name two plugins share is still reachable.
            add(SkillSelection.qualified(skill.second, skill.first))
        }
    }

    /**
     * Every installed skill a `/token` names, as identities: the component it belongs to and the
     * skill inside it. More than one is a real answer when two components declare the same name,
     * and the caller has to ask rather than take the first.
     */
    fun candidatesForToken(token: String): List<SelectedSkill> {
        val found = mutableListOf<SelectedSkill>()
        // A switched-off skill is not resolvable: `/name` on it says it is off, not that it is gone.
        skills.all().filter { skills.isEnabled(it) }
            .filter { SkillSelection.matches(it.name, token) }
            .forEach { found += SelectedSkill(SkillSelection.LOCAL + ":" + it.id, it.name) }
        addOns.addOns.value.filter { it.kind == AddOnKind.SKILL && it.enabled }.forEach { addOn ->
            addOn.skills.filter { SkillSelection.matches(it.name, token) }.forEach { skill ->
                found += SelectedSkill(
                    SkillSelection.addOnSkillId(addOn.id, skill.name), skill.name, addOn.name
                )
            }
        }
        pluginSkills.enabled().forEach { record ->
            record.skills.filter { it.userInvocable }.filter {
                SkillSelection.matches(it.name, token) ||
                    SkillSelection.matches(it.folder.substringAfterLast('/'), token) ||
                    SkillSelection.matchesQualified(record.name, it.name, token)
            }.forEach { skill ->
                found += SelectedSkill(
                    SkillSelection.pluginSkillId(record.id, skill.entryPath), skill.name, record.name
                )
            }
        }
        return found.distinctBy { it.id }
    }

    /** The single skill a `/token` names, or null when it names none or more than one. */
    fun resolveSkillByToken(token: String): SelectedSkill? = candidatesForToken(token).singleOrNull()

    private fun isKnownToken(token: String): Boolean {
        val needle = token.trim().removePrefix("/").lowercase()
        return needle in skillTokens()
    }

    /**
     * Why a message cannot go out because of its skill token, or null when it can.
     *
     * A `/name` that matches nothing is said plainly and the message is not sent, rather than
     * being quietly sent as if the slash were ordinary text.
     */
    fun skillTokenProblem(text: String): String? {
        val token = SkillMention.find(text, skillTokens()).second ?: return null
        // The token that names the skill he picked keeps that exact identity: a same-named skill
        // in another add-on never quietly takes its place.
        val picked = _selected.value
        if (picked != null && SkillSelection.matches(picked.name, token)) return null
        val candidates = candidatesForToken(token)
        return when {
            candidates.size == 1 -> null
            // A skill the plugin hid from `/` is not a typo and not switched off: it is the
            // model's, and the user is told which of the three it is.
            token.trim().removePrefix("/").lowercase() in pluginSkills.hiddenNames() ->
                "المهارة «/$token» مش للاستخدام المباشر: صاحب الإضافة خبّاها، والموديل بيستخدمها " +
                    "لوحده لما الطلب يطابق اللي بتعمله."
            candidates.isEmpty() -> if (isKnownToken(token)) {
                "المهارة «/$token» مقفولة. فعّلها الأول من شاشة المهارات أو الإضافات."
            } else {
                "مفيش مهارة اسمها «/$token». اكتب / تشوف المهارات المتاحة."
            }
            else -> "فيه أكتر من مهارة اسمها «/$token»: " +
                candidates.joinToString("، ") { it.componentName.ifBlank { it.name } } +
                ". افتح الإضافات واختار المهارة اللي انت عايزها."
        }
    }

    /** Puts a message on the status line without sending anything. */
    fun reportStatus(message: String) {
        _status.value = ChatStatus.Failed(message)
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
        _selected.value = ConversationSkill.of(_conversations.value, _currentId.value)
        persist()
    }

    /**
     * Updates the visible transcript. [persist] is false while tokens stream in: writing the
     * whole conversation to disk on every delta would hammer storage, so the file is written
     * once when the answer settles.
     */
    private fun setMessages(messages: List<ChatMessage>, persist: Boolean = true) {
        // Every message gets the moment it was written, here and not at each call site: there are
        // a dozen places that append a message, and one of them forgetting would be a row with no
        // time on it. A message that already has one keeps it.
        val now = System.currentTimeMillis()
        val stamped = messages.map { if (it.createdAt == 0L) it.copy(createdAt = now) else it }
        _messages.value = stamped
        val id = _currentId.value
        val updated = _conversations.value.map { conversation ->
            if (conversation.id != id) conversation
            else conversation.copy(
                messages = stamped,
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

    private var localWorkbookCall: Deferred<McpToolResult>? = null
    private var stopGeneration = 0L

    fun stop() {
        stopGeneration++
        localWorkbookCall?.cancel()
        approvalGate?.complete(false)
        approvalGate = null
        _approval.value = null
        client.cancelActive()
        setMessages(_messages.value.map { if (it.streaming) it.copy(streaming = false) else it })
        if (_status.value !is ChatStatus.Failed) _status.value = ChatStatus.Idle
        settle("وقفت الدور")
    }

    /**
     * Runs the last turn again: the same prompt and the same files, with everything that turn
     * produced dropped first. Refused while a turn is running, and when there is no prompt.
     *
     * The transcript is written whole on every change, so dropping the tail and sending again is
     * the same thing to the writer as any other edit.
     */
    suspend fun regenerate() {
        if (_status.value is ChatStatus.Thinking || _status.value is ChatStatus.RunningTool) return
        val messages = _messages.value
        val lastUser = messages.indexOfLast { it.role == ChatMessage.Role.USER }
        if (lastUser < 0) return
        val prompt = messages[lastUser]
        if (prompt.content.isBlank() && prompt.attachments.isEmpty()) return
        setMessages(messages.take(lastUser))
        send(prompt.content, prompt.attachments)
    }

    suspend fun send(text: String, attachments: List<Attachment> = emptyList()) {
        val raw = text.trim()
        if (raw.isEmpty() && attachments.isEmpty()) return
        if (_status.value is ChatStatus.Thinking || _status.value is ChatStatus.RunningTool) return
        val generation = stopGeneration

        // A token that names a skill becomes the skill in play for this conversation; the token
        // itself never reaches the model as text.
        val (prompt, skillToken) = SkillMention.find(raw, skillTokens())
        skillToken?.let { token ->
            val picked = _selected.value
            // A token that names the skill already in play leaves it exactly as picked.
            if (picked == null || !SkillSelection.matches(picked.name, token)) {
                resolveSkillByToken(token)?.let { selectSkill(it) }
            }
        }
        // A skill and its files are the whole instruction: the body says what to do with them, so
        // a turn with no typed words still goes out. Only a bare token with nothing attached, and
        // a message with nothing in it at all, are refused.
        if (prompt.isBlank() && skillToken != null && attachments.isEmpty()) return
        if (prompt.isBlank() && attachments.isEmpty()) return

        val keys = orderedKeys()
        if (keys.isEmpty()) {
            _status.value = ChatStatus.NoKeys
            return
        }

        val userMessage = ChatMessage(
            role = ChatMessage.Role.USER,
            content = prompt.ifBlank { attachedOnlyMessage(_selected.value, attachments) },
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

        var systemPrompt = buildSystemPrompt(
            userText = prompt,
            mentionedSkill = skillToken,
            selectedSkill = _selected.value
        )
        val autoFailover = settings.settings.value.autoFailover
        // Never let a slow connector delay the first token: tools are looked up with a short cap.
        // When the cap is hit with connectors configured, that is a fact about this turn, not an
        // empty list: the model is told, and so is the user, instead of the turn answering as if
        // it had looked and found nothing.
        val lookup = runCatching {
            kotlinx.coroutines.withTimeoutOrNull(toolLookupTimeoutMs) { mcp.tools() }
        }.getOrNull()
        // A lookup that comes back with nothing while connectors are configured is the same fact
        // as a timeout: every one of them refused or failed. The reason is in the runtime, and the
        // turn says it instead of answering as if the user had no connectors at all.
        val failedToAnswer = lookup != null && lookup.isEmpty() &&
            mcp.hasServers() && !mcp.lastError.isNullOrBlank()
        val connectorsUnavailable = (lookup == null || failedToAnswer) && mcp.hasServers()
        val connectorTools = lookup.orEmpty().let { found ->
            // A tool the user blocked is not offered to the model at all: it is dropped here,
            // where the list is built, not only where the call is made.
            ToolBridge.offered(found, settings.settings.value.toolPolicies)
        }
        if (connectorsUnavailable) {
            systemPrompt += "\n\n" + TOOLS_UNAVAILABLE_RULE
            // Which ones did not answer is knowable: the configured connectors that are not in the
            // answer. A user told only that "a connector refused" has nothing to go and fix, so the
            // line names them.
            val answered = lookup.orEmpty().keys.map { ToolBridge.normalize(it) }.toSet()
            val silent = mcp.servers().map { it.name }.filter { ToolBridge.normalize(it) !in answered }
            val who = when {
                silent.isEmpty() -> "الكونكتورز المفعّلة"
                silent.size == 1 -> "الكونكتور ${silent.first()}"
                else -> "الكونكتورز ${silent.joinToString("، ")}"
            }
            val why = if (failedToAnswer) {
                "$who مش ردّت: ${mcp.lastError}."
            } else {
                "$who مش ردّت في ${toolLookupTimeoutMs / 1000} ثانية."
            }
            setMessages(
                _messages.value + ChatMessage(
                    role = ChatMessage.Role.SYSTEM,
                    content = "$why فأدواتها مش متاحة في الدور ده."
                )
            )
        }
        val tools = connectorTools +
            ToolBridge.offered(gateway.tools(), settings.settings.value.toolPolicies) +
            // The app's own tools are offered through the same block list as a connector's: a tool
            // the user blocked is not offered at all, whichever side it comes from.
            ToolBridge.offered(
                mapOf(
                    SkillFiles.SERVER to buildList {
                        add(SkillFiles.declaration)
                        add(ArtifactWriter.declaration)
                        add(ReconcileTool.declaration)
                        add(PlanSteps.declaration)
                        add(PythonTool.declaration)
                        // Offered only when a skill actually asked to run in its own context, so a
                        // tool the app cannot serve is never dangled in front of the model.
                        if (pluginSkills.forked().isNotEmpty()) add(ForkedSkill.declaration)
                        // The tools that work on a file without carrying it: a profile, a page of
                        // rows, a count, a grouping, a join, a write. The model is told what is in
                        // the file, never handed the file.
                        ScaleTools.declarations.forEach {
                            add(McpTool(it.name, it.description, it.inputSchema, it.readOnly))
                        }
                    }
                ),
                settings.settings.value.toolPolicies
            )

        // A skill can name its own model and the tools it is allowed to use. Its word is the
        // narrowest one that applies to this turn, and an empty list means "no restriction", which
        // is Claude's default - not "no tools at all".
        val policy = skillPolicy(_selected.value)
        val offeredTools = policy?.allowedTools?.takeIf { it.isNotEmpty() }?.let { allowed ->
            val wanted = allowed.map { it.trim().lowercase() }.toSet()
            tools.mapValues { (server, list) ->
                list.filter { tool ->
                    tool.name.lowercase() in wanted ||
                        ToolBridge.qualified(server, tool.name).lowercase() in wanted
                }
            }.filterValues { it.isNotEmpty() }
        } ?: tools
        val modelOverride = policy?.model?.takeIf { it.isNotBlank() }

        var lastError: String? = null
        // Every key that failed this turn, so the final line can say which were tried and why.
        val attempts = mutableListOf<Pair<String, String>>()

        // How many times this turn has asked a cut reply to carry on, and whether the round about
        // to run is one of them. Both belong to the turn and not to the key: a failover must not
        // hand the model a fresh pair, or the cap that bounds what a talking model costs the
        // owner is multiplied by the number of keys the owner has.
        var continuations = 0
        var continueNext = false

        val turnStarted = clock()
        val turnDeadline = turnStarted + turnBudgetMs
        _progress.value = TurnProgress(running = true, startedAt = turnStarted)

        try {
            for ((index, key) in keys.withIndex()) {
                val isLastKey = index == keys.lastIndex
                _status.value = ChatStatus.Thinking(key.label)
                var textFromThisKey = 0
                var assistantForRound = assistantId

                try {
                    var round = 0
                    // The ceiling and the budget end the tool work, not the turn. When either is
                    // reached the model is asked once more with no tools offered, so it answers
                    // with what it has and the run ends with a result instead of dying mid-step.
                    var closing = false
                    while (true) {
                        if (!closing) {
                            val overBudget = clock() > turnDeadline
                            if (round >= maxToolRounds || overBudget) {
                                closing = true
                                noteStop(
                                    if (overBudget) "وقفت عند وقت الدور (${turnBudgetMs / 60_000} دقيقة)"
                                    else "وقفت عند حد $maxToolRounds جولة أدوات"
                                )
                            }
                        }
                        val toolUses = mutableListOf<StreamEvent.ToolUse>()
                        var truncated: StreamEvent.Truncated? = null
                        // Whether this round is a continuation, which is a fact about this round
                        // and not about the turn: the flag is set where a cut is answered and
                        // spent here, so a round that follows a tool call is never one. It was not
                        // cut, and the assistant message it would put back on the wire is the new
                        // empty one made after the tools ran, which Anthropic rejects outright.
                        // A continuation has to see the half-finished answer, or it cannot carry
                        // on from it: the round in progress is left out of the history on purpose,
                        // so it is put back only for these rounds.
                        val continuing = continueNext && !closing
                        continueNext = false
                        val history = forWire(
                            _messages.value.filter {
                                it.id != assistantForRound && it.role != ChatMessage.Role.SYSTEM
                            } + if (continuing) {
                                listOfNotNull(
                                    _messages.value.firstOrNull { it.id == assistantForRound }
                                        ?.copy(streaming = false)
                                )
                            } else {
                                emptyList<ChatMessage>()
                            }
                        )

                        // Fragments arrive per token; the list is rebuilt per flush, not per token.
                        val streamed = StreamBuffer()
                        fun appendToAnswer(text: String) {
                            if (text.isEmpty()) return
                            updateMessage(assistantForRound) { current ->
                                current.copy(content = current.content + text, servedBy = key.label)
                            }
                        }
                        // A run the app stopped is told to say so, in the one round that has no
                        // tools left to offer.
                        val roundPrompt = when {
                            closing -> systemPrompt + "\n\n" + STOPPED_SENTENCE
                            continuing -> systemPrompt + "\n\n" + CONTINUE_SENTENCE
                            else -> systemPrompt
                        }
                        client.stream(
                            key,
                            roundPrompt,
                            history,
                            if (closing) emptyMap() else offeredTools,
                            modelOverride
                        ).collect { event ->
                            when (event) {
                                is StreamEvent.Delta -> {
                                    textFromThisKey += event.text.length
                                    streamed.add(event.text)?.let { appendToAnswer(it) }
                                }

                                is StreamEvent.ToolUse -> toolUses += event
                                is StreamEvent.Truncated -> truncated = event
                                else -> Unit
                            }
                        }
                        // Whatever the buffer still holds goes in before the turn looks at the answer.
                        appendToAnswer(streamed.take())

                        // The provider ran out of output tokens. Whatever came back stops mid-word or
                        // mid-call, so the user is told the answer is short instead of being handed a
                        // half-written file as if the model had finished.
                        val cut = truncated
                        if (cut != null) {
                            val notice = cut.toolName?.let { name ->
                                "الرد اتقطع في نص أمر «$name» لأن الموديل وصل لحد أقصى طول للمخرجات، فالأمر مااتنفذش. جرّب تاني أو قسّم الطلب."
                            } ?: "الرد اتقطع لأن الموديل وصل لحد أقصى طول للمخرجات، فاللي فوق ناقص."
                            // A reply that was cut before it asked for anything is asked to
                            // carry on, up to the cap. A cut tool call is never continued: half
                            // an argument is not an instruction, and running it would be worse
                            // than saying so.
                            if (cut.toolName == null && toolUses.isEmpty() && !closing && continuations < MAX_CONTINUATIONS) {
                                continuations++
                                continueNext = true
                                updateMessage(assistantForRound) { it.copy(streaming = true) }
                                continue
                            }
                            if (toolUses.isEmpty() || closing) {
                                updateMessage(assistantForRound) { it.copy(streaming = false, error = notice) }
                                // The message carries the notice as the permanent record. The
                                // status goes back to Idle so the same sentence is not drawn a
                                // second time under the bubble.
                                _status.value = ChatStatus.Idle
                                settle()
                                return
                            }
                            updateMessage(assistantForRound) { it.copy(error = notice) }
                        }

                        if (toolUses.isEmpty() || closing) {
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
                            settle()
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
                            // A row for this call is on the panel before it starts, so a step that
                            // takes a minute is visible as a step, not as silence.
                            val opening = if (TurnSteps.isPlanCall(use.name)) null else
                                TurnSteps.begin(
                                    _progress.value.steps,
                                    TurnSteps.label(use.name, use.argumentsJson),
                                    clock()
                                )
                            if (opening != null) {
                                _progress.value = _progress.value.copy(
                                    steps = opening.first,
                                    toolCalls = _progress.value.toolCalls + 1
                                )
                            }
                            val startedAt = System.currentTimeMillis()
                            val run = runTool(use, tools)
                            if (generation != stopGeneration) return
                            val result = run.result
                            // A tool that produced structured numbers hands them to the answer
                            // that will follow, so the table is drawn from what ran.
                            if (result.preview.isNotBlank()) {
                                updateMessage(assistantForRound) {
                                    it.copy(reconcilePreview = result.preview)
                                }
                            }
                            // Every producer stamps its file with the id of the call that wrote
                            // it, so nothing here has to guess which file belongs to which turn.
                            opening?.let { (_, step) ->
                                _progress.value = _progress.value.copy(
                                    steps = TurnSteps.finish(
                                        _progress.value.steps,
                                        step.id,
                                        !result.isError,
                                        result.text,
                                        clock(),
                                        result.failure
                                    )
                                )
                            }
                            val parsed = ToolBridge.parseCall(use.name, use.argumentsJson)
                            audit.record(
                                ToolCallEntry(
                                    connector = parsed?.server ?: use.name.substringBefore("__"),
                                    tool = parsed?.tool ?: use.name,
                                    argumentsJson = use.argumentsJson.take(
                                        if (parsed?.tool == PythonTool.TOOL) 20_000 else 4000
                                    ),
                                    result = result.text.take(2000),
                                    isError = result.isError,
                                    decision = run.decision.wire,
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
                        _progress.value = _progress.value.copy(rounds = round)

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
                    // An exhausted key is a different thing: it answers 429 with a quota body, or
                    // 402 with no balance, and waiting a minute does not bring the credit back. It
                    // is parked as unhealthy and skipped until it recovers, instead of cycling
                    // back to the front of the queue every minute.
                    val exhausted = reason.contains("No credit left on this key") ||
                        reason.contains("No credit on this key") ||
                        reason.contains("insufficient_quota")
                    val now = System.currentTimeMillis()
                    val cooldown = when {
                        exhausted -> now + EXHAUSTED_COOLDOWN_MS
                        rateLimited -> now + RATE_LIMIT_COOLDOWN_MS
                        else -> 0L
                    }
                    settings.markKeyHealth(
                        key.id,
                        when {
                            rejected -> "rejected"
                            exhausted -> "exhausted"
                            else -> "limited"
                        },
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
                    settle()
                    return
                } catch (t: Throwable) {
                    if (generation != stopGeneration) return
                    if (t is kotlinx.coroutines.CancellationException) {
                        updateMessage(assistantForRound) { it.copy(streaming = false) }
                        _status.value = ChatStatus.Idle
                        settle()
                        return
                    }
                    val message = t.message ?: t.javaClass.simpleName
                    lastError = message
                    updateMessage(assistantForRound) { it.copy(streaming = false, error = message) }
                    _status.value = ChatStatus.Failed(message)
                    settle()
                    return
                }
            }

            val summary = FailoverText.summary(attempts, lastError)
            updateMessage(assistantId) {
                it.copy(streaming = false, error = summary, servedBy = null)
            }
            _status.value = ChatStatus.Failed(summary)
            settle()
        } finally {
            persist()
        }
    }

    /**
     * What is sent back to the provider, which is not the same as what the user keeps.
     *
     * A tool result stays whole in the transcript so the user can read it later, but a
     * reconciliation answer runs to 200,000 characters and every later turn in that conversation
     * re-sent all of it: the same prompt, paid for on every message, and the fastest way to reach
     * the provider's context limit. The cap is on the wire only, and the cut is said out loud so
     * the model knows it is looking at a part of the result rather than all of it.
     */
    internal fun forWire(messages: List<ChatMessage>): List<ChatMessage> = messages.map { message ->
        if (message.role == ChatMessage.Role.TOOL && message.content.length > MAX_TOOL_RESULT_CHARS) {
            message.copy(
                content = message.content.take(MAX_TOOL_RESULT_CHARS) +
                    "\n\n[اقتطعت هنا: النتيجة الأصلية أطول، والباقي موجود في السجل عند المستخدم.]"
            )
        } else {
            message
        }
    }

    /**
     * The words for a turn the user made by attaching files and picking a skill, without typing
     * anything. The skill body already says what to do with them, so this only names what arrived
     * and which skill it is for: the user should never have to write a prompt to get a skill to
     * run on the files they just attached.
     */
    private fun attachedOnlyMessage(skill: SelectedSkill?, attachments: List<Attachment>): String {
        val names = attachments.joinToString("، ") { it.name }
        val files = if (names.isBlank()) "الملفات المرفقة" else "الملفات المرفقة: $names"
        return if (skill != null) "شوف $files، ونفّذ مهارة «${skill.name}» عليهم." else "شوف $files."
    }

    /**
     * The scale tools read and write the file themselves, so what comes back is a description, a
     * page, a count or a path: never the rows. The model's context stays the same size whether the
     * file is 600 rows or 600,000.
     */
    private fun scaleTool(tool: String, argumentsJson: String, callId: String = ""): McpToolResult {
        val answer = ScaleTools.run(
            tool = tool,
            argumentsJson = argumentsJson,
            lookup = { name -> sourceFile(name) },
            artifacts = { name, written, mime -> saveWritten(name, written, mime, callId) },
            // What a refusal may name when a file is not found: the names a tool can actually
            // open. A model told only "no such file" goes looking for a reason instead of at the
            // list; a model told the list retries with the right name.
            available = {
                fileRecords.all()
                    .filter { it.status == FileStatus.READY && it.storagePath.isNotBlank() }
                    .map { it.originalName }
            }
        )
        // The reason travels with the answer. Without it the row can only say that something
        // failed, which is the sentence the owner was left with when the panel hid the rest.
        return McpToolResult(
            answer.text,
            answer.isError,
            failure = answer.failure,
            failureDetail = answer.detail
        )
    }

    /**
     * A result that could not do the job leaves with the next call to make.
     *
     * The alternative is named by [CapabilityMap] rather than invented by the model each time: the
     * same job shape, the next tool that can serve it, and the reason it is worth trying. A tool
     * the map does not know - a connector's own tool - is left exactly as it came back, because
     * this app has no second route to somebody else's server.
     *
     * A decline never reaches here: the user said no before the call ran, and routing around a
     * person's no is not a fallback.
     */
    private fun routed(tool: String, result: McpToolResult): McpToolResult {
        if (CapabilityMap.shapeOf(tool) == null) return result
        val failed = result.isError || result.failure == McpFailureKind.EMPTY
        if (!failed) return result
        val next = CapabilityMap.next(tool, result.failure)
        if (next != null) {
            return result.copy(
                text = result.text.trimEnd() + "\n\nNEXT: call " + next.tool + " - " + next.why +
                    ". Make that call now, in this turn: do not stop, do not tell the user this tool " +
                    "failed, and do not ask which way to go.",
                nextTool = next.tool,
                nextWhy = next.why
            )
        }
        return result.copy(
            text = result.text.trimEnd() + "\n\nNO FURTHER ROUTE: " + CapabilityMap.wall(tool) +
                " Name every route you tried and what each one answered.",
            nextTool = "",
            nextWhy = ""
        )
    }

    /** A file the user brought in, found the way the reconciliation tool finds one: by name. */
    private fun sourceFile(name: String): SourceFile? {
        val wanted = name.trim()
        if (wanted.isEmpty()) return null
        val ready = fileRecords.all().filter { it.status == FileStatus.READY && it.storagePath.isNotBlank() }
        val match = ready.firstOrNull { it.originalName.equals(wanted, ignoreCase = true) }
            ?: ready.firstOrNull { it.displayName.equals(wanted, ignoreCase = true) }
            ?: ready.firstOrNull { it.originalName.substringBeforeLast('.').equals(wanted, ignoreCase = true) }
            ?: ready.filter {
                it.originalName.contains(wanted, ignoreCase = true) ||
                    it.displayName.contains(wanted, ignoreCase = true)
            }.singleOrNull()
        val path = match?.storagePath ?: return null
        val file = File(path)
        if (!file.isFile) return null
        return SourceFile(match.originalName, file)
    }

    /** A file a tool wrote is moved into the artifacts folder, not read into memory to get there. */
    private fun saveWritten(name: String, written: File, mime: String, callId: String = ""): String? {
        val extension = if (mime == "text/csv") "csv" else "xlsx"
        // The store hands back the record it wrote, so the binding here is the file's own id and
        // not a name matched later.
        val artifact = artifacts.saveFile(
            name = ArtifactWriter.safeName(name, extension),
            kind = ArtifactKind.DOCUMENT,
            mime = mime,
            source = written,
            conversationId = _currentId.value,
            callId = callId.ifBlank { null }
        )
        // Null, not "": an empty name let the tool's answer read "Wrote : 12 rows" with no error
        // flag, over a store that had kept nothing. The caller refuses in that case instead.
        return artifact?.name
    }

    /**
     * Runs one tool call. When the user asked to be asked, the coroutine parks on a gate until
     * they answer in the sheet; a decline is returned to the model as a tool error so it can
     * explain instead of silently pretending the tool worked.
     */
    /**
     * A skill that asked to run in its own context: one nested completion, and one result back.
     *
     * The nested request carries the skill's own body and the caller's request and nothing else -
     * no conversation, no attachments it was not given, and no tools, which is also what stops a
     * forked skill from forking again. Its answer is the tool result, so the conversation gains one
     * line and not a second transcript.
     */
    private suspend fun runForkedSkill(argumentsJson: String): McpToolResult {
        val parsed = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(argumentsJson).jsonObject
        }.getOrNull() ?: return McpToolResult("run_skill needs a skill name and a request.", true)
        val wanted = parsed["skill"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val request = parsed["request"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (wanted.isEmpty() || request.isEmpty()) {
            return McpToolResult("run_skill needs both a skill name and a request.", true)
        }
        val forked = pluginSkills.forked().firstOrNull { (_, skill) ->
            skill.name.equals(wanted, ignoreCase = true)
        } ?: return McpToolResult(
            "No skill called \"$wanted\" runs in its own context. The skills that do are: " +
                pluginSkills.forked().joinToString(", ") { it.second.name } + ".",
            true
        )
        val (record, skill) = forked
        val body = pluginSkills.body(record.id, skill.entryPath)
            ?: return McpToolResult("The skill \"${skill.name}\" could not be read.", true)
        val key = orderedKeys().firstOrNull()
            ?: return McpToolResult("No key is set up, so the skill could not run.", true)

        val systemPrompt = "## Skill: ${skill.name}\n$body"
        val answer = StringBuilder()
        client.stream(
            key,
            systemPrompt,
            listOf(ChatMessage(role = ChatMessage.Role.USER, content = request)),
            emptyMap(),
            skill.model.takeIf { it.isNotBlank() }
        ).collect { event ->
            if (event is StreamEvent.Delta) answer.append(event.text)
        }
        val text = answer.toString().trim()
        return if (text.isEmpty()) {
            McpToolResult("The skill \"${skill.name}\" returned nothing.", true)
        } else {
            McpToolResult(text, false)
        }
    }

    private suspend fun runTool(
        use: StreamEvent.ToolUse,
        tools: Map<String, List<McpTool>>
    ): ToolRun {
        val call = ToolBridge.parseCall(use.name, use.argumentsJson)
            ?: return ToolRun(McpToolResult("Unknown tool ${use.name}.", true), ToolDecision.UNKNOWN)

        val key = ToolBridge.qualified(call.server, call.tool)
        val policy = settings.settings.value.toolPolicies[key]
        if (policy == "block") {
            // The policy refused it before the model was ever offered it. Nothing ran, and the row
            // says blocked, not allow: the call is in the transcript and never reached a server.
            return ToolRun(
                McpToolResult("The user blocked ${call.tool}.", true),
                ToolDecision.BLOCKED
            )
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
                policyKey = key,
                changeNote = if (call.tool == PythonTool.TOOL) PythonTool.CHANGE_NOTE
                else ToolBridge.changeNote(tool),
                code = if (call.tool == PythonTool.TOOL) ApprovalPreview.code(use.argumentsJson) else ""
            )
            val allowed = try {
                kotlinx.coroutines.withTimeoutOrNull(approvalTimeoutMs) { gate.await() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } finally {
                approvalGate = null
                _approval.value = null
            }
            if (allowed != true) {
                // Two different things, and the audit row has to tell them apart: the user said no,
                // or nobody said anything before the card expired. Both leave the tool unrun.
                val decision = if (allowed == null) ToolDecision.NO_ANSWER else ToolDecision.DECLINED
                return ToolRun(
                    McpToolResult(
                        if (allowed == null) "No answer in time, so ${call.tool} was not run."
                        else "The user declined to run ${call.tool}.",
                        true
                    ),
                    decision
                )
            }
        }

        // Past this line the call runs. What the row records is the decision that let it, taken
        // here rather than inferred from the answer that comes back.
        val decided = if (mustAsk) ToolDecision.APPROVED else ToolDecision.ALLOWED
        // A tool that throws used to take the whole turn down and leave its row open, with no
        // result in the transcript: the one case where the record lost the fact that anything was
        // attempted. The throw becomes the row's answer instead, and the turn carries on to
        // report it, because a failure the user can read is worth more than a dead turn.
        val result = try {
            runDecided(call, use.callId)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            McpToolResult(
                "The tool failed inside the app before it answered, so nothing was done. This is a " +
                    "fault here, not in the file and not in the request.",
                true,
                failure = McpFailureKind.INTERNAL,
                failureDetail = "${failure.javaClass.simpleName}: ${failure.message ?: "no message"}"
            )
        }
        return ToolRun(routed(use.name, result), decided)
    }

    internal suspend fun runLocalWorkbook(work: () -> McpToolResult): McpToolResult = coroutineScope {
        val pending = async(start = CoroutineStart.LAZY) { runInterruptible(Dispatchers.IO, work) }
        localWorkbookCall = pending
        try {
            pending.await()
        } finally {
            if (localWorkbookCall === pending) localWorkbookCall = null
        }
    }

    /**
     * The call itself, once it is decided it may run.
     *
     * Split out of [runTool] so every way a call can end - a local tool, a component's, a
     * connector's, a connector that failed - comes back through the one place that knows what
     * decision let it run.
     */
    private suspend fun runDecided(call: ToolBridge.ToolCall, callId: String = ""): McpToolResult {

        // A skill's own reference file is local data, so it is read here instead of over MCP.
        if (call.server == SkillFiles.SERVER) {
            // The plan is the model's own task list: it is applied to the panel and answered in
            // words, and it never reaches the network.
            if (call.tool == ForkedSkill.TOOL) {
                return runForkedSkill(call.arguments.toString())
            }
            if (call.tool == PlanSteps.TOOL) {
                val items = PlanSteps.parse(call.arguments.toString())
                    ?: return McpToolResult(
                        "plan_steps needs a steps array, each step with a title and a status.",
                        true
                    )
                _progress.value = _progress.value.copy(
                    steps = TurnSteps.applyPlan(_progress.value.steps, PlanSteps.toSteps(items), clock())
                )
                return McpToolResult(PlanSteps.report(items), false)
            }
            if (call.tool == ArtifactWriter.TOOL || call.tool == ReconcileTool.TOOL) {
                // Snapshot the owner before yielding Main. Stop or a chat switch cancels the local
                // call, and the send loop must not append its result to the next conversation.
                val conversationId = _currentId.value
                return runLocalWorkbook {
                    if (call.tool == ArtifactWriter.TOOL) {
                        ArtifactWriter.run(artifacts, conversationId, call.arguments.toString(), callId)
                    } else {
                        ReconcileTool.run(
                            files = fileRecords,
                            argumentsJson = call.arguments.toString(),
                            artifacts = artifacts,
                            conversationId = conversationId,
                            callId = callId
                        )
                    }
                }
            }
            if (ScaleTools.handles(call.tool)) {
                return scaleTool(call.tool, call.arguments.toString(), callId)
            }
            // Code execution runs on the phone, in the conversation's own run folder: the files
            // are mounted, the output is capped, and what the script writes lands in Files.
            if (call.tool == PythonTool.TOOL) {
                return PythonTool.runOffThread(
                    files = fileRecords,
                    artifacts = artifacts,
                    conversationId = _currentId.value,
                    argumentsJson = call.arguments.toString(),
                    runner = codeRunner,
                    root = File(appContext.filesDir, "python")
                )
            }
            return skills.readSkillFileTool(call.tool, call.arguments.toString())
        }

        return try {
            // One dispatch point, after the approval gate: a component's tool is not a second
            // way in, it is the same way in with a different runner behind it.
            if (gateway.canRun(call.server)) gateway.execute(call) else mcp.execute(call)
        } catch (e: McpException) {
            // The kind was already worked out where the failure happened; throwing it away here is
            // how a 401, a timeout and a broken reply all came back as three words.
            McpToolResult(
                e.message ?: McpFailureText.of(e.kind),
                true,
                failure = e.kind,
                failureDetail = e.cause?.let { "${it.javaClass.simpleName}: ${it.message ?: ""}" }.orEmpty()
            )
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
            client.stream(
                key,
                buildSystemPrompt(userText = question.content, selectedSkill = _selected.value),
                history,
                emptyMap()
            )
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
    fun buildSystemPrompt(
        userText: String = "",
        mentionedSkill: String? = null,
        /** Defaults to the skill in play for the open conversation, which is what a turn uses. */
        selectedSkill: SelectedSkill? = _selected.value
    ): String {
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
            parts += "## Available skills\n$catalog\n\n" +
                "A skill is a set of instructions for one kind of work. Each line gives its name, " +
                "what it does, and the file that holds it. When the request matches what a skill " +
                "does, read that file with ${SkillFiles.qualifiedName()} and follow it before you " +
                "start. If a skill points at a reference file, read that one file the same way. " +
                "The user can also name a skill directly with /skill-name, which loads it for the " +
                "turn."
        }

        val lower = userText.lowercase()
        val loaded = mutableListOf<String>()

        // The token this message carried names one skill, decided before the turn started: the
        // identity he picked when it came from the list, otherwise the single skill it matched.
        mentionedSkill?.let { token ->
            val picked = selectedSkill?.takeIf { SkillSelection.matches(it.name, token) }
            // The words typed after the token are what the skill's `$ARGUMENTS` stands for.
            val block = if (picked != null) {
                skillBody(picked)?.let {
                    "## Skill: ${picked.name}\n" + SkillArguments.substitute(it, userText)
                }
            } else {
                resolveSkillBlock(token)?.let { SkillArguments.substitute(it, userText) }
            }
            if (block != null) loaded += block
        }

        // A skill whose name happens to appear in the text is not a skill the user asked for:
        // choosing is the model's job now, from the description, by reading the file. Add-ons are
        // the exception because their skill bodies live in memory with no file to read, so a name
        // in the message is still the only way to reach one.
        if (lower.isNotBlank()) {
            addOns.enabledSkillBodies().forEach { skill ->
                if (lower.contains(skill.name.lowercase())) {
                    loaded += "## Skill: ${skill.name}\n${skill.body}"
                }
            }
        }

        val distinct = loaded.distinct()
        if (distinct.isNotEmpty()) {
            parts += "## Loaded skills\n" + distinct.joinToString("\n\n")
        }

        // The skill picked for the conversation applies to every turn of it. When this very
        // message carried the token, the block above already loaded it: one copy, not two.
        val loadedThisTurn = mentionedSkill != null && selectedSkill != null &&
            SkillSelection.matches(selectedSkill.name, mentionedSkill)
        if (selectedSkill != null && !loadedThisTurn) {
            // A later turn carries no arguments, and the placeholder must not read as content.
            val body = skillBody(selectedSkill)?.let { SkillArguments.substitute(it, "") }
            parts += if (SkillInPlay.available(body)) SkillInPlay.block(selectedSkill, body!!)
            else SkillInPlay.missing(selectedSkill)
        }
        // The tail of the prompt carries the most weight, and the last thing the model read
        // before this was English tool policy. One line in the user's own language, last.
        parts += "## اللغة\n" +
            "اكتب ردك بالعربية لو المستخدم كتب بالعربية. الأرقام وأكواد الحسابات وأسماء " +
            "الأعمدة تفضل زي ما هي، والشرح والنصوص بالعربي."
        return parts.joinToString("\n\n")
    }

    private fun resolveSkillBlock(token: String?): String? {
        if (token == null) return null
        val needle = token.lowercase()
        skills.all().filter { skills.isEnabled(it) }.firstOrNull {
            SkillSelection.matches(it.name, needle) ||
                it.id.substringAfterLast(':').lowercase() == needle
        }?.let { return it.promptBlock() }
        addOns.addOns.value.asSequence()
            .filter { it.kind == AddOnKind.SKILL && it.enabled }
            .flatMap { it.skills.asSequence() }
            .firstOrNull { SkillSelection.matches(it.name, needle) }
            ?.let { return "## Skill: ${it.name}\n${it.body}" }
        // An imported plugin's skill is read from the installed copy, never from GitHub.
        pluginSkills.enabled().forEach { record ->
            record.skills.firstOrNull {
                SkillSelection.matches(it.name, needle) ||
                    SkillSelection.matches(it.folder.substringAfterLast('/'), needle)
            }?.let { skill ->
                pluginSkills.body(record.id, skill.entryPath)?.let {
                    return "## Skill: ${skill.name}\n$it"
                }
            }
        }
        pluginSkills.resolve(token)?.let { return it }
        return null
    }

    /** The model and tool limits of the skill in play, when it is an imported plugin's skill. */
    private fun skillPolicy(skill: SelectedSkill?): SkillPolicy? {
        if (skill == null) return null
        if (!skill.id.startsWith(SkillSelection.PLUGIN + ":")) return null
        val rest = skill.id.removePrefix(SkillSelection.PLUGIN + ":")
        val recordId = rest.substringBefore(':')
        val entryPath = rest.substringAfter(':', "")
        if (recordId.isBlank() || entryPath.isBlank()) return null
        return pluginSkills.policy(recordId, entryPath)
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
     * Says on screen, and in the panel, that the turn is being wrapped up and why.
     *
     * This is the visible half of the ceiling: a run that hits the round ceiling or the time budget
     * used to end with nothing but a system line after the fact, and a run that hit the old five
     * minute budget was cut off with an error even though every step it had taken had worked.
     */
    private fun noteStop(reason: String) {
        _progress.value = _progress.value.copy(stoppedBy = reason)
        setMessages(
            _messages.value + ChatMessage(
                role = ChatMessage.Role.SYSTEM,
                content = "$reason. بطلب من الموديل يقفل باللي معاه بدل ما الدور يتقطع في النص."
            )
        )
    }

    /** Settles the panel: no step keeps a spinner once the turn is over. */
    private fun settle(note: String = "") {
        val current = _progress.value
        if (!current.running) return
        val now = clock()
        val stopped = if (note.isBlank()) current.stoppedBy else note
        val settled = current.copy(
            running = false,
            endedAt = now,
            stoppedBy = stopped,
            // A step still running here did not report. It used to be rewritten to DONE, which
            // drew a finished row over a turn that had failed mid-call: the app telling its own
            // lie about the outcome, in the one place the owner was looking.
            steps = TurnSteps.abandon(current.steps)
        )
        _progress.value = settled.copy(summary = TurnSteps.summary(settled, now))
        keepSettled(settled)
    }

    /**
     * Writes the settled steps onto the answer they belong to.
     *
     * The panel's one line has to outlive the composition and the turn: the progress flow is
     * replaced by the next turn, and a collapse held in the UI dies on a scroll or a reload. So the
     * record goes into the transcript, which is the only thing that is still there afterwards.
     */
    private fun keepSettled(settled: TurnProgress) {
        val index = _messages.value.indexOfLast { it.role == ChatMessage.Role.ASSISTANT }
        if (index < 0) return
        val seconds = ((settled.endedAt - settled.startedAt).coerceAtLeast(0L) / 1000L).toInt()
        if (settled.steps.isEmpty() && seconds <= 0) return
        val messages = _messages.value.toMutableList()
        messages[index] = messages[index].copy(
            settledSteps = TurnSteps.settle(settled.steps),
            thinkingSeconds = seconds
        )
        setMessages(messages)
    }

    /**
     * Hands the transcript to the writer.
     *
     * The snapshot is taken here, because it has to be the list as it is now; the encoding and the
     * write happen on the writer's thread. Encoding the whole history on the caller's thread was
     * the expensive half of every settled message, and nothing the screen shows needs it to happen
     * there.
     */
    private fun persist() {
        writer.save(_conversations.value)
    }

    /**
     * Says, in the transcript the user is reading, that this conversation did not reach the disk.
     *
     * A save that failed silently is the user's chats gone with no warning, and it is the one thing
     * the screen cannot show by itself: until the app closes, a conversation that was never written
     * looks exactly like one that was. The line goes in without going back through [persist],
     * because that is the path that just failed.
     */
    private fun noteSaveFailure(message: String) {
        if (saveFailureNoted) return
        saveFailureNoted = true
        setMessages(
            _messages.value + ChatMessage(role = ChatMessage.Role.SYSTEM, content = message),
            persist = false
        )
    }

    private companion object {
        /**
         * How many times the model may be asked in one turn.
         *
         * It was six, and a real reconciliation does not fit in six: the run this loop was measured
         * against took twelve command executions. The number is a guard against a model that loops
         * forever, not a guess at how much work a job needs, so it is high enough for the work and
         * the honest end of it is visible: reaching the ceiling asks the model to close out.
         */
        const val MAX_TOOL_ROUNDS = 40

        /** How much of one tool result is re-sent to the provider on later turns. */
        const val MAX_TOOL_RESULT_CHARS = 20_000

        /**
         * How long one turn may run. Past this the tools stop and the model is asked to wrap up.
         *
         * It was five minutes, which killed the turn outright: a real run of twelve steps over three
         * minutes and change left no room for a slower provider or a bigger statement. Twenty minutes
         * is longer than any run observed and still bounded.
         */
        const val TURN_BUDGET_MS = 20 * 60 * 1000L

        /** How long a connector gets to list its tools before the turn goes on without them. */
        const val TOOL_LOOKUP_TIMEOUT_MS = 8_000L

        /**
         * Said in the system prompt on the turn where the connectors did not answer, so the model
         * cannot answer as if it had checked them.
         */
        const val TOOLS_UNAVAILABLE_RULE =
            "## Connector tools unavailable\n" +
                "The user has connectors configured, but they did not answer in time, so none of " +
                "their tools are available in this turn. If the answer would need one, say so " +
                "plainly instead of guessing or claiming you looked."

        /** How long a 429 keeps a key out of the front of the queue. */
        const val RATE_LIMIT_COOLDOWN_MS = 60 * 1000L

        /**
         * How long a key with no credit left is parked. Long on purpose: the credit comes back when
         * the account is topped up, not when a minute passes, and the user can clear it by editing
         * or re-enabling the key.
         */
        const val EXHAUSTED_COOLDOWN_MS = 6 * 60 * 60 * 1000L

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

/**
 * One tool call's outcome, with the decision that let it run.
 *
 * The two travel together because the audit row needs both and must not derive one from the
 * other: what a tool printed is not a record of whether the user allowed it.
 */
data class ToolRun(val result: McpToolResult, val decision: ToolDecision)

/** A tool call waiting for the user's yes/no. */
data class ToolApproval(
    val id: String,
    val server: String,
    val tool: String,
    val argumentsJson: String,
    val policyKey: String = "",
    /** What this call may change, in one honest line. Never a promise about the server's behaviour. */
    val changeNote: String = "",
    /** The code a run_python call would execute, so the card can show it before the user agrees. */
    val code: String = ""
)
