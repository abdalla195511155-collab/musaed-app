package dev.musaed.app.data

import dev.musaed.app.data.extract.DocumentType
import dev.musaed.app.data.extract.TextExtraction

/**
 * What the app can honestly show of one stored file.
 *
 * A workbook is a zip, so reading it as text produced a screenful of mojibake for the one file the
 * user most wants to look at. There are only three honest answers: the text of a document, the
 * sheets of a workbook, or a plain statement that this format is not shown here and has to be
 * saved and opened elsewhere. Never a guess, and never the bytes rendered as letters.
 */
sealed interface ArtifactPreview {

    /** Text the viewer can show and the user can copy. */
    data class Text(val text: String) : ArtifactPreview

    /**
     * A workbook: the first sheets, each with its first rows. [truncated] says the preview is not
     * the whole file, so the screen never implies that it is.
     */
    data class Workbook(
        val sheets: List<Sheet>,
        val truncated: Boolean = false
    ) : ArtifactPreview {
        data class Sheet(val name: String, val rows: List<List<String>>, val rowCount: Int)
    }

    /**
     * A page, drawn as a page.
     *
     * An HTML artifact is a document with behaviour: a table that sorts, a chart, a form. Showing
     * it as code is showing the recipe instead of the dish, which is why it is its own case: the
     * viewer draws it in a WebView with no network and no file access.
     */
    data class Html(val html: String) : ArtifactPreview

    /** A format the app cannot show, with the reason in the user's words. */
    data class Binary(val note: String) : ArtifactPreview
}

/** Pure: bytes and a declared type in, what to draw out. No Android types, so it is unit tested. */
object ArtifactPreviews {

    /** How much of a document is worth putting on a phone screen. */
    const val MAX_TEXT_CHARS = 20_000

    /** A workbook preview: the first few sheets, and the first few rows of each. */
    const val MAX_SHEETS = 3
    const val MAX_ROWS = 12

    private fun isPage(name: String, mime: String): Boolean {
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension == "html" || extension == "htm") return true
        return mime.equals("text/html", ignoreCase = true)
    }

    fun of(name: String, mime: String, bytes: ByteArray): ArtifactPreview {
        if (bytes.isEmpty()) return ArtifactPreview.Binary("الملف فاضي، مفيش حاجة تتعرض.")
        // A page is drawn, not listed. Checked before the declared type, because a page written by
        // the model often arrives as text/plain or with no type at all.
        if (isPage(name, mime)) {
            val html = runCatching { bytes.toString(Charsets.UTF_8) }.getOrDefault("")
            if (html.isNotBlank()) return ArtifactPreview.Html(html)
        }

        val type = DocumentType.fromDeclared(mime.ifBlank { null }, name)
        return when (type) {
            DocumentType.XLSX -> workbook(name, mime, bytes)
            DocumentType.PDF, DocumentType.DOCX, DocumentType.CSV, DocumentType.TSV,
            DocumentType.TXT -> text(name, mime, bytes, type)
            DocumentType.PPTX -> ArtifactPreview.Binary(
                "العرض التقديمي مش بيتعرض جوه التطبيق. احفظه على الجهاز وافتحه في PowerPoint."
            )
            DocumentType.UNKNOWN -> ArtifactPreview.Binary(
                "الملف ده مش من نوع بيتعرض هنا. احفظه على الجهاز وافتحه في التطبيق اللي بيفتحه."
            )
        }
    }

    private fun workbook(name: String, mime: String, bytes: ByteArray): ArtifactPreview {
        val result = TextExtraction.extract(bytes, mime.ifBlank { "xlsx" }, name)
        val tables = result.tables
        if (tables.isEmpty()) {
            return ArtifactPreview.Binary(
                result.reason ?: "الملف اتقرا بس مفيهوش ورقات تتعرض."
            )
        }
        val sheets = tables.map { table ->
            ArtifactPreview.Workbook.Sheet(
                name = table.name?.takeIf { it.isNotBlank() } ?: "ورقة",
                rows = (0 until minOf(table.rowCount, MAX_ROWS)).map { row -> table.rowText(row) },
                rowCount = table.rowCount
            )
        }
        return ArtifactPreview.Workbook(
            sheets = sheets.take(MAX_SHEETS),
            truncated = sheets.size > MAX_SHEETS || sheets.any { it.rowCount > MAX_ROWS }
        )
    }

    private fun text(
        name: String,
        mime: String,
        bytes: ByteArray,
        type: DocumentType
    ): ArtifactPreview {
        val result = TextExtraction.extract(bytes, mime.ifBlank { type.name.lowercase() }, name)
        val body = result.text.trim()
        if (body.isEmpty()) {
            return ArtifactPreview.Binary(result.reason ?: "مفيش نص اتقرا من الملف ده.")
        }
        val cut = if (body.length > MAX_TEXT_CHARS) body.take(MAX_TEXT_CHARS) + "\n..." else body
        return ArtifactPreview.Text(cut)
    }
}
