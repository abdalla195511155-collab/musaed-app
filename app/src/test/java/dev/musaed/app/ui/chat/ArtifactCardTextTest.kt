package dev.musaed.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The line under a file's name, and the tile beside it.
 *
 * The frame says `24 ك.ب · XLSX · Spreadsheet`, in that order, on both the file card in the answer
 * and the chip in the composer. This is the one place that wording is decided.
 */
class ArtifactCardTextTest {

    private val xlsx = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    @Test
    fun `a spreadsheet reads as size, format, kind`() {
        assertEquals(
            "24 ك.ب · XLSX · Spreadsheet",
            ArtifactCardText.meta("تقرير المطابقة يناير 2026.xlsx", 24_576, xlsx)
        )
    }

    @Test
    fun `a size that is not whole kilobytes keeps one decimal`() {
        assertEquals("1.5 ك.ب", ArtifactCardText.size(1_536))
        assertEquals("84 ك.ب", ArtifactCardText.size(86_016))
        assertEquals("2.0 م.ب", ArtifactCardText.size(2_097_152))
        assertEquals("512 بايت", ArtifactCardText.size(512))
    }

    @Test
    fun `the kind comes from the extension first`() {
        assertEquals("Spreadsheet", ArtifactCardText.kind("ledger.xlsx"))
        assertEquals("Spreadsheet", ArtifactCardText.kind("export.csv"))
        assertEquals("PDF", ArtifactCardText.kind("statement.pdf"))
        assertEquals("Document", ArtifactCardText.kind("notes.docx"))
        assertEquals("Presentation", ArtifactCardText.kind("deck.pptx"))
        assertEquals("Image", ArtifactCardText.kind("chart.png"))
        assertEquals("", ArtifactCardText.kind("archive.zip"))
    }

    @Test
    fun `a kind that is the format's own name is said once`() {
        assertEquals("82 ك.ب · PDF", ArtifactCardText.meta("sep.pdf", 83_968, "application/pdf"))
        // The other two that could collide do not: the kind is a word, not the extension.
        assertEquals("12 ك.ب · XLS · Spreadsheet", ArtifactCardText.meta("gl.xls", 12_288))
        assertEquals("9 ك.ب · DOC · Document", ArtifactCardText.meta("letter.doc", 9_216))
    }

    @Test
    fun `a file with no size or no extension still reads`() {
        assertEquals("XLSX · Spreadsheet", ArtifactCardText.meta("report.xlsx", 0))
        assertEquals("24 ك.ب", ArtifactCardText.meta("noextension", 24_576))
    }

    @Test
    fun `the green tile is for spreadsheets only`() {
        assertTrue(ArtifactCardText.isSpreadsheet("كشف البنك يناير 2026.xlsx"))
        assertTrue(ArtifactCardText.isSpreadsheet("ledger.csv"))
        assertFalse(ArtifactCardText.isSpreadsheet("statement.pdf"))
        assertFalse(ArtifactCardText.isSpreadsheet("photo.jpg"))
    }
}
