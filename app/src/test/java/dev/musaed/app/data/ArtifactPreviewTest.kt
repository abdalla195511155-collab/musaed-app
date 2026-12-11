package dev.musaed.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the viewer is allowed to show for a stored file.
 *
 * The regression this covers: a workbook is a zip, and the viewer read it as text, so the file a
 * finance person most wants to look at came out as a screenful of letters. A workbook now previews
 * as its sheets, a document as its text, and anything else says plainly that it has to be saved
 * and opened elsewhere. Never the bytes rendered as if they were words.
 */
class ArtifactPreviewTest {

    private val xlsxMime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/reconciliation/$name")!!.use { it.readBytes() }

    @Test
    fun `a workbook previews as its sheets, not as the letters inside the zip`() {
        val preview = ArtifactPreviews.of(
            "gl-september-2026.xlsx",
            xlsxMime,
            resource("gl-september-2026.xlsx")
        )

        assertTrue("a workbook has to preview as a workbook, got: $preview", preview is ArtifactPreview.Workbook)
        val workbook = preview as ArtifactPreview.Workbook
        assertTrue("the workbook has at least one sheet", workbook.sheets.isNotEmpty())
        workbook.sheets.forEach { sheet ->
            assertTrue("every sheet is named", sheet.name.isNotBlank())
            assertTrue("every sheet has rows to show", sheet.rows.isNotEmpty())
            assertTrue("no sheet claims more rows than it has", sheet.rowCount >= sheet.rows.size)
        }
        val first = workbook.sheets.first()
        assertTrue(
            "the first rows are real cell values, not zip bytes: ${first.rows.take(2)}",
            first.rows.flatten().any { cell -> cell.any { it.isLetterOrDigit() } }
        )
        assertFalse(
            "the preview must not be the raw archive",
            first.rows.flatten().any { it.contains("PK\u0003\u0004") }
        )
    }

    @Test
    fun `a pdf previews as its text`() {
        val preview = ArtifactPreviews.of(
            "statement-september-2026.pdf",
            "application/pdf",
            resource("statement-september-2026.pdf")
        )

        assertTrue("a PDF has text to show, got: $preview", preview is ArtifactPreview.Text)
        assertTrue((preview as ArtifactPreview.Text).text.length > 500)
    }

    @Test
    fun `a csv previews as text with its rows`() {
        val bytes = "date,description,amount\n2026-11-09,Supplier payment,-1450.75\n".toByteArray()

        val preview = ArtifactPreviews.of("matched.csv", "text/csv", bytes)

        assertTrue(preview is ArtifactPreview.Text)
        assertTrue((preview as ArtifactPreview.Text).text.contains("Supplier payment"))
    }

    @Test
    fun `a format the app cannot read says so instead of showing bytes`() {
        val bytes = byteArrayOf(0x00, 0x01, 0x02, 0x00, 0x03, 0x00)

        val preview = ArtifactPreviews.of("thing.bin", "application/octet-stream", bytes)

        assertTrue("an unreadable file is a Binary preview, got: $preview", preview is ArtifactPreview.Binary)
        assertTrue((preview as ArtifactPreview.Binary).note.isNotBlank())
    }

    @Test
    fun `an empty file says it is empty`() {
        val preview = ArtifactPreviews.of("empty.csv", "text/csv", ByteArray(0))

        assertTrue(preview is ArtifactPreview.Binary)
        assertTrue((preview as ArtifactPreview.Binary).note.isNotBlank())
    }
}
