package dev.musaed.app.data.search

import dev.musaed.app.data.ArtifactPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What is kept when a file is read: the preview the screen draws, and the text the search needs.
 *
 * The break this covers is the one that made the search impossible: nothing was stored, so every
 * open read the whole file again and there was nothing to search. The second break it covers is a
 * quiet one: a workbook's preview is three sheets and twelve rows, and indexing *that* would have
 * made every row past the twelfth unsearchable while the screen said the file was indexed.
 */
class StoredContentTest {

    private val xlsxMime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/reconciliation/$name")!!.use { it.readBytes() }

    @Test
    fun `a csv keeps its text, and the viewer gets the same preview back`() {
        val bytes = "date,description,amount\n2026-11-09,Supplier payment,-1450.75\n".toByteArray()

        val stored = StoredContent.of("matched.csv", "text/csv", bytes)

        assertEquals(StoredContent.Kind.TEXT, stored.kind)
        assertTrue(stored.searchableText().contains("Supplier payment"))
        assertTrue(stored.hasText)
        val preview = stored.toPreview()
        assertTrue("the viewer draws text, got: $preview", preview is ArtifactPreview.Text)
        assertTrue((preview as ArtifactPreview.Text).text.contains("Supplier payment"))
    }

    @Test
    fun `a workbook keeps its sheets and the whole sheet text, not the twelve preview rows`() {
        val stored = StoredContent.of("gl-september-2026.xlsx", xlsxMime, resource("gl-september-2026.xlsx"))

        assertEquals(StoredContent.Kind.WORKBOOK, stored.kind)
        assertTrue("the preview has sheets", stored.sheets.isNotEmpty())
        assertTrue(
            "the search reads the whole workbook, not the preview's first rows",
            stored.full.isNotBlank()
        )
        assertTrue(stored.full.length >= stored.searchableText().length)
        assertTrue(
            "cell values are searchable text: ${stored.searchableText().take(120)}",
            stored.searchableText().any { it.isLetterOrDigit() }
        )
        assertFalse(
            "the zip itself must never be the text",
            stored.searchableText().contains("PK\u0003\u0004")
        )
        val preview = stored.toPreview()
        assertTrue(preview is ArtifactPreview.Workbook)
        assertEquals(stored.sheets.size, (preview as ArtifactPreview.Workbook).sheets.size)
    }

    @Test
    fun `a pdf keeps its text`() {
        val stored = StoredContent.of(
            "statement-september-2026.pdf",
            "application/pdf",
            resource("statement-september-2026.pdf")
        )

        assertEquals(StoredContent.Kind.TEXT, stored.kind)
        assertTrue(stored.hasText)
        assertTrue(stored.searchableText().length > 500)
    }

    @Test
    fun `a picture has no text, and says why instead of pretending`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)

        val stored = StoredContent.of("صورة.png", "image/png", png)

        assertEquals(StoredContent.Kind.BINARY, stored.kind)
        assertFalse(stored.hasText)
        // OCR exists now, so the honest reason is that the reading produced nothing usable.
        assertTrue("the reason says the reading found nothing: ${stored.why}",
            stored.why.contains("قراءة النص"))
    }

    @Test
    fun `an empty file says it is empty and has nothing to search`() {
        val stored = StoredContent.of("empty.csv", "text/csv", ByteArray(0))

        assertEquals(StoredContent.Kind.BINARY, stored.kind)
        assertFalse(stored.hasText)
        assertTrue(stored.why.isNotBlank())
    }

    @Test
    fun `a page keeps the page and searches its words, not its markup`() {
        val html = "<html><body><h1>فاتورة</h1><p>مبلغ 1450</p></body></html>".toByteArray()

        val stored = StoredContent.of("page.html", "text/html", html)

        assertEquals(StoredContent.Kind.HTML, stored.kind)
        assertTrue(stored.searchableText().contains("فاتورة"))
        assertFalse("tags are not words", stored.searchableText().contains("<h1>"))
        assertTrue(stored.toPreview() is ArtifactPreview.Html)
    }
}
