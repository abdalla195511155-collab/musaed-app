package dev.musaed.app.data.doc

import dev.musaed.app.data.extract.Block
import dev.musaed.app.data.extract.ExtractionStatus
import dev.musaed.app.data.extract.TextExtraction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The PDF a report is written as, and what can be read back out of it.
 *
 * Three things have to be true of the file itself, and none of them can be seen in a screenshot: it
 * is a PDF a reader will open, the font that draws the Arabic is inside it, and the text is mapped
 * back to the characters that were written, so the app's own preview shows the report instead of a
 * page of nothing. The rest of these tests are about the layout: pages, a table that runs over, and
 * a heading that is never left at the foot of a page.
 */
class PdfWriterTest {

    private val body = """
        # تقرير التسوية البنكية
        @ العميل: شركة النور للتجارة
        @ الفترة: من 2026-12-01 إلى 2026-12-31

        ## الملخص التنفيذي
        إجمالي الإيرادات 1,234,567.89 ريال، والمصروفات 987,654.32 ريال، والصافي 246,913.57 ريال.

        - رصيد البنك 1,234,567.89 ريال
        - رصيد الدفتر 1,234,567.89 ريال

        | البند | المبلغ (ريال) | النسبة |
        | --- | --- | --- |
        | إيرادات المبيعات | 1,234,567.89 | 78% |
        | مصروفات التشغيل | 987,654.32 | 62% |
    """.trimIndent()

    private fun pdf(content: String = body, title: String = ""): ByteArray =
        PdfWriter.write(DocContent.parse(content), title, DocFonts.bundled)

    @Test
    fun `the file is a pdf a reader will open`() {
        val bytes = pdf()
        val head = String(bytes, 0, 8, Charsets.US_ASCII)
        val tail = String(bytes, bytes.size - 8, 8, Charsets.US_ASCII)
        assertTrue("it starts like a PDF: $head", head.startsWith("%PDF-1.4"))
        assertTrue("and ends where a PDF ends: $tail", tail.contains("%%EOF"))
        assertTrue("with a cross-reference table", String(bytes, Charsets.ISO_8859_1).contains("startxref"))
    }

    @Test
    fun `the font that draws the arabic is inside the file`() {
        val text = String(pdf(), Charsets.ISO_8859_1)
        assertTrue("a font file is embedded, not named", text.contains("/FontFile2"))
        assertTrue("the text is a CID font's glyph numbers", text.contains("/Subtype /CIDFontType2"))
        assertTrue("with a map back to the characters", text.contains("/ToUnicode"))
        assertTrue("and the glyphs are identified the same way in both", text.contains("/CIDToGIDMap /Identity"))
    }

    @Test
    fun `the arabic and its figures can be read back out of the pdf`() {
        val result = TextExtraction.extract(pdf(), "application/pdf", "report.pdf")
        assertEquals("the reader has to be able to read the whole page: ${result.reason}", ExtractionStatus.OK, result.status)
        assertTrue("the title came back: ${result.text.take(120)}", result.text.contains("التسوية"))
        assertTrue("a figure came back unchanged: ${result.text.take(200)}", result.text.contains("1,234,567.89"))
        assertTrue("the date came back in its own order", result.text.contains("2026-12-01"))
    }

    @Test
    fun `a table that runs over repeats its header on the next page`() {
        val rows = (1..60).joinToString("\n") { index ->
            "| بند المصروف رقم $index | ${1000 + index},50 | ${index}% |"
        }
        val content = """
            # جدول تفصيلي
            | بند المصروف | المبلغ (ريال) | النسبة |
            | --- | --- | --- |
            $rows
        """.trimIndent()

        val result = TextExtraction.extract(pdf(content), "application/pdf", "report.pdf")
        val pages = result.blocks.filterIsInstance<Block.Page>()

        assertTrue("the table is longer than one page, got ${pages.size} page(s)", pages.size >= 2)
        pages.forEach { page ->
            assertTrue(
                "every page of the table carries the header row: page ${page.number} was " +
                    page.text.take(120),
                page.text.contains("بند المصروف")
            )
        }
    }

    @Test
    fun `a heading is never the last thing on a page`() {
        // Paragraphs that end a page just above its foot, then a heading: the heading has to move
        // to the next page rather than sit alone at the bottom of this one.
        val filler = (1..40).joinToString("\n\n") { index ->
            "الفقرة رقم $index: نص توضيحي طويل بما يكفي ليملأ سطرين من الصفحة، حتى يصل آخر سطر " +
                "فيها إلى أسفلها تماماً ويأتي بعده عنوان."
        }
        val content = "$filler\n\n## عنوان جديد\nالفقرة التي تحت العنوان."
        val result = TextExtraction.extract(pdf(content), "application/pdf", "report.pdf")
        val pages = result.blocks.filterIsInstance<Block.Page>()
        assertTrue("more than one page", pages.size >= 2)
        for (page in pages) {
            val lastLine = page.text.lines().map { it.trim() }.lastOrNull { it.isNotEmpty() }.orEmpty()
            assertTrue(
                "page ${page.number} ends with the heading, which is the orphan this prevents: $lastLine",
                lastLine != "عنوان جديد"
            )
        }
    }

    @Test
    fun `a report of one paragraph is one page`() {
        val result = TextExtraction.extract(pdf("سطر واحد فقط."), "application/pdf", "one.pdf")
        assertEquals(1, result.blocks.filterIsInstance<Block.Page>().size)
    }
}
