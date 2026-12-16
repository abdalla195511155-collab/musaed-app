package dev.musaed.app

import dev.musaed.app.data.ocr.OcrDocument
import dev.musaed.app.data.ocr.OcrOutcome
import dev.musaed.app.data.ocr.OcrPage
import dev.musaed.app.data.ocr.ScanReader
import dev.musaed.app.data.ocr.ScanReading
import dev.musaed.app.data.search.StoredContent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * What the file pipeline does with a scan, without a device: the decisions, not the pixels.
 *
 * A document that read its own text is never touched. A picture or a PDF that read nothing is
 * handed to the recognizer, and what comes back is kept only as far as [OcrGate] allows.
 */
class ScanReadingTest {

    private val statementPage = """
        01/09/2026 رصيد افتتاحي 18,420.00
        02/09/2026 تحويل وارد من شركة النور 5,000.00 23,420.00
        03/09/2026 شراء نقاط بيع، بنده 1,250.75 22,169.25
        الرصيد الختامي: 29,660.55
    """.trimIndent()

    private fun reader(outcome: OcrOutcome): ScanReader = ScanReader { _, _ -> outcome }

    private fun pdfFile(): File = File.createTempFile("scan", ".pdf").apply {
        writeBytes(ByteArray(64) { 1 })
        deleteOnExit()
    }

    private val noTextPdf = StoredContent(
        kind = StoredContent.Kind.BINARY,
        note = "مفيش نص.",
        why = "مفيش نص اتقرا من الـPDF."
    )

    @Test
    fun aDocumentWithItsOwnTextIsNeverReplaced() = runBlocking {
        val existing = StoredContent(kind = StoredContent.Kind.TEXT, text = "نص الملف الأصلي")
        val result = ScanReading.content(
            existing = existing,
            scanner = reader(OcrOutcome.Failed("should not have been called")),
            file = pdfFile(),
            mime = "application/pdf",
            name = "كشف.pdf"
        )
        assertEquals(existing, result)
    }

    @Test
    fun aFormatThisCannotReadIsLeftAlone() = runBlocking {
        val existing = StoredContent(kind = StoredContent.Kind.BINARY, why = "نوع مش بيتقرا")
        val result = ScanReading.content(
            existing = existing,
            scanner = reader(OcrOutcome.Failed("should not have been called")),
            file = File("x.xlsx"),
            mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            name = "ورقة.xlsx"
        )
        assertEquals(existing, result)
    }

    @Test
    fun aReadablePageBecomesTheTextOfTheFile() = runBlocking {
        val outcome = OcrOutcome.Read(
            OcrDocument(
                pages = listOf(OcrPage(index = 0, text = statementPage, ms = 1200)),
                engine = "test"
            )
        )
        val result = ScanReading.content(noTextPdf, reader(outcome), pdfFile(), "application/pdf", "كشف.pdf")
        assertEquals(StoredContent.Kind.TEXT, result.kind)
        assertTrue(result.hasText)
        assertTrue(result.text.contains("29,660.55"))
        assertTrue(result.why.isEmpty())
    }

    @Test
    fun aBlurredPageIsNotStoredAndSaysSo() = runBlocking {
        val outcome = OcrOutcome.Read(
            OcrDocument(pages = listOf(OcrPage(index = 0, text = "wien ‏ا‎ 14;05jl sc")), engine = "test")
        )
        val result = ScanReading.content(noTextPdf, reader(outcome), pdfFile(), "application/pdf", "كشف.pdf")
        assertFalse(result.hasText)
        assertTrue(result.why.isNotBlank())
    }

    @Test
    fun oneGoodPageAmongBadOnesIsKeptAndTheGapIsStated() = runBlocking {
        val outcome = OcrOutcome.Read(
            OcrDocument(
                pages = listOf(
                    OcrPage(index = 0, text = statementPage),
                    OcrPage(index = 1, text = "wien ‏ا‎ 14;05jl sc")
                ),
                engine = "test"
            )
        )
        val result = ScanReading.content(noTextPdf, reader(outcome), pdfFile(), "application/pdf", "كشف.pdf")
        assertEquals(StoredContent.Kind.TEXT, result.kind)
        assertTrue(result.hasText)
        assertTrue("the dropped page must be stated", result.why.isNotBlank())
    }

    @Test
    fun anEngineFailureIsSaidInTheFilesReason() = runBlocking {
        val result = ScanReading.content(
            noTextPdf,
            reader(OcrOutcome.Failed("مقدرتش أشغّل قارئ النص")),
            pdfFile(),
            "application/pdf",
            "كشف.pdf"
        )
        assertFalse(result.hasText)
        assertTrue(result.why.contains("قارئ النص"))
    }

    @Test
    fun aPictureIsHandedToTheRecognizer() = runBlocking {
        val outcome = OcrOutcome.Read(
            OcrDocument(pages = listOf(OcrPage(index = 0, text = statementPage)), engine = "test")
        )
        val image = File.createTempFile("photo", ".jpg").apply {
            writeBytes(ByteArray(64) { 1 })
            deleteOnExit()
        }
        val result = ScanReading.content(
            StoredContent(kind = StoredContent.Kind.BINARY, why = "صورة"),
            reader(outcome),
            image,
            "image/jpeg",
            "صورة.jpg"
        )
        assertTrue(result.hasText)
    }
}
