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

@Serializable
enum class ArtifactKind { CODE, DOCUMENT, IMAGE }

/** A file the assistant produced, kept on the phone so it can be opened again later. */
@Serializable
data class Artifact(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val kind: ArtifactKind,
    val mime: String = "text/plain",
    val language: String = "",
    val sizeBytes: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val conversationId: String? = null,
    /**
     * The tool call that produced this file, bound when the call returned successfully.
     *
     * The chat shows a file card only for a call that has one of these: a name in the model's
     * words is not a receipt, and two turns can write the same name.
     */
    val callId: String? = null,
    /** File name inside the artifacts folder; text is stored there too, so nothing lives only in memory. */
    val fileName: String = ""
)

/**
 * Artifacts live in the app's private files folder. The metadata index is small JSON; the
 * content is a real file per artifact, so a large document does not sit in a preferences blob.
 */
class ArtifactStore(context: Context) {

    private val app = context.applicationContext
    private val index = File(app.filesDir, "artifacts.json")
    private val folder = File(app.filesDir, "artifacts").apply { mkdirs() }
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

    private val _artifacts = MutableStateFlow(read())
    val artifacts: StateFlow<List<Artifact>> = _artifacts.asStateFlow()

    private fun read(): List<Artifact> = when (val stored = JsonFile.load(index)) {
        is StoredText.Ok -> runCatching {
            json.decodeFromString(ListSerializer(Artifact.serializer()), stored.text)
        }.getOrElse { reportDamage(); emptyList() }
        is StoredText.Damaged -> {
            reportDamage()
            emptyList()
        }
        StoredText.Missing -> emptyList()
    }

    private fun reportDamage() {
        _damaged.value = DamagedData.report("المخرجات", index)
    }

    /**
     * Writes the index, and says whether it landed.
     *
     * A receipt is a promise that the file and its index are both on disk, so the caller needs to
     * know when the index write failed rather than being told the file is there.
     */
    private fun write(list: List<Artifact>): Boolean {
        // writeAtomic returns its own Boolean and catches I/O itself, so a failed write comes back
        // false rather than throwing. The published list changes only after the index is on disk:
        // a card must never appear for a file the index does not know about.
        val encoded = json.encodeToString(ListSerializer(Artifact.serializer()), list)
        val written = runCatching { JsonFile.writeAtomic(index, encoded) }.getOrDefault(false)
        if (!written) return false
        _artifacts.value = list.sortedByDescending { it.createdAt }
        return true
    }

    fun save(
        name: String,
        kind: ArtifactKind,
        content: String,
        language: String = "",
        mime: String = "text/plain",
        conversationId: String? = null,
        callId: String? = null
    ): Artifact? {
        val safeName = name.trim().ifBlank { "artifact" }.take(60)
            .replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
        val id = UUID.randomUUID().toString()
        val fileName = "$id-$safeName"
        val file = File(folder, fileName)
        if (runCatching { file.writeText(content) }.isFailure) return null
        val artifact = Artifact(
            id = id,
            name = safeName,
            kind = kind,
            mime = mime,
            language = language,
            sizeBytes = content.toByteArray().size.toLong(),
            conversationId = conversationId,
            callId = callId,
            fileName = fileName
        )
        if (!write(_artifacts.value + artifact)) {
            runCatching { file.delete() }
            return null
        }
        return artifact
    }

    /** The file behind an artifact, when it is still on disk. */
    fun fileFor(artifact: Artifact): File? {
        if (artifact.fileName.isBlank()) return null
        val file = File(folder, artifact.fileName)
        return if (file.isFile) file else null
    }

    /** Saves binary content (an image, a document) without pretending it is text. */
    fun saveBytes(
        name: String,
        kind: ArtifactKind,
        mime: String,
        bytes: ByteArray,
        conversationId: String? = null,
        callId: String? = null
    ): Artifact? {
        val safeName = name.trim().ifBlank { "artifact" }.take(60)
            .replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
        val id = UUID.randomUUID().toString()
        val fileName = "$id-$safeName"
        val file = File(folder, fileName)
        if (runCatching { file.writeBytes(bytes) }.isFailure) return null
        val artifact = Artifact(
            id = id,
            name = safeName,
            kind = kind,
            mime = mime,
            sizeBytes = bytes.size.toLong(),
            conversationId = conversationId,
            callId = callId,
            fileName = fileName
        )
        if (!write(_artifacts.value + artifact)) {
            runCatching { target.delete() }
            return null
        }
        return artifact
    }

    /**
     * Saves a file that is already on disk, by moving it into the artifacts folder.
     *
     * The alternative, [saveBytes], takes a ByteArray: fine for an image, wrong for a workbook
     * written from 200,000 rows, because it would read the whole output back into memory to store
     * it. This moves the file (or copies it in 64 KB blocks when the rename crosses a filesystem),
     * so an output of any size costs one block of memory.
     */
    fun saveFile(
        name: String,
        kind: ArtifactKind,
        mime: String,
        source: File,
        conversationId: String? = null,
        callId: String? = null
    ): Artifact? {
        val safeName = name.trim().ifBlank { "artifact" }.take(60)
            .replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
        val id = UUID.randomUUID().toString()
        val fileName = "$id-$safeName"
        val target = File(folder, fileName)
        val moved = runCatching { source.renameTo(target) }.getOrDefault(false)
        if (!moved) {
            val copied = runCatching {
                source.inputStream().use { input ->
                    target.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                }
            }
            if (copied.isFailure) return null
        }
        val artifact = Artifact(
            id = id,
            name = safeName,
            kind = kind,
            mime = mime,
            sizeBytes = target.length(),
            conversationId = conversationId,
            callId = callId,
            fileName = fileName
        )
        write(_artifacts.value + artifact)
        return artifact
    }

    /** Absolute path of the stored file, for viewers that need the bytes rather than the text. */
    fun pathOf(artifact: Artifact): String = File(folder, artifact.fileName).absolutePath

    fun content(artifact: Artifact): String =
        runCatching { File(folder, artifact.fileName).readText() }.getOrDefault("")

    fun delete(id: String) {
        val target = _artifacts.value.firstOrNull { it.id == id }
        target?.let { runCatching { File(folder, it.fileName).delete() } }
        write(_artifacts.value.filterNot { it.id == id })
    }

    fun totalBytes(): Long = _artifacts.value.sumOf { it.sizeBytes }
}
