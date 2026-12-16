package dev.musaed.app.data.search

import dev.musaed.app.data.ArtifactPreview
import dev.musaed.app.data.ArtifactPreviews
import dev.musaed.app.data.extract.TextExtraction
import kotlinx.serialization.Serializable

/**
 * What was read out of one file, kept once.
 *
 * Opening a file used to read its bytes and extract them again every single time, and a search
 * could not exist at all: there was nothing stored to search. This is the one copy of that work.
 * It is written when the file arrives (in the background, see [FileWorkspace]), the viewer draws
 * it instead of re-reading the file, and the search index is built from the same text.
 *
 * One class with a kind rather than a sealed hierarchy, because it is also the row that is written
 * to disk as JSON, and a shape that cannot drift is worth more here than a nicer type.
 */
@Serializable
data class StoredContent(
    val kind: Kind,
    /** The document's text as the screen shows it, or the page's HTML. Empty for a workbook. */
    val text: String = "",
    /**
     * The whole document's text, for the search, when [text] is only the part worth drawing.
     * Empty when [text] is already the whole of it.
     */
    val full: String = "",
    /** What the viewer says when there is nothing to draw. */
    val note: String = "",
    val sheets: List<Sheet> = emptyList(),
    val truncated: Boolean = false,
    /**
     * Why this file has no searchable text, in the user's words. Separate from [note] because the
     * viewer's note explains what the screen shows, while this explains why a search will never
     * return the file.
     */
    val why: String = "",
    /** The file is bigger than the text that was kept, so the search saw only the beginning. */
    val searchCapped: Boolean = false
) {

    @Serializable
    data class Sheet(val name: String, val rows: List<List<String>>, val rowCount: Int)

    @Serializable
    enum class Kind { TEXT, WORKBOOK, HTML, BINARY }

    /** Everything in this file a word can be found in. */
    fun searchableText(): String = when {
        full.isNotBlank() -> full
        kind == Kind.TEXT -> text
        kind == Kind.HTML -> StoredContent.plain(text)
        kind == Kind.WORKBOOK -> sheets.joinToString("\n") { sheet ->
            sheet.name + "\n" + sheet.rows.joinToString("\n") { row -> row.joinToString(" ") }
        }
        else -> ""
    }

    /** Whether a search can ever find this file by its content. */
    val hasText: Boolean get() = searchableText().isNotBlank()

    /** The same preview the viewer drew from the bytes, without reading the bytes again. */
    fun toPreview(): ArtifactPreview = when (kind) {
        Kind.TEXT -> ArtifactPreview.Text(text)
        Kind.HTML -> ArtifactPreview.Html(text)
        Kind.WORKBOOK -> ArtifactPreview.Workbook(
            sheets = sheets.map { ArtifactPreview.Workbook.Sheet(it.name, it.rows, it.rowCount) },
            truncated = truncated
        )
        Kind.BINARY -> ArtifactPreview.Binary(note.ifBlank { "الملف ده مش بيتعرض هنا." })
    }

    companion object {

        /** How much text one file may put in the index: a whole document, not a whole disk. */
        const val MAX_INDEX_CHARS = 400_000

        /** The stored form of one file's bytes: the same answer the viewer would draw. */
        fun of(name: String, mime: String, bytes: ByteArray): StoredContent {
            if (mime.startsWith("image/", ignoreCase = true)) return picture()
            if (bytes.isEmpty()) return empty()
            if (bytes.size > TextExtraction.MAX_BYTES) return tooLarge()

            val preview = ArtifactPreviews.of(name, mime, bytes)
            val stored = from(preview, mime, name)

            // The preview is what the screen shows: a capped text, or three sheets and a dozen
            // rows. The search needs the whole document, so it is extracted once more only when
            // the preview is demonstrably not the whole of it.
            val needsWhole = preview is ArtifactPreview.Workbook ||
                (preview is ArtifactPreview.Text && preview.text.length >= ArtifactPreviews.MAX_TEXT_CHARS)
            if (!needsWhole) return stored

            val whole = runCatching {
                TextExtraction.extract(bytes, mime.ifBlank { null }, name).text
            }.getOrDefault("")
            if (whole.isBlank()) return stored
            return stored.copy(
                full = whole.take(MAX_INDEX_CHARS),
                searchCapped = whole.length > MAX_INDEX_CHARS
            )
        }

        fun from(preview: ArtifactPreview, mime: String = "", name: String = ""): StoredContent =
            when (preview) {
                is ArtifactPreview.Text -> StoredContent(
                    kind = Kind.TEXT,
                    text = preview.text,
                    why = if (preview.text.isBlank()) noTextReason(mime, name) else ""
                )
                is ArtifactPreview.Html -> StoredContent(kind = Kind.HTML, text = preview.html)
                is ArtifactPreview.Workbook -> StoredContent(
                    kind = Kind.WORKBOOK,
                    sheets = preview.sheets.map { Sheet(it.name, it.rows, it.rowCount) },
                    truncated = preview.truncated,
                    why = if (preview.sheets.isEmpty()) noTextReason(mime, name) else ""
                )
                is ArtifactPreview.Binary -> StoredContent(
                    kind = Kind.BINARY,
                    note = preview.note,
                    why = noTextReason(mime, name)
                )
            }

        fun picture(): StoredContent = StoredContent(
            kind = Kind.BINARY,
            note = "الملف ده صورة، وبيتعرض زي ما هو. مفيش نص جواه يتقرا لسه.",
            why = "صورة، مفيش نص فيها يتقرا. قراءة النص من الصور (OCR) لسه مش مبنية."
        )

        fun empty(): StoredContent = StoredContent(
            kind = Kind.BINARY,
            note = "الملف فاضي، مفيش حاجة تتعرض.",
            why = "الملف فاضي."
        )

        fun tooLarge(): StoredContent = StoredContent(
            kind = Kind.BINARY,
            note = "الملف أكبر من الحد اللي التطبيق بيقراه (25 ميجا)، فمش هيتعرض ولا يتفهرس هنا.",
            why = "الملف أكبر من 25 ميجا، فمش هيتفهرس."
        )

        /**
         * Why a file has nothing to search, said in a way that points at the way out. The
         * extractor's own reasons are English diagnostics and belong in a log, not on a screen.
         */
        private fun noTextReason(mime: String, name: String): String {
            val extension = name.substringAfterLast('.', "").lowercase()
            return when {
                mime.startsWith("image/") ||
                    extension in setOf("png", "jpg", "jpeg", "gif", "webp", "heic", "bmp") ->
                    "صورة، مفيش نص فيها يتقرا. قراءة النص من الصور (OCR) لسه مش مبنية."
                mime == "application/pdf" || extension == "pdf" ->
                    "مفيش نص اتقرا من الـPDF. لو الكشف مصوّر، ده محتاج قراءة نص من الصور (OCR) " +
                        "وده لسه مش مبني."
                mime.contains("presentationml") || extension == "pptx" ->
                    "العروض التقديمية مش بتتفهرس هنا لسه."
                else -> "نوع الملف ده مش بيتقرا، فمش هتلاقيه في البحث."
            }
        }

        /** A page's words, without its markup. */
        private fun plain(html: String): String = html
            .replace(Regex("(?s)<script.*?</script>"), " ")
            .replace(Regex("(?s)<style.*?</style>"), " ")
            .replace(Regex("(?s)<[^>]*>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
