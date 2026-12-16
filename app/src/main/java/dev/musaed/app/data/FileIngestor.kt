package dev.musaed.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dev.musaed.app.data.scale.Limits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream

/**
 * Brings a file the user picked into the app: copy the bytes into the content store, hash them,
 * work out what they really are, and write one record with its status.
 *
 * One file failing is never allowed to stop the others, and never throws at the caller: the
 * failure becomes a record the user can see, with a reason in Arabic. That is the whole contract,
 * and it is why the screen can list a hundred files and show exactly which one did not make it.
 */
class FileIngestor(
    private val records: FileRecordStore,
    private val content: ContentStore,
    /**
     * What happens to a file once its bytes are stored.
     *
     * The search index hangs off this one call, so a file that arrives from a chat or from a tool
     * is read in the background exactly like one the user picked on the Files screen. It runs
     * inside a guard: a reader that fails must never turn a file that was stored correctly into a
     * failed ingestion.
     */
    private val onStored: (FileRecord) -> Unit = {}
) {

    /**
     * Ingests bytes that are already reachable. [open] is called once and may return null; a
     * stream that dies halfway is caught here rather than in the screen.
     */
    fun ingest(
        originalName: String,
        maxBytes: Long = Limits.INTAKE_BYTES,
        projectId: String? = null,
        open: () -> InputStream?
    ): FileRecord {
        val name = originalName.trim().ifBlank { "ملف بدون اسم" }

        val stream = runCatching { open() }.getOrNull()
            ?: return failed(name, "مقدرتش أفتح الملف. يمكن الصلاحية خلصت أو الملف اتحرك من مكانه.", projectId = projectId)

        // A caller that has a ceiling on what it will read passes it here, so the copy stops at the
        // limit instead of filling the phone with a file that could never be used anyway.
        val stored = try {
            content.put(stream, maxBytes)
        } catch (tooLarge: FileTooLarge) {
            return failed(
                name,
                "الملف أكبر من ${humanSize(tooLarge.limit)}، فمش هيتخزن هنا. الحد ده عشان مساحة " +
                    "الموبايل: الملف بياخد مكانه على القرص. صغّره أو ابعت الجزء اللي محتاجه.",
                projectId = projectId
            )
        } catch (error: Throwable) {
            return failed(name, "مقدرتش أقرا الملف كامل. يمكن النقل اتقطع في النص.", projectId = projectId)
        }

        return when (val kind = FileTypeDetect.detect(content.file(stored.sha256))) {
            is FileKind.Corrupt -> {
                // Nothing points at these bytes, so they are not kept: a refused file must not
                // leave a blob behind that the next copy of the same broken file would reuse.
                if (records.all().none { it.sha256 == stored.sha256 }) content.discard(stored.sha256)
                failed(
                    name,
                    kind.reason,
                    sha256 = stored.sha256,
                    sizeBytes = stored.sizeBytes,
                    projectId = projectId
                )
            }

<<<<<<< HEAD
            is FileKind.Ok -> records.add(
                FileRecord(
                    displayName = displayNameFor(name),
                    originalName = name,
                    mime = kind.mime,
                    sizeBytes = stored.sizeBytes,
                    sha256 = stored.sha256,
                    storagePath = content.file(stored.sha256).absolutePath,
                    projectId = projectId
=======
            is FileKind.Ok -> {
                val record = records.add(
                    FileRecord(
                        displayName = displayNameFor(name),
                        originalName = name,
                        mime = kind.mime,
                        sizeBytes = stored.sizeBytes,
                        sha256 = stored.sha256,
                        storagePath = content.file(stored.sha256).absolutePath
                    )
>>>>>>> ebbf4c1 (Read a file's text once, keep it, and search it)
                )
                runCatching { onStored(record) }
                record
            }
        }
    }

    /** The same path for a content URI the picker handed over. */
    fun ingest(
        context: Context,
        uri: Uri,
        maxBytes: Long = Limits.INTAKE_BYTES,
        projectId: String? = null
    ): FileRecord {
        val resolver = context.contentResolver
        var name = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
        runCatching {
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0) {
                        cursor.getString(nameIndex)?.let { if (it.isNotBlank()) name = it }
                    }
                }
            }
        }
        return ingest(name, maxBytes, projectId) { resolver.openInputStream(uri) }
    }

    /** Many files at once, in the order they were picked, each one independent of the rest. */
    suspend fun ingestAll(
        context: Context,
        uris: List<Uri>,
        maxBytes: Long = Limits.INTAKE_BYTES,
        projectId: String? = null
    ): List<FileRecord> =
        withContext(Dispatchers.IO) { uris.map { uri -> ingest(context, uri, maxBytes, projectId) } }

    private fun failed(
        name: String,
        reason: String,
        sha256: String = "",
        sizeBytes: Long = 0,
        projectId: String? = null
    ): FileRecord = records.add(
        FileRecord(
            displayName = displayNameFor(name),
            originalName = name,
            mime = "",
            sizeBytes = sizeBytes,
            sha256 = sha256,
            storagePath = "",
            status = FileStatus.FAILED,
            failureReason = reason,
            projectId = projectId
        )
    )

    /** "كشف الحساب.pdf" is listed as "كشف الحساب"; the type is shown as its own column. */
    private fun displayNameFor(name: String): String {
        val base = name.substringBeforeLast('.', name).trim()
        return base.ifBlank { name }
    }
}
