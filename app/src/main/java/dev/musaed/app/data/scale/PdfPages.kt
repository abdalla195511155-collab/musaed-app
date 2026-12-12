package dev.musaed.app.data.scale

import dev.musaed.app.data.extract.ExtractionStatus
import dev.musaed.app.data.extract.PdfExtractor
import java.io.File

/**
 * A PDF read by page range, because a statement is pages and nobody needs page 400 to answer a
 * question about page 12.
 *
 * The reader behind this renders only the pages asked for. That is the difference that matters at
 * scale: the old path rendered every page of a 630-page statement into memory to answer a question
 * about one of them. The bytes of the file are still read whole here, which is a real remaining
 * cost for a very large PDF and is stated as such in the tool's answer rather than hidden.
 */
object PdfPages {

    data class Result(val text: String, val pageCount: Int, val error: String? = null)

    fun read(file: File, from: Int, to: Int, charsPerPage: Int): Result {
        if (!file.isFile) return Result("", 0, "The PDF could not be read from the app's storage.")
        // Mapped, not read: a 100 MB statement is never copied into the heap to show five pages.
        val range = runCatching { PdfExtractor.extractRange(file, from, to) }.getOrElse { failure ->
            return Result("", 0, "The PDF could not be read: ${failure.message ?: failure.javaClass.simpleName}.")
        }
        if (range.pageCount == 0) {
            return Result(
                "",
                0,
                "This PDF has no page objects, so there are no pages to read. " +
                    (range.reason ?: "It is not a readable PDF.")
            )
        }
        if (from > range.pageCount) {
            return Result(
                "",
                range.pageCount,
                "This PDF has ${range.pageCount} pages; page $from does not exist. " +
                    "Ask for a page between 1 and ${range.pageCount}."
            )
        }
        val out = StringBuilder()
        val first = from.coerceIn(1, range.pageCount)
        val last = to.coerceIn(first, range.pageCount)
        out.append(file.name).append(" · ").append(range.pageCount).append(" pages · ")
        out.append("showing ").append(first).append('-').append(last).append('\n')
        var undecoded = false
        for (block in range.blocks) {
            if (block !is dev.musaed.app.data.extract.Block.Page) continue
            out.append("--- page ").append(block.number).append(" ---\n")
            out.append(cut(block.text, charsPerPage)).append('\n')
        }
        if (range.status != ExtractionStatus.OK) {
            undecoded = true
        }
        if (undecoded) {
            out.append("[partly read: ").append(range.reason ?: "some characters could not be decoded")
                .append("]\n")
        }
        if (last < range.pageCount) {
            out.append("next page range: from ").append(last + 1).append(" to ")
                .append(minOf(range.pageCount, last + 5)).append('\n')
        }
        return Result(out.toString(), range.pageCount)
    }
}
