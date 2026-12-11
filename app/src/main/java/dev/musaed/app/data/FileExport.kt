package dev.musaed.app.data

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Puts a stored file where the user can keep it, through the URI the system picker handed back.
 *
 * No storage permission is asked for and none is needed: the picker's grant is the permission, and
 * it covers exactly the one place the user chose. The copy is streamed, so a large file never sits
 * in memory, and a failure comes back as a sentence in Arabic rather than an exception.
 */
object FileExport {

    /** The name the picker offers: the original one, with an extension when it has none. */
    fun suggestName(name: String, mime: String): String {
        val trimmed = name.trim().ifBlank { "ملف" }
        if (trimmed.substringAfterLast('.', "").isNotEmpty()) return trimmed
        return trimmed + extensionFor(mime)
    }

    fun extensionFor(mime: String): String = when (mime) {
        "application/pdf" -> ".pdf"
        "image/png" -> ".png"
        "image/jpeg" -> ".jpg"
        "image/gif" -> ".gif"
        "image/webp" -> ".webp"
        FileTypeDetect.DOCX -> ".docx"
        FileTypeDetect.XLSX -> ".xlsx"
        FileTypeDetect.PPTX -> ".pptx"
        "application/zip" -> ".zip"
        "text/plain" -> ".txt"
        "text/markdown" -> ".md"
        else -> ""
    }

    /** Null when the file was written; otherwise the reason, in Arabic, for the user. */
    fun write(context: Context, target: Uri, source: File): String? {
        if (!source.isFile) return "الملف الأصلي مش موجود في المخزن، فمفيش حاجة تتحفظ."
        return runCatching {
            val out = context.contentResolver.openOutputStream(target)
                ?: error("no stream")
            out.use { sink -> source.inputStream().use { it.copyTo(sink) } }
            null
        }.getOrElse { "مقدرتش أحفظ الملف في المكان اللي اخترته." }
    }
}
