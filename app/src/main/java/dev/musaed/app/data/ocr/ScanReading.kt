package dev.musaed.app.data.ocr

import dev.musaed.app.data.ArtifactPreviews
import dev.musaed.app.data.search.StoredContent
import java.io.File

/**
 * Reading a picture or a scan where the file pipeline reads everything else.
 *
 * This is the seam `docs/OCR.md` names: [dev.musaed.app.data.search.FileWorkspace] asks for the
 * text of a file once, in the background, and hands the answer to the index. A document that
 * carries its own text never comes here; a picture, or a PDF whose pages are images, does.
 */
fun interface ScanReader {
    suspend fun read(file: File, mime: String): OcrOutcome
}

object ScanReading {

    /** The formats this can read. Everything else keeps the reason the pipeline already had. */
    fun handles(mime: String, name: String): Boolean =
        mime.startsWith("image/", ignoreCase = true) ||
            mime.equals("application/pdf", ignoreCase = true) ||
            name.endsWith(".pdf", ignoreCase = true)

    /**
     * [existing] in, the same file with its scanned text out.
     *
     * Nothing is ever replaced: a file whose text was already read keeps it. What comes back is
     * either the text of the pages that survived [OcrGate], or the file as it was with a reason
     * that says why a search will not find it.
     */
    suspend fun content(
        existing: StoredContent,
        scanner: ScanReader,
        file: File,
        mime: String,
        name: String
    ): StoredContent {
        if (existing.hasText) return existing
        if (!handles(mime, name)) return existing
        if (!file.exists() || file.length() == 0L) return existing

        return when (val outcome = scanner.read(file, mime)) {
            is OcrOutcome.Unsupported -> existing.copy(why = outcome.reason)
            is OcrOutcome.Failed -> existing.copy(why = outcome.reason)
            is OcrOutcome.Read -> fromReading(existing, outcome.document)
        }
    }

    private fun fromReading(existing: StoredContent, document: OcrDocument): StoredContent {
        val judged = OcrGate.keep(document.pages)
        val kept = judged.filter { it.kept }
        if (kept.isEmpty()) {
            return existing.copy(
                note = if (document.pages.size > 1) {
                    "الملف صفحات مصوّرة، والصفحات دي مش واضحة كفاية يتقرا منها نص."
                } else {
                    "الملف صورة، واللي اتقرا منها مش نص ينفع."
                },
                why = judged.firstOrNull()?.reason?.takeIf { it.isNotBlank() } ?: OcrGate.UNCLEAR
            )
        }
        val text = kept.joinToString("\n\n") { it.text.trim() }.trim()
        val dropped = judged.size - kept.size
        return StoredContent(
            kind = StoredContent.Kind.TEXT,
            text = text.take(ArtifactPreviews.MAX_TEXT_CHARS),
            full = text.take(StoredContent.MAX_INDEX_CHARS),
            searchCapped = text.length > StoredContent.MAX_INDEX_CHARS,
            truncated = document.truncated,
            // A page that was read and thrown away is said out loud: half a statement indexed as
            // if it were the whole thing is the kind of quiet gap this app is not allowed to have.
            why = if (dropped > 0) {
                "صفحة أو أكتر من الملف مش واضحة، فمش هتلاقي اللي فيها في البحث. صوّرها تاني بإضاءة أحسن."
            } else ""
        )
    }
}
