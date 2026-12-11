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
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.ChatStatus
import dev.musaed.app.data.Conversation
import dev.musaed.app.data.ArtifactKind
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.Project
import dev.musaed.app.data.ProjectStore
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.Skill
import dev.musaed.app.data.SkillsRepository
import dev.musaed.app.data.ToolApproval
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ChatViewModel(
    private val chat: ChatRepository,
    private val store: SettingsStore,
    private val skillsRepository: SkillsRepository,
    private val addOns: AddOnStore,
    private val projectStore: ProjectStore,
    private val artifactStore: ArtifactStore
) : ViewModel() {

    val messages = chat.messages
    val status: StateFlow<ChatStatus> = chat.status
    val conversations: StateFlow<List<Conversation>> = chat.conversations
    val currentId: StateFlow<String> = chat.currentId
    val settings: StateFlow<AppSettings> = store.settings
    val addOnsFlow = addOns.addOns
    val approval: StateFlow<ToolApproval?> = chat.approval
    val projects: StateFlow<List<Project>> = projectStore.projects

    private val _input = MutableStateFlow("")
    val input: StateFlow<String> = _input.asStateFlow()

    private val _pending = MutableStateFlow<List<Attachment>>(emptyList())
    val pending: StateFlow<List<Attachment>> = _pending.asStateFlow()

    private val _readingFiles = MutableStateFlow(false)
    val readingFiles: StateFlow<Boolean> = _readingFiles.asStateFlow()

    fun onInputChange(value: String) {
        _input.value = value
    }

    /** Reads every picked file on a background thread; failures come back as UNREADABLE rows. */
    fun attach(context: Context, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _readingFiles.value = true
            // A picker URI can stop being readable between the tap and the read (permission
            // revoked, provider gone). That must not take the app down mid-sentence.
            val read = uris.map { uri ->
                runCatching { AttachmentReader.read(context.applicationContext, uri) }
                    .getOrElse { error ->
                        Attachment(
                            name = "file",
                            mime = "application/octet-stream",
                            sizeBytes = 0,
                            kind = AttachmentKind.UNREADABLE,
                            note = error.message ?: "could not open this file"
                        )
                    }
            }
            _pending.value = _pending.value + read
            _readingFiles.value = false
        }
    }

    fun setProject(projectId: String?) = chat.setProject(projectId)

    fun removePending(id: String) {
        _pending.value = _pending.value.filterNot { it.id == id }
    }

    fun send() {
        val text = _input.value
        val attachments = _pending.value
        if (text.isBlank() && attachments.isEmpty()) return
        _input.value = ""
        _pending.value = emptyList()
        viewModelScope.launch { chat.send(text, attachments) }
    }

    fun stop() = chat.stop()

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

    fun newChat() = chat.newChat()

    fun newChatInProject(projectId: String) = chat.newChat(projectId)

    fun createProject(name: String, instructions: String = ""): Project =
        projectStore.create(name, instructions)

    fun updateProject(project: Project) = projectStore.update(project)

    fun deleteProject(id: String) = projectStore.remove(id)

    fun chatsInProject(projectId: String): List<Conversation> =
        conversations.value.filter { it.projectId == projectId }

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
        return (local + fromAddOns).distinctBy { it.name }
    }
}
