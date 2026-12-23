package dev.musaed.app.data

import android.content.Context
import dev.musaed.app.data.composer.ConversationSkill
import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.data.composer.SkillInPlay
import dev.musaed.app.data.composer.SkillArguments
import dev.musaed.app.data.composer.SkillResolution
import dev.musaed.app.data.composer.SkillPick
import dev.musaed.app.data.composer.SkillSelection
import dev.musaed.app.data.extensions.ExtensionGateway
import dev.musaed.app.data.extensions.ExtensionAgents
import dev.musaed.app.data.extensions.ExtensionCommands
import dev.musaed.app.data.extensions.ForkedSkill
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.SkillPolicy
import dev.musaed.app.TurnKeepAlive
import dev.musaed.app.data.python.CodeRunner
import dev.musaed.app.data.python.PythonProcessRunner
import dev.musaed.app.data.python.WorkbookPolish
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
import dev.musaed.app.data.search.FileWorkspace
import dev.musaed.app.data.search.SearchFilesTool
import dev.musaed.app.data.workpaper.SourceCounts
import dev.musaed.app.data.workpaper.TurnShape
import dev.musaed.app.data.workpaper.WorkpaperFileGate
import dev.musaed.app.data.workpaper.WorkpaperContracts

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
    /** Commands an imported Claude plugin brought: `/name` in the composer. */
    private val pluginCommands: ExtensionCommands = ExtensionCommands(),
    /** Agents an imported Claude plugin brought: offered to the model through one tool. */
    private val pluginAgents: ExtensionAgents = ExtensionAgents(),
    /** Where a file the model writes lands, so it shows up in the Files screen. */
    private val artifacts: ArtifactStore = ArtifactStore(context),
    /** The files the user brought in, which is where reconcile_files reads its two sides from. */
    private val fileRecords: FileRecordStore = FileRecordStore(context),
    /**
     * The index over the text of those files, so the model can search them as a tool instead of
     * carrying a whole workbook into the turn. Null in a test that does not build one.
     */
    private val fileWorkspace: FileWorkspace? = null,
    /** What the app keeps between turns and between chats, and the tools that write to it. */
    private val memory: MemoryStore = MemoryStore(context),
    /** How many times the model may be asked in one turn before it is asked to wrap up. */
    private val maxToolRounds: Int = MAX_TOOL_ROUNDS,
    /** How long a turn may run before it is asked to wrap up. Not a kill switch: see [send]. */
    private val turnBudgetMs: Long = TURN_BUDGET_MS,
    /** The clock the budget is measured on, so a test can compress three minutes into a millisecond. */
    private val clock: () -> Long = System::currentTimeMillis,
    /** The Python behind run_python. A test passes a fake so no interpreter is needed. */
    // The interpreter runs in its own process: a script that crashes it or will not stop costs
    // that process, and the app ends it and starts another one.
    private val codeRunner: CodeRunner = PythonProcessRunner(context),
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

        // A kill in the middle of a turn leaves the last state of the open conversation in the
        // journal and an older copy in the snapshot. Replaying it is what makes the app open on
        // what the user was looking at, instead of on the turn before it.
        val restored = TranscriptWriter.replay(storeFile, json, saved)

        if (restored.isEmpty()) {
            val fresh = Conversation()
            _conversations.value = listOf(fresh)
            _currentId.value = fresh.id
            _messages.value = emptyList()
        } else {
            _conversations.value = restored
            val newest = restored.first()
            _currentId.value = newest.id
            _messages.value = newest.messages
        }
        _selected.value = ConversationSkill.of(_conversations.value, _currentId.value)
        persist()
    }

    /**
     * Runs the last question again.
     *
     * The answer and everything the turn added after it are dropped first, so the transcript holds
     * one answer to that question rather than two, and the request goes out with the same history
     * the first attempt had. The user's own message is not duplicated: it is already there.
     */
    suspend fun regenerate() {
        if (_status.value is ChatStatus.Thinking || _status.value is ChatStatus.RunningTool) return
        val messages = _messages.value
        val lastAssistant = messages.indexOfLast { it.role == ChatMessage.Role.ASSISTANT }
        if (lastAssistant < 0) return
        val lastUser = messages.take(lastAssistant).indexOfLast { it.role == ChatMessage.Role.USER }
        if (lastUser < 0) return
        val question = messages[lastUser]
        setMessages(messages.take(lastUser))
        send(question.content, question.attachments, appendUser = false)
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
    /**
     * How hard the model should think on the turns that follow.
     *
     * It is stored on the active key, where the request already reads it, so the choice applies to
     * every chat using that key and survives a restart. "default" clears it and lets the provider
     * decide, which is what an unconfigured key does.
     */
    fun setReasoningEffort(effort: String) {
        val state = settings.settings.value
        val active = state.keys.firstOrNull { it.id == state.activeKeyId } ?: return
        settings.upsertKey(active.copy(reasoningEffort = effort))
    }

    /**
     * The skill the model just read, as the skill in play.
     *
     * The model choosing a skill from the request is the default path - the prompt tells it to read
     * the skill's file and follow it - but until now the choice left no trace in the app, so it
     * looked as though the app never chose and the user had to pick by hand. Reading the file is the
     * choice; this records it.
     */
    private fun noteSkillRead(argumentsJson: String) {
        val path = runCatching {
            Json.parseToJsonElement(argumentsJson).jsonObject["path"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: return
        val chosen = pluginSkills.chosenBy(path) ?: return
        val taken = SkillPick.fromModel(_selected.value, chosen) ?: return
        if (_selected.value == taken) return
        val id = _currentId.value
        _conversations.value = ConversationSkill.with(_conversations.value, id, taken)
        _selected.value = taken
        persist()
    }

    fun selectSkill(skill: SelectedSkill?) {
        // A skill the user picks is his, whatever the app chose before it.
        val picked = skill?.copy(auto = false)
        val id = _currentId.value
        _conversations.value = ConversationSkill.with(_conversations.value, id, picked)
        _selected.value = picked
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
        // A plugin's commands are typed the same way, so the composer has to recognise them as
        // installed things rather than as a slash the user mistyped.
        for (command in pluginCommands.names()) {
            add(SkillSelection.token(command.first))
            add(command.first.trim().lowercase())
            add(SkillSelection.qualified(command.second, command.first))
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

    /**
     * The skill the request is for, from the skills installed right now.
     *
     * Only a clear winner is taken. A wrong pick is worse than none: it brings its own workbook
     * shape and its own contract, and a file refused for the wrong skill's shape is a worse turn
     * than one that says which skill it did not recognise.
     */
    private fun autoPickSkill(
        request: String
    ): dev.musaed.app.data.composer.SkillAutoPick.Result {
        val candidates = ArrayList<dev.musaed.app.data.composer.SkillAutoPick.Candidate>()
        skills.all().filter { skills.isEnabled(it) }.forEach { skill ->
            candidates += dev.musaed.app.data.composer.SkillAutoPick.Candidate(
                skill = SelectedSkill(
                    id = SkillSelection.LOCAL + ":" + skill.id,
                    name = skill.name,
                    auto = true
                ),
                name = skill.name,
                description = skill.description.orEmpty()
            )
        }
        pluginSkills.enabled().forEach { record ->
            record.skills.filter { it.userInvocable }.forEach { skill ->
                candidates += dev.musaed.app.data.composer.SkillAutoPick.Candidate(
                    skill = SelectedSkill(
                        id = SkillSelection.pluginSkillId(record.id, skill.entryPath),
                        name = skill.name,
                        componentName = record.name,
                        auto = true
                    ),
                    name = skill.name,
                    description = skill.description,
                    whenToUse = skill.whenToUse
                )
            }
        }
        return dev.musaed.app.data.composer.SkillAutoPick.decide(request, candidates)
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
        // A command is a real thing the user can type: it is not a skill that failed to resolve.
        if (pluginCommands.has(token)) return null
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
        if (persist) persist() else journalDraft()
    }

    /**
     * Keeps the turn on disk while it is still running.
     *
     * A turn can take minutes and the message in it is only in memory until it settles, so a kill
     * in the middle of one used to lose the whole turn. The draft is written at most every couple
     * of seconds - the writer debounces on top of that - so a streaming answer costs a few small
     * appends instead of one write per token.
     */
    private fun journalDraft() {
        val now = System.currentTimeMillis()
        if (now - lastDraftSavedAt < DRAFT_SAVE_MS) return
        lastDraftSavedAt = now
        persist()
    }

    private var lastDraftSavedAt = 0L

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

    suspend fun send(
        text: String,
        attachments: List<Attachment> = emptyList(),
        /** False when the turn is being run again for a message that is already in the transcript. */
        appendUser: Boolean = true
    ) {
        val raw = text.trim()
        if (raw.isEmpty() && attachments.isEmpty()) return
        if (_status.value is ChatStatus.Thinking || _status.value is ChatStatus.RunningTool) return
        val generation = stopGeneration

        // A token that names a skill becomes the skill in play for this conversation; the token
        // itself never reaches the model as text.
        val (typed, found) = SkillMention.find(raw, skillTokens())
        // A command is not a skill: its own file is this turn's instruction, and what the user
        // typed after the name goes where the file asks for it. A command whose file is missing is
        // said out loud, because a turn that ran nothing while looking like it ran is worse than
        // no turn at all.
        val commandBody = if (pluginCommands.has(found)) pluginCommands.expand(found, typed) else null
        if (pluginCommands.has(found) && commandBody == null) {
            _status.value = ChatStatus.Failed("الأمر «/${found}» موجود، بس ملفه مش على الجهاز. استورد الإضافة تاني.")
            return
        }
        val prompt = commandBody ?: typed
        val skillToken = if (commandBody != null) null else found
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
            // A command's body is the instruction the turn runs, not something the person typed:
            // the bubble keeps their own words and the model gets the expanded command.
            content = if (commandBody != null) raw
            else prompt.ifBlank { attachedOnlyMessage(_selected.value, attachments) },
            attachments = attachments,
            at = System.currentTimeMillis()
        )
        val assistantId = java.util.UUID.randomUUID().toString()
        setMessages(
            (if (appendUser) _messages.value + userMessage else _messages.value) + ChatMessage(
                id = assistantId,
                role = ChatMessage.Role.ASSISTANT,
                content = "",
                streaming = true,
                at = System.currentTimeMillis()
            )
        )

        // The request picks the skill, not the model's willingness to open a file. Until now the
        // app could only record a skill the model had read, so a turn that never read one ran with
        // nothing in play while looking exactly like a turn that had - which is what three measured
        // runs showed. The pick happens before the system prompt, the tool policy, the model
        // override and the contract are read, so all four come from one decision.
        // What the request asked the workbook to look like, and whether it allows a CSV. Read
        // once, here, and carried down to every write route as an argument: a field would let a
        // second turn inherit the first one's shape and refuse a correct workbook over words
        // nobody said in it.
        val turnShape = TurnShape.from(prompt)
        var nearMisses: List<String> = emptyList()
        if (_selected.value == null && skillToken == null && commandBody == null) {
            val decided = autoPickSkill(prompt)
            nearMisses = decided.near
            decided.skill?.let { picked ->
                _selected.value = picked
                persist()
            }
        }
        var systemPrompt = buildSystemPrompt(
            userText = prompt,
            mentionedSkill = skillToken,
            selectedSkill = _selected.value
        )
        if (_selected.value == null) {
            // Said out loud rather than implied: no skill was chosen, so no skill's rules are
            // applied to this turn, and the model is not to behave as though one were. The two it
            // nearly picked are named, so the question it asks is one the user can answer in a word.
            systemPrompt += "\n\n" + NO_SKILL_RULE
            if (nearMisses.isNotEmpty()) {
                systemPrompt += " It was between: " + nearMisses.joinToString(" and ") + "."
            }
        }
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
                        // Searching is a tool of the app's own, keyless by default, so the model can
                        // check something current instead of answering from memory.
                        add(WebSearch.declaration)
                        // Research is a loop, not one search: a page can be opened by its URL so
                        // the model can go deeper than the two the search itself read.
                        add(WebSearch.readDeclaration)
                        // A skill's own script can be run, not only read.
                        add(SkillScripts.declaration)
                        // What the user told the app to keep, so it can be written from the chat.
                        MemoryTools.declarations.forEach { add(it) }
                        add(ArtifactWriter.declaration)
                        add(ReconcileTool.declaration)
                        // Only when there is something indexed to search: a tool the app cannot
                        // serve should never be dangled in front of the model.
                        if (fileWorkspace?.status?.value?.let { it.indexed + it.noText + it.failed } ?: 0 > 0) {
                            add(SearchFilesTool.declaration)
                        }
                        add(PlanSteps.declaration)
                        add(PythonTool.declaration(appContext))
                        // An add-on skill's body is in the app's storage, so it is read on request
                        // instead of being pasted in every turn. Offered only when there is one.
                        if (AddOnSkills.names(addOns).isNotEmpty()) add(AddOnSkills.declaration)
                        // Offered only when a skill actually asked to run in its own context, so a
                        // tool the app cannot serve is never dangled in front of the model.
                        if (pluginSkills.forked().isNotEmpty()) add(ForkedSkill.declaration)
                        // An imported plugin's agents, offered as one tool with the agents named in
                        // it, and only when there is at least one to run.
                        if (pluginAgents.names().isNotEmpty()) {
                            add(ExtensionAgents.declaration(pluginAgents.catalog()))
                        }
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
        // The same failing call coming back is noticed here, per turn: a model that repeats it is
        // told what to change on the second failure and stopped on the third, instead of spending
        // the rest of the round budget on it.
        val repeatGuard = RepeatGuard()
        // Every key that failed this turn, so the final line can say which were tried and why.
        val attempts = mutableListOf<Pair<String, String>>()

        val turnStarted = clock()
        val turnDeadline = turnStarted + turnBudgetMs
        _progress.value = TurnProgress(running = true, startedAt = turnStarted)
        // The turn is about to run for a while: hold the process so leaving the app does not end it.
        TurnKeepAlive.start(appContext)

        try {
            for ((index, key) in keys.withIndex()) {
                val isLastKey = index == keys.lastIndex
                _status.value = ChatStatus.Thinking(key.label)
                var textFromThisKey = 0
                var assistantForRound = assistantId
                // Declared outside the try because the catch blocks need it: when the closing call
                // is the one that fails, the app still owes the person what the turn produced.
                var closing = false
                // A reply cut by the output ceiling is not the end of the turn: the model is asked
                // to carry on from the last thing it wrote, with more room, before the person is
                // told the answer is short. Two continuations, and then it is said plainly.
                var continuations = 0
                var continuationNudge = ""
                var ceiling = key.outputCeiling
                var nudged = false

                try {
                    var round = 0
                    // The ceiling and the budget end the tool work, not the turn. When either is
                    // reached the model is asked once more with no tools offered, so it answers
                    // with what it has and the run ends with a result instead of dying mid-step.
                    while (true) {
                        if (!closing) {
                            val overBudget = clock() > turnDeadline
                            if (round == TOOL_ROUND_NUDGE_AT && !nudged) {
                                nudged = true
                                setMessages(
                                    _messages.value + ChatMessage(
                                        role = ChatMessage.Role.SYSTEM,
                                        content = "فات $round جولة من $maxToolRounds. ابدأ تكتب الملف " +
                                            "اللي المستخدم طالبه باللي عندك دلوقتي، وكمّل التفاصيل بعده."
                                    )
                                )
                            }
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
                        val window = WireHistory.fit(
                            forWire(
                                _messages.value.filter {
                                    it.id != assistantForRound && it.role != ChatMessage.Role.SYSTEM
                                }
                            )
                        )
                        // The transcript keeps what the person typed - `/brainstorm ربحية الربع` -
                        // and the model is given the command's own instruction for that same
                        // message. Without this the command's body never reaches the request, and
                        // the turn answers a slash command as if it were a question.
                        val history = if (commandBody != null) {
                            window.messages.map { message ->
                                if (message.role == ChatMessage.Role.USER && message.content == raw) {
                                    message.copy(content = prompt)
                                } else {
                                    message
                                }
                            }
                        } else {
                            window.messages
                        }
                        if (window.leftOut > 0 && window.note.isNotBlank()) {
                            // The model is told what it is no longer reading, and the user is told
                            // once: the transcript on the phone still has every message.
                            systemPrompt = systemPrompt.trimEnd() + "\n\n" + window.note
                            if (_messages.value.lastOrNull()?.content != window.note) {
                                setMessages(
                                    _messages.value + ChatMessage(
                                        role = ChatMessage.Role.SYSTEM,
                                        content = window.note
                                    )
                                )
                            }
                        }

                        // Fragments arrive per token; the list is rebuilt per flush, not per token.
                        val streamed = StreamBuffer()
                        fun appendToAnswer(text: String) {
                            if (text.isEmpty()) return
                            updateMessage(assistantForRound) { current ->
                                current.copy(content = current.content + text, servedBy = key.label)
                            }
                        }
                        // The thinking is buffered on its own channel and shown as it arrives: a
                        // reasoning reply can spend minutes before its first word of answer, and
                        // silence for that long is indistinguishable from a hang.
                        val streamedThinking = StreamBuffer()
                        fun appendToThinking(text: String) {
                            if (text.isEmpty()) return
                            updateMessage(assistantForRound) { current ->
                                current.copy(thinking = current.thinking + text, servedBy = key.label)
                            }
                        }
                        Timings.mark("turn:request", key.label)
                        var firstTokenSeen = false
                        var thinkingFrom = 0L
                        var realUsage: StreamEvent.Usage? = null
                        client.stream(
                            key.copy(maxOutputTokens = ceiling),
                            systemPrompt + continuationNudge,
                            history,
                            if (closing) emptyMap() else offeredTools,
                            modelOverride
                        ).collect { event ->
                            when (event) {
                                is StreamEvent.Delta -> {
                                    if (!firstTokenSeen) {
                                        firstTokenSeen = true
                                        Timings.mark("turn:firstToken", key.label)
                                    }
                                    textFromThisKey += event.text.length
                                    streamed.add(event.text)?.let { appendToAnswer(it) }
                                }

                                is StreamEvent.Reasoning -> {
                                    if (thinkingFrom == 0L) thinkingFrom = System.currentTimeMillis()
                                    if (!firstTokenSeen) {
                                        firstTokenSeen = true
                                        Timings.mark("turn:firstThinking", key.label)
                                    }
                                    streamedThinking.add(event.text)?.let { appendToThinking(it) }
                                }

                                is StreamEvent.Usage -> realUsage = event
                                is StreamEvent.ToolUse -> toolUses += event
                                is StreamEvent.Truncated -> truncated = event
                                else -> Unit
                            }
                        }
                        // Whatever the buffer still holds goes in before the turn looks at the answer.
                        appendToAnswer(streamed.take())
                        appendToThinking(streamedThinking.take())

                        // The provider ran out of output tokens. Whatever came back stops mid-word or
                        // mid-call, so the user is told the answer is short instead of being handed a
                        // half-written file as if the model had finished.
                        val cut = truncated
                        if (cut != null) {
                            val notice = cut.toolName?.let { name ->
                                "الرد اتقطع في نص أمر «$name» لأن الموديل وصل لحد أقصى طول للمخرجات، فالأمر مااتنفذش. جرّب تاني أو قسّم الطلب."
                            } ?: "الرد اتقطع لأن الموديل وصل لحد أقصى طول للمخرجات، فاللي فوق ناقص."
                            // Recovery before the notice. A reasoning model can spend the whole
                            // output budget before its first visible word, which is exactly what a
                            // first reply cut with no tool call looks like: so the same turn goes on
                            // with twice the room and the last thing the model wrote in front of it,
                            // and the person is told the answer is short only after that has failed.
                            if (toolUses.isEmpty() && !closing && continuations < MAX_CONTINUATIONS) {
                                continuations++
                                ceiling = (ceiling * 2).coerceAtMost(MAX_CONTINUATION_CEILING)
                                val written = _messages.value
                                    .firstOrNull { it.id == assistantForRound }
                                    ?.content.orEmpty()
                                val tail = written.takeLast(CONTINUATION_TAIL_CHARS)
                                continuationNudge = buildString {
                                    append("\n\n")
                                    append("ردك اللي فات اتقطع عند حد أقصى لطول المخرجات.")
                                    if (tail.isNotBlank()) {
                                        append(" ده آخر اللي كتبته:\n")
                                        append(tail)
                                    }
                                    append("\nكمّل من بعده بالظبط، من غير مقدمة ولا إعادة للي كتبته، ")
                                    append("وبأقصر طريق يوصل للنتيجة المطلوبة.")
                                }
                                _status.value = ChatStatus.Thinking(key.label)
                                continue
                            }
                            if (toolUses.isEmpty() || closing) {
                                updateMessage(assistantForRound) { it.copy(streaming = false, error = notice) }
                                _status.value = ChatStatus.Failed(notice)
                                return
                            }
                            updateMessage(assistantForRound) { it.copy(error = notice) }
                        }

                        if (toolUses.isEmpty() || closing) {
                            val finished = _messages.value.firstOrNull { it.id == assistantForRound }
                            val answer = finished?.content.orEmpty()
                            val thinking = finished?.thinking.orEmpty()
                            // A reasoning reply that ran out of room inside its thinking comes back
                            // with no answer at all, and a blank bubble reads as a broken app. The
                            // two ways out are both said plainly: the thinking itself, or a line
                            // naming what happened.
                            if (answer.isBlank() && truncated == null) {
                                val note = if (closing) {
                                    // The closing call had nothing to say either, so the app says
                                    // what the turn produced instead of leaving a status line.
                                    closeOutText(
                                        _progress.value.stoppedBy.ifBlank { "الدور وقف" },
                                        turnStarted
                                    )
                                } else if (thinking.isNotBlank()) {
                                    "الموديل خلّص ميزانية الرد وهو لسه بيفكر، فمفيش إجابة نهائية. " +
                                        "التفكير كامل تحت، أو جرّب تاني بميزانية أكبر."
                                } else {
                                    "الرد رجع فاضي من المزوّد. جرّب تاني، ولو اتكرر بص على إعدادات المفتاح والموديل."
                                }
                                updateMessage(assistantForRound) { it.copy(content = note) }
                            }
                            val promptChars = history.sumOf { it.content.length + it.toolCalls.sumOf { call -> call.argumentsJson.length } }
                            // The provider's own count when the stream carried one, and only the
                            // character estimate when it did not.
                            val inTokens = realUsage?.promptTokens ?: (promptChars / 4.0).toInt()
                            val outTokens = realUsage?.completionTokens
                                ?: ((answer.length + thinking.length) / 4.0).toInt()
                            val cost = key.estimateCost(inTokens, outTokens)
                            val thoughtFor = if (thinkingFrom > 0L) {
                                (System.currentTimeMillis() - thinkingFrom).coerceAtLeast(0L)
                            } else 0L
                            updateMessage(assistantForRound) {
                                it.copy(
                                    streaming = false,
                                    servedBy = key.label,
                                    inputTokens = inTokens,
                                    outputTokens = outTokens,
                                    costUsd = cost,
                                    thinkingMs = thoughtFor
                                )
                            }
                            settings.recordSpend(cost)
                            settings.markKeyHealth(key.id, "ok")
                            _status.value = ChatStatus.Idle
                            Timings.mark("turn:end", key.label)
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
                            Timings.mark("tool:start", use.name)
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
                            val run = runTool(use, offeredTools, turnShape)
                            Timings.mark("tool:end", use.name)
                            if (generation != stopGeneration) return
                            val result = run.result
                            // Every producer stamps its file with the id of the call that wrote
                            // it, so nothing here has to guess which file belongs to which turn.
                            opening?.let { (_, step) ->
                                _progress.value = _progress.value.copy(
                                    steps = TurnSteps.finish(
                                        _progress.value.steps,
                                        step.id,
                                        !result.isError,
                                        result.text,
                                        clock()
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
                            val repeat = repeatGuard.record(
                                use.name,
                                use.argumentsJson,
                                result.isError
                            )
                            if (repeat is RepeatGuard.Decision.Warn) {
                                // Said in the turn as well as in the result: the person watching
                                // sees the app notice, and the model reads what to change.
                                val noticed = TurnSteps.begin(
                                    _progress.value.steps,
                                    "نفس النداء فشل تاني — بغيّر اللي فشل",
                                    clock()
                                )
                                _progress.value = _progress.value.copy(
                                    steps = TurnSteps.finish(
                                        noticed.first,
                                        noticed.second.id,
                                        true,
                                        "",
                                        clock()
                                    )
                                )
                            }
                            if (repeat is RepeatGuard.Decision.Stop) {
                                closing = true
                                noteStop("وقفت: نفس النداء فشل ${repeat.times} مرات")
                            }
                            setMessages(
                                _messages.value + ChatMessage(
                                    role = ChatMessage.Role.TOOL,
                                    content = if (repeat is RepeatGuard.Decision.Warn ||
                                        repeat is RepeatGuard.Decision.Stop
                                    ) result.text + "\n\n" + RepeatGuard.NOTE else result.text,
                                    toolCallId = use.callId,
                                    at = System.currentTimeMillis()
                                )
                            )
                        }

                        round += 1
                        _progress.value = _progress.value.copy(rounds = round)

                        // The turn keeps one thinking block, not one per round: what the model
                        // thought before the first tool call belongs to the same turn as what it
                        // thought after it, and a stack of blocks under each other is what the
                        // screen showed instead.
                        val carried = _messages.value.firstOrNull { it.id == assistantForRound }
                            ?.let { it.thinking to it.thinkingMs }
                            ?: ("" to 0L)
                        val carriedFrom = if (carried.second > 0L) {
                            System.currentTimeMillis() - carried.second
                        } else thinkingFrom
                        assistantForRound = java.util.UUID.randomUUID().toString()
                        setMessages(
                            _messages.value.map { if (it.thinking.isEmpty()) it else it.copy(thinking = "", thinkingMs = 0L) } +
                                ChatMessage(
                                    id = assistantForRound,
                                    role = ChatMessage.Role.ASSISTANT,
                                    content = "",
                                    streaming = true,
                                    at = System.currentTimeMillis(),
                                    thinking = carried.first,
                                    thinkingMs = if (carriedFrom > 0L) System.currentTimeMillis() - carriedFrom else 0L
                                )
                        )
                        thinkingFrom = carriedFrom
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

                    updateMessage(assistantForRound) {
                        it.copy(
                            streaming = false,
                            error = reason,
                            // A closing call that failed still owes the person what was produced.
                            content = if (closing && it.content.isBlank()) {
                                closeOutText(_progress.value.stoppedBy.ifBlank { "الدور وقف" }, turnStarted)
                            } else {
                                it.content
                            }
                        )
                    }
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
                    updateMessage(assistantForRound) {
                        it.copy(
                            streaming = false,
                            error = message,
                            content = if (closing && it.content.isBlank()) {
                                closeOutText(_progress.value.stoppedBy.ifBlank { "الدور وقف" }, turnStarted)
                            } else {
                                it.content
                            }
                        )
                    }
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
    internal fun forWire(messages: List<ChatMessage>): List<ChatMessage> = WireHistory.forWire(messages)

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
    private fun scaleTool(
        tool: String,
        argumentsJson: String,
        callId: String = "",
        turnShape: TurnShape = TurnShape()
    ): McpToolResult {
        val answer = ScaleTools.run(
            tool = tool,
            argumentsJson = argumentsJson,
            lookup = { name -> sourceFile(name) },
            artifacts = { name, written, mime -> saveWritten(name, written, mime, callId) },
            // write_query is the route for large results, so it is measured like every other
            // route: the file it wrote is read back and held to the skill's shape and population
            // before it is stored. A CSV is measured as the single table it is.
            gate = { written, format ->
                val contract = WorkpaperContracts.of(_selected.value?.name)
                val sources = SourceCounts.forSkill(_selected.value?.name, fileRecords.all())
                if (format == "csv") {
                    WorkpaperFileGate.problemsCsv(
                        contract, written, sources, turnShape.declared, turnShape.allowCsv
                    )
                } else {
                    WorkpaperFileGate.problems(contract, written, sources, turnShape.declared)
                }
            }
        )
        return McpToolResult(answer.text, answer.isError)
    }

    /**
     * A file the tools can read, found the way the reconciliation tool finds one: by name.
     *
     * Two places, because the work has two: the files the user brought in, and the files the app
     * itself produced. A script that writes `outputs/statement_sep.csv` and then cannot read it
     * back leaves the model with no way to check its own work - on the fcceda0 run read_rows
     * refused exactly that, because a file a script wrote was not in the user's file list. The
     * name the model uses is the one the script wrote, often with the run folder in front of it,
     * so the base name is matched too.
     */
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
        match?.storagePath?.let { path ->
            val file = File(path)
            if (file.isFile) return SourceFile(match.originalName, file)
        }
        val base = wanted.substringAfterLast('/').substringAfterLast('\\')
        // This conversation's own outputs only: a file of the same name from another chat is not
        // the file this turn wrote, and reading the wrong one would be worse than refusing.
        val mine = artifacts.artifacts.value.filter { it.conversationId == _currentId.value }
        val produced = mine.firstOrNull { it.name.equals(wanted, ignoreCase = true) }
            ?: mine.firstOrNull { it.name.equals(base, ignoreCase = true) }
            ?: mine.filter { it.name.contains(base, ignoreCase = true) }.singleOrNull()
            ?: return null
        val written = artifacts.fileFor(produced) ?: return null
        if (!written.isFile) return null
        return SourceFile(produced.name, written)
    }

    /** A file a tool wrote is moved into the artifacts folder, not read into memory to get there. */
    private fun saveWritten(name: String, written: File, mime: String, callId: String = ""): String {
        val extension = if (mime == "text/csv") "csv" else "xlsx"
        // The reconciliation workbook is written here, in Kotlin, and it is the one that carries
        // formulas and Arabic labels: it gets the same last hand a Python-written workbook gets.
        if (extension == "xlsx") WorkbookPolish.polish(written, appContext)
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
        return artifact?.name.orEmpty()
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

    /**
     * One agent, run away from the conversation and answered in one result.
     *
     * The nested request carries the agent's own file and the caller's request and nothing else:
     * no conversation, no attachments it was not given, and no tools. It is one tool call in the
     * turn that asked for it, so the round cap and the turn deadline already bound it; an agent
     * cannot start another agent, which is what keeps the cost of one turn knowable.
     */
    private suspend fun runAgent(argumentsJson: String): McpToolResult {
        val parsed = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(argumentsJson).jsonObject
        }.getOrNull() ?: return McpToolResult("run_agent needs an agent name and a request.", true)
        val wanted = parsed["agent"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val request = parsed["request"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (wanted.isEmpty() || request.isEmpty()) {
            return McpToolResult("run_agent needs both an agent name and a request.", true)
        }
        val (record, agent) = pluginAgents.find(wanted) ?: return McpToolResult(
            "No agent called \"$wanted\" is installed. The agents there are: " +
                pluginAgents.names().joinToString(", ") { it.first } + ".",
            true
        )
        val body = pluginAgents.body(record.id, agent.entryPath)
            ?: return McpToolResult("The agent \"${agent.name}\" could not be read.", true)
        val key = orderedKeys().firstOrNull()
            ?: return McpToolResult("No key is set up, so the agent could not run.", true)

        val systemPrompt = "## Agent: ${agent.name}\n$body"
        val answer = StringBuilder()
        client.stream(
            key,
            systemPrompt,
            listOf(ChatMessage(role = ChatMessage.Role.USER, content = request)),
            emptyMap(),
            agent.model.takeIf { it.isNotBlank() }
        ).collect { event ->
            if (event is StreamEvent.Delta) answer.append(event.text)
        }
        val text = answer.toString().trim()
        val missing = agent.tools.filter { it.isNotBlank() }
        val note = if (missing.isEmpty()) "" else
            "\n\n(الأدوات اللي الوكيل طلبها ومش موجودة جوه التطبيق: ${missing.joinToString("، ")})"
        return if (text.isEmpty()) {
            McpToolResult("The agent \"${agent.name}\" returned nothing.$note", true)
        } else {
            McpToolResult(text + note, false)
        }
    }

    private suspend fun runTool(
        use: StreamEvent.ToolUse,
        tools: Map<String, List<McpTool>>,
        turnShape: TurnShape = TurnShape()
    ): ToolRun {
        val call = ToolBridge.parseCall(use.name, use.argumentsJson)
            ?: return ToolRun(McpToolResult("Unknown tool ${use.name}.", true), ToolDecision.UNKNOWN)

        val key = ToolBridge.qualified(call.server, call.tool)
        val policy = settings.settings.value.toolPolicies[key]
        if (policy == "block") {
            // The policy refused it before the model was ever offered it. Nothing ran, and the row
            // says blocked, not allow: the call is in the transcript and never reached a server.
            // This stays first: a tool the user blocked is not put to them as a question.
            return ToolRun(
                McpToolResult("The user blocked ${call.tool}.", true),
                ToolDecision.BLOCKED
            )
        }
        val tool = tools.entries
            .firstOrNull { ToolBridge.normalize(it.key) == call.server }
            ?.value?.firstOrNull { it.name == call.tool }

        // A skill that declares its tools limits the call, not only the menu. The offer above
        // already hides everything the skill did not name; without this gate a name the model
        // invented, or one it carried over from an earlier round, ran anyway. This gate reads the
        // declaration and nothing else: «السماح للكل» does not widen a skill's own contract, so the
        // switch cannot turn a declared limit into decoration.
        val skill = _selected.value
        val scope = skillPolicy(skill)?.allowedTools.orEmpty()
        if (scope.isNotEmpty() && !inScope(scope, call, key)) {
            return ToolRun(
                McpToolResult(
                    "${call.tool} is not one of ${skill?.name}'s tools. " +
                        "Allowed: ${scope.joinToString(", ")}. Nothing ran.",
                    true
                ),
                ToolDecision.OUT_OF_SCOPE
            )
        }

        // An app tool that does not exist is refused outright: the list is rebuilt every turn, so a
        // name from an older turn is not a call to run. A connector tool missing from the map is a
        // different case - its listing may have timed out - and keeps the behaviour below.
        if (tool == null && call.server == SkillFiles.SERVER) {
            return ToolRun(
                McpToolResult("${call.tool} is not an app tool. Nothing ran.", true),
                ToolDecision.UNKNOWN
            )
        }

        // Permission, the last gate and the only one that can hold the turn open.
        val needsAsk = tool == null || ToolBridge.needsApproval(tool, policy)
        if (!needsAsk) {
            // Past this line the call runs. What the row records is the decision that let it, taken
            // here rather than inferred from the answer that comes back.
            return ToolRun(runDecided(call, use.callId, turnShape), ToolDecision.ALLOWED)
        }
        if (settings.settings.value.allowAllTools) {
            // The switch is why it ran, and the row says so: a reader can tell a call that needed
            // nothing from one that ran because «السماح للكل» is on.
            return ToolRun(runDecided(call, use.callId, turnShape), ToolDecision.ALLOWED_BY_SETTING)
        }
        return when (val answer = askForApproval(use, call, tool, key)) {
            ToolDecision.APPROVED ->
                ToolRun(runDecided(call, use.callId, turnShape), ToolDecision.APPROVED)
            else -> ToolRun(
                McpToolResult(
                    when (answer) {
                        ToolDecision.DECLINED -> "${call.tool} did not run: you denied it."
                        else -> "${call.tool} did not run: the approval timed out."
                    },
                    true
                ),
                answer
            )
        }
    }

    /**
     * The card, opened and waited for.
     *
     * The surface was built and never called: nothing ever assigned [approvalGate], so a yes or a no
     * had nowhere to go and [resolveApproval] completed a gate that was always null. One card at a
     * time: a second call that arrives while one is open is refused rather than taking the first
     * card's answer. The timeout is the one the field always carried and nobody read, so a turn does
     * not wait forever on someone who left the phone.
     */
    private suspend fun askForApproval(
        use: StreamEvent.ToolUse,
        call: ToolBridge.ToolCall,
        tool: McpTool?,
        policyKey: String
    ): ToolDecision {
        if (approvalGate != null) return ToolDecision.DECLINED
        val gate = kotlinx.coroutines.CompletableDeferred<Boolean>()
        approvalGate = gate
        _approval.value = ToolApproval(
            id = use.callId,
            server = call.server,
            tool = call.tool,
            argumentsJson = use.argumentsJson,
            policyKey = policyKey,
            changeNote = ToolBridge.changeNote(tool),
            // Code execution is the one call where a summary is not enough: the card shows the
            // script, so the yes is given to the code that will actually run.
            code = if (call.tool == PythonTool.TOOL) ApprovalPreview.code(use.argumentsJson) else ""
        )
        return try {
            when (kotlinx.coroutines.withTimeoutOrNull(approvalTimeoutMs) { gate.await() }) {
                true -> ToolDecision.APPROVED
                false -> ToolDecision.DECLINED
                null -> ToolDecision.NO_ANSWER
            }
        } finally {
            // Every path takes the card down: yes, no, timeout, stop. A card left up on a turn that
            // has ended is a question nobody can answer.
            approvalGate = null
            _approval.value = null
        }
    }

    /** Whether a call is inside the tools a skill declared, by bare name or by qualified name. */
    private fun inScope(scope: List<String>, call: ToolBridge.ToolCall, key: String): Boolean {
        val wanted = scope.map { it.trim().lowercase() }.toSet()
        return call.tool.lowercase() in wanted || key.lowercase() in wanted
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
    private suspend fun runDecided(
        call: ToolBridge.ToolCall,
        callId: String = "",
        turnShape: TurnShape = TurnShape()
    ): McpToolResult {

        // A skill's own reference file is local data, so it is read here instead of over MCP.
        if (call.server == SkillFiles.SERVER) {
            // The plan is the model's own task list: it is applied to the panel and answered in
            // words, and it never reaches the network.
            if (call.tool == ForkedSkill.TOOL) {
                return runForkedSkill(call.arguments.toString())
            }
            if (call.tool == ExtensionAgents.TOOL) {
                return runAgent(call.arguments.toString())
            }
            if (call.tool == AddOnSkills.TOOL) {
                val name = runCatching {
                    call.arguments["name"]?.jsonPrimitive?.contentOrNull
                }.getOrNull()
                if (name.isNullOrBlank()) {
                    return McpToolResult("read_addon_skill needs the skill's name.", true)
                }
                val body = AddOnSkills.body(addOns, name)
                    ?: return McpToolResult(
                        "مفيش مهارة إضافة بالاسم ده. الأسماء المتاحة: " +
                            AddOnSkills.names(addOns).joinToString("، "),
                        true
                    )
                return McpToolResult("## Skill: ${name.trim()}\n$body", false)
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
                        ArtifactWriter.run(
                            artifacts,
                            conversationId,
                            call.arguments.toString(),
                            callId,
                            // The skill in play decides what the workbook has to contain: a
                            // measured shape, refused rather than tidied when the body falls short.
                            contract = WorkpaperContracts.of(_selected.value?.name),
                            declared = turnShape.declared,
                            // Where the source is in hand the population is counted here rather
                            // than trusted from the body: a workbook that covers a tenth of the
                            // rows and still adds up is the failure that costs the user most,
                            // because it looks finished.
                            sources = SourceCounts.forSkill(
                                _selected.value?.name,
                                fileRecords.all()
                            ),
                            // The format permission, on the route the model actually uses.
                            allowCsv = turnShape.allowCsv
                        )
                    } else {
                        ReconcileTool.run(
                            files = fileRecords,
                            argumentsJson = call.arguments.toString(),
                            artifacts = artifacts,
                            conversationId = conversationId,
                            callId = callId,
                            // The fourth route that writes a file takes the turn's shape too.
                            turnShape = turnShape
                        )
                    }
                }
            }
            if (call.tool == SearchFilesTool.TOOL) {
                val workspace = fileWorkspace
                    ?: return McpToolResult("The file index is not available in this build.", true)
                val ask = SearchFilesTool.ask(call.arguments.toString())
                    ?: return McpToolResult(
                        "search_files needs a query string, for example " +
                            "{\"query\":\"bank statement September\"}.",
                        true
                    )
                val hits = workspace.search(ask.query)
                return SearchFilesTool.answer(
                    ask = ask,
                    hits = hits,
                    content = { fileId -> workspace.content(fileId) },
                    waiting = workspace.status.value.waiting,
                    broken = workspace.status.value.broken
                )
            }
            if (ScaleTools.handles(call.tool)) {
                return scaleTool(call.tool, call.arguments.toString(), callId, turnShape)
            }
            // Code execution runs on the phone, in the conversation's own run folder: the files
            // are mounted, the output is capped, and what the script writes lands in Files.
            if (call.tool == MemoryTools.REMEMBER) {
                val text = runCatching {
                    call.arguments["text"]?.jsonPrimitive?.contentOrNull
                }.getOrNull().orEmpty()
                val scope = runCatching {
                    call.arguments["scope"]?.jsonPrimitive?.contentOrNull
                }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: _currentId.value ?: MemoryStore.EVERYWHERE
                val note = memory.remember(text, scope = scope, source = "model")
                    ?: return McpToolResult("مفيش حاجة تتخزن: النص فاضي.", true)
                return McpToolResult("محفوظ: ${note.text}", false)
            }
            if (call.tool == MemoryTools.FORGET) {
                val key = runCatching {
                    call.arguments["id"]?.jsonPrimitive?.contentOrNull
                }.getOrNull().orEmpty()
                val gone = memory.forget(key)
                return McpToolResult(
                    if (gone) "اتشال من الذاكرة." else "مفيش سطر بالوصف ده في الذاكرة.",
                    !gone
                )
            }
            if (call.tool == SkillScripts.TOOL) {
                return SkillScripts.run(
                    root = File(appContext.filesDir, "skills"),
                    argumentsJson = call.arguments.toString(),
                    runner = codeRunner
                )
            }
            if (call.tool == WebSearch.TOOL) {
                val query = runCatching {
                    (call.arguments as? kotlinx.serialization.json.JsonObject)
                        ?.get("query")?.jsonPrimitive?.content
                }.getOrNull().orEmpty()
                if (query.isBlank()) return McpToolResult("web_search needs a query.", true)
                val live = settings.settings.value
                val answer = WebSearch.search(query, live.searchProvider, live.searchKey)
                    ?: return McpToolResult(WebSearch.NOTHING_ANSWERED, true)
                // The first pages are read too: a snippet is a claim about a page, and the page is
                // what the answer gets checked against.
                val pages = answer.hits.take(WebSearch.PAGES_READ).mapNotNull { hit ->
                    WebSearch.fetchPage(hit.url)?.let { hit.url to it }
                }
                return McpToolResult(WebSearch.report(answer, pages), false)
            }
            if (call.tool == WebSearch.READ_TOOL) {
                val url = runCatching {
                    (call.arguments as? kotlinx.serialization.json.JsonObject)
                        ?.get("url")?.jsonPrimitive?.content
                }.getOrNull().orEmpty()
                if (url.isBlank()) return McpToolResult("read_page needs a url.", true)
                val text = WebSearch.readPage(url)
                    ?: return McpToolResult(
                        "مش قادر أفتح الصفحة دي: $url — يا إما مش متاحة، أو مش صفحة نص. " +
                            "جرّب رابط تاني من نتايج البحث.",
                        true
                    )
                return McpToolResult("read from $url:\n$text", false)
            }
            if (call.tool == PythonTool.TOOL) {
                return PythonTool.runOffThread(
                    // Only this conversation's files. The tool used to mount every file in the
                    // app - every project, every other chat - into inputs/, so a script asked for
                    // one statement could open anything the user had ever added.
                    files = filesForConversation(_messages.value, fileRecords.all()),
                    artifacts = artifacts,
                    conversationId = _currentId.value,
                    argumentsJson = call.arguments.toString(),
                    runner = codeRunner,
                    root = File(appContext.filesDir, "python"),
                    // A script writing the workbook is still a workbook: the same gate inspects
                    // the file it produced, so the shape cannot be walked around by using Python.
                    contract = WorkpaperContracts.of(_selected.value?.name),
                    sources = SourceCounts.forSkill(_selected.value?.name, fileRecords.all()),
                    declared = turnShape.declared,
                    allowCsv = turnShape.allowCsv
                )
            }
            if (call.tool == SkillFiles.TOOL) {
                val result = skills.readSkillFileTool(call.tool, call.arguments.toString())
                // Reading a skill's SKILL.md is the model choosing that skill. The app shows it in
                // the chip, the way the user's own pick is shown, and a skill the user picked
                // himself is never replaced by it.
                if (!result.isError) {
                    runCatching { noteSkillRead(call.arguments.toString()) }
                }
                return result
            }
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
        val parts = mutableListOf(base, UNTRUSTED_CONTENT_RULE, RESEARCH_RULE)

        val projectId = _conversations.value.firstOrNull { it.id == _currentId.value }?.projectId
        projects.find(projectId)?.let { project ->
            if (project.instructions.isNotBlank()) {
                parts += "## Project: ${project.name}\n${project.instructions}"
            }
        }

        // What the user asked the app to keep, put back in front of the model before the request.
        // A chat's own notes and the ones that follow him everywhere, and nothing else.
        memory.promptBlock(_currentId.value ?: MemoryStore.EVERYWHERE)
            .takeIf { it.isNotBlank() }?.let { parts += it }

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
        // The shape its workbook has to have, said before the model writes rather than after it is
        // refused: a workpaper costs a lot of output tokens to send twice. Outside the block above
        // because naming the skill in the message is the commonest way to load it, and that path
        // would otherwise leave the model writing without the shape.
        WorkpaperContracts.of(selectedSkill?.name)?.let { parts += it.brief() }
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

    /**
     * The app's own last line when the model could not give one.
     *
     * Only what the app knows for certain: why the turn stopped, the files this turn wrote into
     * this conversation, and how many steps ran. See [TurnCloseout].
     */
    private fun closeOutText(reason: String, since: Long): String {
        val conversationId = _currentId.value
        val written = artifacts.artifacts.value
            .filter { it.createdAt >= since && it.conversationId == conversationId }
            .map { it.name }
        return TurnCloseout.text(reason, written, _progress.value.steps.size)
    }

    /** Settles the panel: no step keeps a spinner once the turn is over. */
    private fun settle(note: String = "") {
        // Whatever ended the turn, the phone stops being held: a service left behind would keep a
        // notification up for work that is already finished.
        TurnKeepAlive.stop(appContext)
        val current = _progress.value
        if (!current.running) return
        val now = clock()
        val stopped = if (note.isBlank()) current.stoppedBy else note
        val settled = current.copy(
            running = false,
            endedAt = now,
            stoppedBy = stopped,
            steps = current.steps.map { step ->
                if (step.status == StepStatus.RUNNING) {
                    step.copy(status = StepStatus.DONE, endedAt = now)
                } else {
                    step
                }
            }
        )
        _progress.value = settled.copy(summary = TurnSteps.summary(settled, now))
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

    /**
     * Internal, not private: the limits that decide how long a turn may work are asserted by the
     * tests, and a number nobody can assert on is a number that drifts.
     */
    internal companion object {
        /**
         * How many times the model may be asked in one turn.
         *
         * It was six, and a real reconciliation does not fit in six: the run this loop was measured
         * against took twelve command executions. The number is a guard against a model that loops
         * forever, not a guess at how much work a job needs, so it is high enough for the work and
         * the honest end of it is visible: reaching the ceiling asks the model to close out.
         *
         * It was forty, and the measured reconciliation used all forty and was still working when
         * it ran out: the workbook was complete and the answer was cut to a line. A tool-heavy job
         * legitimately needs more than that, so the ceiling is eighty, and at
         * [TOOL_ROUND_NUDGE_AT] the model is told to start writing its output with what it has
         * instead of discovering the ceiling at the end.
         */
        const val MAX_TOOL_ROUNDS = 80

        /**
         * The round at which the model is asked to begin its output.
         *
         * Three quarters of the way through: early enough that the file gets written, late enough
         * that it is not cutting its own research short.
         */
        const val TOOL_ROUND_NUDGE_AT = 60

        /**
         * How many times a reply cut by the output ceiling is carried on before the person is told.
         *
         * A reasoning model spends the same budget on its thinking before it writes a word, so a
         * cut reply is often a budget that was too small rather than a model that cannot finish.
         * Twice is enough to tell those apart, and after that the notice is the honest answer.
         */
        const val MAX_CONTINUATIONS = 2

        /** What a continued round may ask for: double the last ceiling, never past this. */
        const val MAX_CONTINUATION_CEILING = 32_768

        /** How much of the cut reply is shown back to the model when it is asked to carry on. */
        const val CONTINUATION_TAIL_CHARS = 4_000

        /** How often a running turn's draft reaches the journal. */
        const val DRAFT_SAVE_MS = 2_000L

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
        /**
         * What the model is told when no skill was picked for the turn.
         *
         * The point is that the absence is stated: a turn with no skill in play must not read as a
         * turn with one, and if the request plainly wants a skill the model should name the one it
         * would use and ask rather than silently answering as a plain chat.
         */
        const val NO_SKILL_RULE =
            "No skill was selected for this turn, so no skill's rules, tools or workbook shape are " +
                "in play. If the request is for one of the installed skills, say which one you " +
                "would use and ask before doing the work; do not produce a skill's deliverable " +
                "without one."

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
