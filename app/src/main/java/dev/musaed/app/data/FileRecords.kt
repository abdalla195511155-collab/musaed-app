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

/** How far a file got. READY means the bytes are stored and their type is known. */
@Serializable
enum class FileStatus { READY, FAILED }

/**
 * One file the user brought into the app.
 *
 * This is the record the rest of the platform will point at: the bytes live once in the content
 * store under [sha256], and everything that happens to the file later (extraction, indexing,
 * running a skill over it) will hang off this id instead of off a chat message.
 */
@Serializable
data class FileRecord(
    val id: String = UUID.randomUUID().toString(),
    /** What the user sees: the name without its extension, because the type is a column. */
    val displayName: String,
    /** Exactly the name the picker or provider reported, kept so nothing is lost. */
    val originalName: String,
    /** Detected from the bytes, never from the extension or what the provider claimed. */
    val mime: String,
    val sizeBytes: Long,
    val sha256: String,
    /** Absolute path of the stored blob; empty when the file failed before it was stored. */
    val storagePath: String,
    val status: FileStatus = FileStatus.READY,
    /** Arabic and user-facing. Empty for a file that is ready. */
    val failureReason: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    /**
     * The project this file is filed in, or null for a file that only sits in the Files list.
     *
     * Filing is a label, not a copy: the bytes stay in one place in the content store and a file
     * in a project is the same blob as it was before. A file that was stored before projects
     * existed reads back with no project, which is what it was.
     */
    val projectId: String? = null
) {
    val isReady: Boolean get() = status == FileStatus.READY
}

/**
 * The files one conversation was given, chosen out of everything the app holds.
 *
 * `run_python` used to mount every ready file in the app into `inputs/` - every project, every
 * other chat's documents - so a script asked for one statement could open anything the user had
 * ever added. A conversation names its files by attaching them, so its own messages are what
 * select the records: nothing attached means nothing mounted, which is what the tool's
 * description already promised.
 *
 * The cost, stated plainly: a file the user added in another chat, or filed in a project but never
 * attached here, is no longer readable from this conversation's `inputs/`. A skill that expects to
 * see the whole library has to be handed the file in this chat.
 */
internal fun filesForConversation(messages: List<ChatMessage>, all: List<FileRecord>): List<FileRecord> {
    val named = messages
        .flatMap { message -> message.attachments.map { it.name } }
        .filter { it.isNotBlank() }
        .toSet()
    if (named.isEmpty()) return emptyList()
    return all.filter { record ->
        record.status == FileStatus.READY &&
            (record.originalName in named || record.displayName in named)
    }
}

/**
 * The file records, in one JSON file next to the conversations and projects.
 *
 * Same storage decision as the rest of the app: a small index file written atomically through
 * [JsonFile], and the real bytes on disk in the content store. Room would be the better home for
 * thousands of rows; the app is not there yet, and a storage migration is the one change that
 * could break a build that currently works.
 */
class FileRecordStore(private val index: File) {

    constructor(context: Context) : this(File(context.applicationContext.filesDir, INDEX_NAME))

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _damaged = MutableStateFlow<DamageReport?>(null)

    /**
     * Set when the index on disk could not be read. The screen shows this instead of an empty
     * list, because "your data is damaged" and "you have no data" are not the same thing.
     */
    val damaged: StateFlow<DamageReport?> = _damaged.asStateFlow()

    /** The banner was read and closed. The kept copy of the damaged file is not touched. */
    fun dismissDamage() {
        _damaged.value = null
    }

    private val _records = MutableStateFlow(read())
    val records: StateFlow<List<FileRecord>> = _records.asStateFlow()

    /** Newest first, which is the order the screen shows. */
    fun all(): List<FileRecord> = _records.value

    fun find(id: String): FileRecord? = _records.value.firstOrNull { it.id == id }

    /** What the stored files take on disk, for the size line on the Files screen. */
    fun totalBytes(): Long = _records.value.sumOf { it.sizeBytes }

    fun add(record: FileRecord): FileRecord {
        write(_records.value + record)
        return record
    }

    fun delete(id: String) {
        if (_records.value.none { it.id == id }) return
        write(_records.value.filterNot { it.id == id })
    }

    /**
     * Files a file into a project, or takes it out of one when [projectId] is null.
     *
     * Returns the record as it now is, or null when there is no such file. Nothing is copied and
     * nothing is deleted: only the label changes, so moving a file between projects costs a write
     * of the index file and no bytes at all.
     */
    fun setProject(id: String, projectId: String?): FileRecord? {
        val current = find(id) ?: return null
        if (current.projectId == projectId) return current
        val updated = current.copy(projectId = projectId)
        write(_records.value.map { if (it.id == id) updated else it })
        return updated
    }

    /** The files filed in one project, newest first, which is the order the project screen shows. */
    fun inProject(projectId: String): List<FileRecord> = _records.value.filter { it.projectId == projectId }

    private fun read(): List<FileRecord> {
        val loaded = when (val stored = JsonFile.load(index)) {
            is StoredText.Ok -> runCatching {
                json.decodeFromString(ListSerializer(FileRecord.serializer()), stored.text)
            }.getOrElse {
                _damaged.value = DamagedData.report("الملفات", index)
                emptyList()
            }
            is StoredText.Damaged -> {
                _damaged.value = DamagedData.report("الملفات", index)
                emptyList()
            }
            StoredText.Missing -> emptyList()
        }
        return loaded.sortedByDescending { it.createdAt }
    }

    private fun write(list: List<FileRecord>) {
        val ordered = list.sortedByDescending { it.createdAt }
        _records.value = ordered
        runCatching {
            JsonFile.writeAtomic(index, json.encodeToString(ListSerializer(FileRecord.serializer()), ordered))
        }
    }

    private companion object {
        const val INDEX_NAME = "files.json"
    }
}
