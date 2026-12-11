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
    val createdAt: Long = System.currentTimeMillis()
) {
    val isReady: Boolean get() = status == FileStatus.READY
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

    private val _records = MutableStateFlow(read())
    val records: StateFlow<List<FileRecord>> = _records.asStateFlow()

    /** Newest first, which is the order the screen shows. */
    fun all(): List<FileRecord> = _records.value

    fun find(id: String): FileRecord? = _records.value.firstOrNull { it.id == id }

    fun add(record: FileRecord): FileRecord {
        write(_records.value + record)
        return record
    }

    fun delete(id: String) {
        if (_records.value.none { it.id == id }) return
        write(_records.value.filterNot { it.id == id })
    }

    private fun read(): List<FileRecord> = runCatching {
        val text = JsonFile.read(index) ?: return@runCatching emptyList()
        json.decodeFromString(ListSerializer(FileRecord.serializer()), text)
    }.getOrDefault(emptyList()).sortedByDescending { it.createdAt }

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
