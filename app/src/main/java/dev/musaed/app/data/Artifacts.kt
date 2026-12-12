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

    private fun write(list: List<Artifact>) {
        _artifacts.value = list.sortedByDescending { it.createdAt }
        runCatching { JsonFile.writeAtomic(index, json.encodeToString(ListSerializer(Artifact.serializer()), list)) }
    }

    fun save(
        name: String,
        kind: ArtifactKind,
        content: String,
        language: String = "",
        mime: String = "text/plain",
        conversationId: String? = null
    ): Artifact {
        val safeName = name.trim().ifBlank { "artifact" }.take(60)
            .replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
        val id = UUID.randomUUID().toString()
        val fileName = "$id-$safeName"
        runCatching { File(folder, fileName).writeText(content) }
        val artifact = Artifact(
            id = id,
            name = safeName,
            kind = kind,
            mime = mime,
            language = language,
            sizeBytes = content.toByteArray().size.toLong(),
            conversationId = conversationId,
            fileName = fileName
        )
        write(_artifacts.value + artifact)
        return artifact
    }

    /**
     * The newest file written since [since] in [conversationId], when there is one.
     *
     * Used at the moment a tool call returns, so the binding is to that call's window rather than
     * to a name: the artifact that comes back is the exact one the call wrote.
     */
    fun newestSince(conversationId: String?, since: Long): Artifact? =
        _artifacts.value
            .filter { it.createdAt >= since && (conversationId == null || it.conversationId == conversationId) }
            .maxByOrNull { it.createdAt }

    /** Records that [artifact] was written by [callId], so the turn that ran it can show it. */
    fun bindCall(artifact: Artifact, callId: String): Artifact {
        if (artifact.callId == callId) return artifact
        val bound = artifact.copy(callId = callId)
        write(_artifacts.value.map { if (it.id == artifact.id) bound else it })
        return bound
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
        conversationId: String? = null
    ): Artifact {
        val safeName = name.trim().ifBlank { "artifact" }.take(60)
            .replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
        val id = UUID.randomUUID().toString()
        val fileName = "$id-$safeName"
        runCatching { File(folder, fileName).writeBytes(bytes) }
        val artifact = Artifact(
            id = id,
            name = safeName,
            kind = kind,
            mime = mime,
            sizeBytes = bytes.size.toLong(),
            conversationId = conversationId,
            fileName = fileName
        )
        write(_artifacts.value + artifact)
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
    ): Artifact {
        val safeName = name.trim().ifBlank { "artifact" }.take(60)
            .replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
        val id = UUID.randomUUID().toString()
        val fileName = "$id-$safeName"
        val target = File(folder, fileName)
        val moved = runCatching { source.renameTo(target) }.getOrDefault(false)
        if (!moved) {
            runCatching {
                source.inputStream().use { input ->
                    target.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                }
            }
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
