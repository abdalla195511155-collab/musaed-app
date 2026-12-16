package dev.musaed.app.ui.chat

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.musaed.app.data.AddOnKind
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.AppSettings
import dev.musaed.app.data.Attachment
import dev.musaed.app.data.AttachmentKind
import dev.musaed.app.data.AttachmentReader
import dev.musaed.app.data.scale.Limits
import dev.musaed.app.data.FileIngestor
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.ChatStatus
import dev.musaed.app.data.Conversation
import dev.musaed.app.data.DamageReport
import dev.musaed.app.data.ArtifactKind
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.Project
import dev.musaed.app.data.ProjectStore
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.Skill
import dev.musaed.app.data.SkillsRepository
import dev.musaed.app.data.ToolApproval
import dev.musaed.app.data.TurnProgress
import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.data.composer.SkillSelection
import dev.musaed.app.data.extensions.ExtensionSkills
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ChatViewModel(
    private val chat: ChatRepository,
    private val store: SettingsStore,
    private val skillsRepository: SkillsRepository,
    private val addOns: AddOnStore,
    private val projectStore: ProjectStore,
    private val artifactStore: ArtifactStore,
    /**
     * Where a picked file goes: the same ingestor the Files screen uses, so a file attached in the
     * chat is a record the tools can find by name, not only text in this one message.
     */
    private val ingestor: FileIngestor,
    /** Skills an imported plugin brought, so the `/` menu offers them too. */
    private val pluginSkills: ExtensionSkills = ExtensionSkills()
) : ViewModel() {

    val messages = chat.messages
    /** Files the assistant has written, so a turn can show the ones it actually produced. */
    val artifacts: StateFlow<List<dev.musaed.app.data.Artifact>> = artifactStore.artifacts

    /** The file behind an artifact, when it is still on disk. */
    fun fileFor(artifact: dev.musaed.app.data.Artifact): java.io.File? = artifactStore.fileFor(artifact)
    val status: StateFlow<ChatStatus> = chat.status
    val conversations: StateFlow<List<Conversation>> = chat.conversations
    val currentId: StateFlow<String> = chat.currentId
    val settings: StateFlow<AppSettings> = store.settings
    val addOnsFlow = addOns.addOns
    val approval: StateFlow<ToolApproval?> = chat.approval
    /** The steps of the turn in flight, drawn above the composer. */
    val progress: StateFlow<TurnProgress> = chat.progress

    /** A conversations file that could not be read, and the same for projects. Shown in the chat. */
    val conversationsDamaged: StateFlow<DamageReport?> = chat.damaged
    val projectsDamaged: StateFlow<DamageReport?> = projectStore.damaged

    fun dismissConversationsDamage() = chat.dismissDamage()

    fun dismissProjectsDamage() = projectStore.dismissDamage()
    val projects: StateFlow<List<Project>> = projectStore.projects
    val selectedSkill: StateFlow<SelectedSkill?> = chat.selectedSkill
    val composerInsertion: StateFlow<String?> = chat.composerInsertion

    private val _input = MutableStateFlow("")
    val input: StateFlow<String> = _input.asStateFlow()

    private val _pending = MutableStateFlow<List<Attachment>>(emptyList())
    val pending: StateFlow<List<Attachment>> = _pending.asStateFlow()

    private val _readingFiles = MutableStateFlow(false)
    val readingFiles: StateFlow<Boolean> = _readingFiles.asStateFlow()

    fun onInputChange(value: String) {
        _input.value = value
    }

    /**
     * Brings every picked file in twice over, from one read: a record in the app's files, which is
     * what `reconcile_files` and `run_python` look a file up by, and an attachment for this
     * message, which is what the model reads. The bytes are stored once and both sides read that
     * copy, so the model and the tools are never looking at different versions of the same file.
     *
     * A file that cannot be opened still gets a record, so the Files screen can say which one
     * failed and why, and an UNREADABLE attachment, so the message says it too.
     */
    fun attach(context: Context, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _readingFiles.value = true
            // A picker URI can stop being readable between the tap and the read (permission
            // revoked, provider gone). That must not take the app down mid-sentence.
            val read = withContext(Dispatchers.IO) {
                uris.map { uri ->
                    runCatching {
                        AttachmentReader.from(
                            ingestor.ingest(
                                context.applicationContext,
                                uri,
                                // What the phone will store, not what one request can carry: a
                                // 60 MB ledger cannot go into a message as text, but the tools can
                                // read it from disk, so it is kept and described, not refused.
                                maxBytes = Limits.INTAKE_BYTES
                            )
                        )
                    }.getOrElse { error ->
                        Attachment(
                            name = "file",
                            mime = "application/octet-stream",
                            sizeBytes = 0,
                            kind = AttachmentKind.UNREADABLE,
                            note = error.message ?: "could not open this file"
                        )
                    }
                }
            }
            _pending.value = _pending.value + read
            _readingFiles.value = false
        }
    }

    fun setProject(projectId: String?) = chat.setProject(projectId)

    /**
     * Attaches files the app already holds, by record instead of by picker URI.
     *
     * This is the Files screen's set arriving in the chat: the bytes are already in the content
     * store, so nothing is copied again and the tools that look a file up by name find the same
     * record they always did. A file that cannot be read still arrives as an unreadable chip, so
     * the message says which one it was rather than sending a set one file short.
     */
    fun attachRecords(records: List<FileRecord>) {
        if (records.isEmpty()) return
        viewModelScope.launch {
            _readingFiles.value = true
            val read = withContext(Dispatchers.IO) {
                records.map { record ->
                    runCatching { AttachmentReader.from(record) }.getOrElse { error ->
                        Attachment(
                            name = record.originalName.ifBlank { "file" },
                            mime = record.mime,
                            sizeBytes = record.sizeBytes,
                            kind = AttachmentKind.UNREADABLE,
                            note = error.message ?: "could not open this file"
                        )
                    }
                }
            }
            _pending.value = _pending.value + read
            _readingFiles.value = false
        }
    }

    /**
     * Set when a screen elsewhere sent files here to be used with a skill. The chat opens its
     * skill sheet on it and clears it, so the sheet is shown once and not on every recomposition.
     */
    private val _skillPickerRequested = MutableStateFlow(false)
    val skillPickerRequested: StateFlow<Boolean> = _skillPickerRequested.asStateFlow()

    fun requestSkillPicker() {
        _skillPickerRequested.value = true
    }

    fun skillPickerShown() {
        _skillPickerRequested.value = false
    }

    fun removePending(id: String) {
        _pending.value = _pending.value.filterNot { it.id == id }
    }

    fun send() {
        val text = _input.value
        val attachments = _pending.value
        if (text.isBlank() && attachments.isEmpty()) return
        // A `/name` that matches nothing is said plainly, and the message stays where it is so it
        // can be fixed instead of being sent as if the slash were ordinary text.
        chat.skillTokenProblem(text)?.let { problem ->
            chat.reportStatus(problem)
            return
        }
        _input.value = ""
        _pending.value = emptyList()
        viewModelScope.launch { chat.send(text, attachments) }
    }

    fun stop() = chat.stop()

    /** How hard the model thinks: "", "low", "medium" or "high". */
    fun setReasoningEffort(effort: String) = chat.setReasoningEffort(effort)

    /** Runs the last question again, replacing the answer it got. */
    fun regenerate() {
        viewModelScope.launch { chat.regenerate() }
    }

    fun verifyWithAnotherKey(messageId: String) {
        viewModelScope.launch { chat.verifyWithAnotherKey(messageId) }
    }

    /** Saves an image the user attached as an artifact, so it stays in the library too. */
    fun saveAttachment(attachment: Attachment) {
        val bytes = runCatching { android.util.Base64.decode(attachment.imageBase64, android.util.Base64.DEFAULT) }
            .getOrNull() ?: return
        artifactStore.saveBytes(
            name = attachment.name,
            kind = ArtifactKind.IMAGE,
            mime = attachment.mime,
            bytes = bytes,
            conversationId = currentId.value
        )
    }

    /** Saves a code block from an answer as an artifact, so it survives the conversation. */
    fun saveArtifact(language: String, code: String) {
        val ext = when (language.lowercase()) {
            "kotlin", "kt" -> "kt"
            "python", "py" -> "py"
            "javascript", "js" -> "js"
            "typescript", "ts" -> "ts"
            "json" -> "json"
            "html" -> "html"
            "css" -> "css"
            "sql" -> "sql"
            "bash", "sh", "shell" -> "sh"
            "xml" -> "xml"
            "yaml", "yml" -> "yml"
            else -> "txt"
        }
        val stamp = java.text.SimpleDateFormat("HHmmss", java.util.Locale.US).format(java.util.Date())
        artifactStore.save(
            name = "code-$stamp.$ext",
            kind = ArtifactKind.CODE,
            content = code,
            language = language,
            mime = "text/plain",
            conversationId = currentId.value
        )
    }

    fun resolveApproval(allow: Boolean, always: Boolean = false) = chat.resolveApproval(allow, always)

    // ---- the skill in play ---------------------------------------------------------------

    /** True when the picked skill can still be read, so the composer never claims more than it has. */
    fun skillAvailable(skill: SelectedSkill?): Boolean =
        skill != null && !chat.skillBody(skill).isNullOrBlank()

    /**
     * Clears the conversation's skill. If the composer still starts with its token, the token
     * goes too: leaving it there would put the same skill straight back on the next send.
     */
    fun clearSkill() {
        val current = chat.selectedSkill.value ?: return
        chat.selectSkill(null)
        val token = "/" + SkillSelection.token(current.name)
        val text = _input.value
        val trimmed = text.trimStart()
        if (trimmed.startsWith(token)) {
            _input.value = trimmed.removePrefix(token).trimStart()
        }
    }

    /**
     * What the composer should say about a `/token` in the text, or null when there is none.
     *
     * The same rules the send path uses, so the line under the field cannot promise a skill the
     * send would refuse, or hide a name that matches more than one installed skill.
     */
    fun skillTokenStatus(text: String): ComposerSkillStatus? {
        val token = dev.musaed.app.data.SkillMention.find(text, chat.skillTokens()).second ?: return null
        chat.skillTokenProblem(text)?.let { problem ->
            return ComposerSkillStatus(token = token, name = token, available = false, note = problem)
        }
        val picked = chat.selectedSkill.value?.takeIf { SkillSelection.matches(it.name, token) }
        val name = picked?.name ?: chat.candidatesForToken(token).firstOrNull()?.name ?: token
        return ComposerSkillStatus(token = token, name = name, available = true)
    }

    /** The `/` menu was used: drop the trigger slash, then put the token at the cursor. */
    fun onSkillPicked(name: String) {
        val text = _input.value
        if (text == "/" || text.endsWith(" /")) _input.value = text.dropLast(1)
        chat.insertIntoComposer("/" + SkillSelection.token(name) + " ")
    }

    fun composerInsertionConsumed() = chat.composerInsertionConsumed()

    fun newChat() = chat.newChat()

    fun newChatInProject(projectId: String) = chat.newChat(projectId)

    fun createProject(name: String, instructions: String = ""): Project =
        projectStore.create(name, instructions)

    fun updateProject(project: Project) = projectStore.update(project)

    fun deleteProject(id: String) = projectStore.remove(id)

    fun openChat(id: String) = chat.openChat(id)

    fun deleteChat(id: String) = chat.deleteChat(id)

    fun setActiveKey(id: String) = store.setActiveKey(id)

    /** Skills offered by the "/" menu: local SKILL.md files, then add-on skills. */
    fun skillsForMenu(): List<Skill> {
        val local = skillsRepository.all().filter { skillsRepository.isEnabled(it) }
        val fromAddOns = addOns.addOns.value
            .filter { it.enabled && it.kind == AddOnKind.SKILL }
            .flatMap { addOn ->
                addOn.skills.map { skill ->
                    Skill(
                        id = "addon:${addOn.id}:${skill.name}",
                        name = skill.name,
                        description = skill.description,
                        body = skill.body,
                        builtIn = false
                    )
                }
            }
        val records = pluginSkills.enabled()
        val offered = records.flatMap { record ->
            record.skills.filter { it.userInvocable }.map { record to it }
        }
        // Two components may ship the same skill name, and a name is how the user asks for one.
        // Where the bare name would be ambiguous it is qualified with its component, the way
        // Claude namespaces every component under its plugin; a name only one component has stays
        // as it is, because that is what the user expects to type.
        val counts = (local.map { it.name } + fromAddOns.map { it.name } + offered.map { it.second.name })
            .groupingBy { it.trim().lowercase() }
            .eachCount()
        val fromPlugins = offered.map { (record, skill) ->
            val collides = (counts[skill.name.trim().lowercase()] ?: 0) > 1
            Skill(
                id = SkillSelection.pluginSkillId(record.id, skill.entryPath),
                name = if (collides) {
                    SkillSelection.qualified(record.name, skill.name)
                } else {
                    skill.name
                },
                description = skill.description.ifBlank { record.description },
                body = "",
                builtIn = false,
                hint = skill.argumentHint
            )
        }
        return (local + fromAddOns + fromPlugins).distinctBy { it.name }
    }
}

/** The composer's one-line report about a `/token` in the text. */
data class ComposerSkillStatus(
    val token: String,
    val name: String,
    val available: Boolean,
    /** Why it cannot be used, in the words the status line will also use. Empty when it can. */
    val note: String = ""
)
