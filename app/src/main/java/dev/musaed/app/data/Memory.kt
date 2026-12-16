package dev.musaed.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * One thing the app was told to keep.
 *
 * `scope` is where it applies: a conversation id for something that belongs to that chat, or
 * [MemoryStore.EVERYWHERE] for something that follows the user into every chat. Keeping the two
 * apart is the point: a fact about one client's ledger should not turn up in a chat about another.
 */
@Serializable
data class MemoryNote(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val scope: String = MemoryStore.EVERYWHERE,
    /** "user" when he said it, "model" when the assistant wrote it down itself. */
    val source: String = "user",
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * What the app remembers between turns, and between chats.
 *
 * Every turn used to start from nothing but the window of recent messages, so a preference stated
 * in one chat was gone in the next one, and a long chat forgot its own start once the window slid.
 * The model can write a line here with the `remember` tool, the line is put back into the system
 * prompt of later turns, and the user can read and delete every line from Settings.
 *
 * Deliberately plain: a small JSON list, atomic writes, no index. A memory the user cannot read is
 * worse than no memory at all, so nothing is stored that cannot be shown back to him.
 */
class MemoryStore(
    context: Context,
    private val file: File = File(context.applicationContext.filesDir, "memory.json")
) {

    companion object {
        /** A note with this scope follows the user into every chat. */
        const val EVERYWHERE = "*"

        /** How much remembered text may ride along in one prompt. Beyond this, the oldest go. */
        const val PROMPT_CHARS = 4_000

        /** One note is one line of text; longer than this is a document, not a memory. */
        const val NOTE_CHARS = 600
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _notes = MutableStateFlow(read())
    val notes: StateFlow<List<MemoryNote>> = _notes.asStateFlow()

    private fun read(): List<MemoryNote> = when (val stored = JsonFile.load(file)) {
        is StoredText.Ok -> runCatching {
            json.decodeFromString(ListSerializer(MemoryNote.serializer()), stored.text)
        }.getOrElse { emptyList() }
        is StoredText.Damaged, StoredText.Missing -> emptyList()
    }

    private fun write(list: List<MemoryNote>): Boolean {
        _notes.value = list
        return runCatching {
            JsonFile.writeAtomic(file, json.encodeToString(ListSerializer(MemoryNote.serializer()), list))
        }.getOrDefault(false)
    }

    /**
     * Keeps one line.
     *
     * An identical line in the same scope is not stored twice: the model will say the same thing
     * again on a later turn, and a memory that repeats itself is noise in every prompt after it.
     * Returns null when there was nothing worth keeping.
     */
    fun remember(text: String, scope: String = EVERYWHERE, source: String = "user"): MemoryNote? {
        val clean = text.trim().replace(Regex("\\s+"), " ").take(NOTE_CHARS)
        if (clean.isBlank()) return null
        val same = _notes.value.firstOrNull {
            it.scope == scope && it.text.equals(clean, ignoreCase = true)
        }
        if (same != null) return same
        val note = MemoryNote(text = clean, scope = scope, source = source)
        write(_notes.value + note)
        return note
    }

    /** Removes a line by its id, or by its exact text when the model only remembers the words. */
    fun forget(idOrText: String): Boolean {
        val key = idOrText.trim()
        if (key.isBlank()) return false
        val kept = _notes.value.filterNot { it.id == key || it.text.equals(key, ignoreCase = true) }
        if (kept.size == _notes.value.size) return false
        write(kept)
        return true
    }

    fun clear() = write(emptyList())

    /** The notes a chat starts with: what applies everywhere, plus what belongs to this chat. */
    fun forScope(scope: String): List<MemoryNote> =
        _notes.value.filter { it.scope == EVERYWHERE || it.scope == scope }

    /**
     * The block a turn starts with, or "" when nothing is remembered.
     *
     * Oldest first, newest last, so the most recent thing he said is nearest the conversation. The
     * whole block is capped: memory is context, and it must not crowd out the message being
     * answered.
     */
    fun promptBlock(scope: String): String {
        val notes = forScope(scope).sortedBy { it.createdAt }
        if (notes.isEmpty()) return ""
        val kept = mutableListOf<MemoryNote>()
        var used = 0
        for (note in notes.asReversed()) {
            if (used + note.text.length > PROMPT_CHARS) break
            kept += note
            used += note.text.length
        }
        if (kept.isEmpty()) return ""
        val lines = kept.asReversed().joinToString("\n") { "- ${it.text}" }
        return "## What you remember\n" +
            "These lines are things the user told you to keep, or that you wrote down because they " +
            "will matter later. Use them; do not read them aloud unless asked.\n" +
            "$lines\n" +
            "When the user states something worth keeping (a preference, a name, a standing rule, " +
            "how they want a file built), keep it with ${MemoryTools.qualifiedName()}. Never keep " +
            "passwords, keys, card numbers or anything they asked you to forget."
    }
}

/**
 * The two tools that make memory writable from the conversation itself.
 *
 * Separate from [MemoryStore] so the store can be tested without a model, and so a turn can offer
 * these declarations only when memory is on.
 */
object MemoryTools {

    const val SERVER = "musaed"
    const val REMEMBER = "remember"
    const val FORGET = "forget"

    fun qualifiedName(): String = ToolBridge.qualified(SERVER, REMEMBER)

    val rememberDeclaration = McpTool(
        name = REMEMBER,
        description = "Keep one short line for later turns: a preference, a name, a standing rule, " +
            "how the user wants something done. It is shown to you at the start of later turns in " +
            "this chat and in every other chat. Do not keep secrets, passwords, keys or card numbers.",
        inputSchema = """{"type":"object","properties":{""" +
            """"text":{"type":"string","description":"one line to keep, written so it still makes sense on its own"},""" +
            """"scope":{"type":"string","description":"omit for everywhere; a conversation id keeps it to that chat"}},""" +
            """"required":["text"]}""",
        readOnly = false
    )

    val forgetDeclaration = McpTool(
        name = FORGET,
        description = "Drop one remembered line, by its id or by the exact words it was stored " +
            "with. Use this when a line stopped being true: a preference that changed, a name " +
            "that is wrong, a job that is finished. A memory is put back into every later turn " +
            "of its chat, so a stale one is worse than none - to correct a line, drop it here " +
            "and keep the new one with remember, and do not leave two versions standing.",
        inputSchema = """{"type":"object","properties":{""" +
            """"id":{"type":"string","description":"the id or the exact text of the line to drop"}},""" +
            """"required":["id"]}""",
        readOnly = false
    )

    val declarations: List<McpTool> get() = listOf(rememberDeclaration, forgetDeclaration)
}
