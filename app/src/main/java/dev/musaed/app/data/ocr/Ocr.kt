package dev.musaed.app.data.ocr

import android.graphics.Bitmap

/**
 * Reading text out of a picture of a page.
 *
 * A statement that arrives as a scan or a phone photo carries no text layer, so everything the
 * platform does with a file (preview, index, search, a skill over it) has nothing to work from
 * until something reads the pixels. This is that something, on the device, with no network.
 *
 * The whole path is measured, not assumed: `docs/OCR.md` carries the accuracy figures this engine
 * produced on a statement page, and the test that produces them is `OcrAccuracyTest`.
 */
data class OcrPage(
    /** Page number inside the file, zero-based. */
    val index: Int,
    val text: String,
    /** The same reading with word boxes, when the engine can give it. Empty otherwise. */
    val hocr: String = "",
    /** How long reading this page took, in milliseconds. */
    val ms: Long = 0
)

data class OcrDocument(
    val pages: List<OcrPage>,
    val engine: String,
    /** True when the file held more pages than the caller allowed. */
    val truncated: Boolean = false
) {
    val text: String get() = pages.joinToString("\n\n") { it.text.trim() }
    val isEmpty: Boolean get() = text.isBlank()
    val totalMs: Long get() = pages.sumOf { it.ms }
}

/** What came of asking for the text of a file. */
sealed interface OcrOutcome {
    /** The engine ran. [document] may still be empty, which means it read the page and found nothing. */
    data class Read(val document: OcrDocument) : OcrOutcome

    /** A format this engine does not read. Says which, so a caller never reports silence as success. */
    data class Unsupported(val reason: String) : OcrOutcome

    /** The engine was asked and failed. The reason is for the user, in their words, upstream. */
    data class Failed(val reason: String) : OcrOutcome
}

/** An offline text recognizer. One instance at a time: the engines behind this are not thread safe. */
interface OcrEngine {
    val name: String
    fun read(bitmap: Bitmap, index: Int = 0): OcrPage
    fun close()
}
