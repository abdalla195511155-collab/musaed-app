package dev.musaed.app.ui.chat

import java.util.Locale

/**
 * The line under a file's name on its card.
 *
 * A file card says three things at a glance: how big it is, what format it is, and what kind of
 * thing that is. The order is fixed - `24 ك.ب · XLSX · Spreadsheet` - because the size is what a
 * person checks when they wonder whether the whole file came through, and the kind is what tells
 * them which app will open it.
 *
 * Pure, so the wording is testable without a screen.
 */
object ArtifactCardText {

    fun meta(name: String, sizeBytes: Long, mime: String = ""): String {
        val parts = mutableListOf<String>()
        if (sizeBytes > 0) parts += size(sizeBytes)
        val extension = name.substringAfterLast('.', "").uppercase(Locale.ROOT)
        if (extension.isNotEmpty() && extension.length <= 5) parts += extension
        // `PDF · PDF` reads like a mistake. When the kind is the format's own name, say it once.
        val what = kind(name, mime)
        if (what.isNotBlank() && !what.equals(extension, ignoreCase = true)) parts += what
        return parts.joinToString(" · ")
    }

    /** `24576` → `24 ك.ب`; a size that is not a whole number of kilobytes keeps one decimal. */
    fun size(bytes: Long): String = when {
        bytes >= 1024L * 1024L ->
            String.format(Locale.US, "%.1f م.ب", bytes / 1024.0 / 1024.0)

        bytes >= 1024L -> {
            val kb = bytes / 1024.0
            if (kb >= 10.0 || kb == kb.toLong().toDouble()) {
                String.format(Locale.US, "%.0f ك.ب", kb)
            } else {
                String.format(Locale.US, "%.1f ك.ب", kb)
            }
        }

        else -> "$bytes بايت"
    }

    /** What the file is, in the word the open-with sheet and the card both use. */
    fun kind(name: String, mime: String = ""): String {
        val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when {
            extension in setOf("xlsx", "xlsm", "xls", "csv", "tsv") -> "Spreadsheet"
            extension == "pdf" || mime.contains("pdf") -> "PDF"
            extension in setOf("docx", "doc", "rtf") -> "Document"
            extension in setOf("pptx", "ppt") -> "Presentation"
            extension in setOf("png", "jpg", "jpeg", "webp", "gif") -> "Image"
            extension in setOf("md", "txt") -> "Text"
            mime.startsWith("image/") -> "Image"
            else -> ""
        }
    }

    /** True when the file is a spreadsheet, which is what the green tile marks. */
    fun isSpreadsheet(name: String, mime: String = ""): Boolean =
        kind(name, mime) == "Spreadsheet"
}
