package dev.musaed.app.data.extract

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The statement the live run is given has to be readable by the app's own extractor.
 *
 * This is the test that was missing. A live run spent 28 Python calls trying to read this document
 * by hand because the app told it the file had no text layer, and the workbook it finally wrote was
 * wrong. The document is generated with drawn text: pdftotext returns 56,963 characters for this
 * exact file. So the check here is the plain one - page count, a character count in the tens of
 * thousands, and figures that are visibly on the page.
 */
class PdfFixtureExtractionTest {

    private fun fixture(name: String): ByteArray {
        val candidates = listOf(
            File("src/androidTest/assets/$name"),
            File("app/src/androidTest/assets/$name")
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("fixture $name not found from ${File(".").absolutePath}")
        return file.readBytes()
    }

    @Test
    fun the_august_statement_yields_its_rows() {
        val result = PdfExtractor.extract(fixture("statement-august-september-2026.pdf"))

        assertTrue(
            "page count was ${result.pageCount}, expected 64. reason=${result.reason}",
            result.pageCount == 64
        )
        assertTrue(
            "text was ${result.text.length} characters, expected tens of thousands. " +
                "status=${result.status} reason=${result.reason}",
            result.text.length > 20_000
        )
        assertTrue(
            "the first page's amounts are missing from the text: ${result.text.take(400)}",
            result.text.contains("643,940.98") && result.text.contains("4,222.37")
        )
        assertTrue(
            "the statement's own header is missing: ${result.text.take(200)}",
            result.text.contains("ACCOUNT STATEMENT")
        )
    }

    @Test
    fun the_september_statement_yields_its_rows() {
        val result = PdfExtractor.extract(fixture("statement-september-2026.pdf"))
        assertTrue(
            "page count was ${result.pageCount}, expected 63. reason=${result.reason}",
            result.pageCount == 63
        )
        assertTrue(
            "text was ${result.text.length} characters, expected tens of thousands. " +
                "reason=${result.reason}",
            result.text.length > 20_000
        )
    }
}
