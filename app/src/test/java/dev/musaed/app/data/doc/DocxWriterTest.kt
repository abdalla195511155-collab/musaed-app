package dev.musaed.app.data.doc

import dev.musaed.app.data.extract.ExtractionStatus
import dev.musaed.app.data.extract.TextExtraction
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Word document a report is written as.
 *
 * Word shapes Arabic itself, so the only thing this file has to get right is the direction: a
 * paragraph marked `<w:bidi/>`, runs marked as complex script, and a table marked `<w:bidiVisual/>`
 * so its first column is the rightmost one. A document that opens is not the same as a document
 * that reads, and these tests are about the second one.
 */
class DocxWriterTest {

    private val body = """
        # تقرير التسوية البنكية
        ## الملخص التنفيذي
        إجمالي الإيرادات 1,234,567.89 ريال، والصافي 246,913.57 ريال.

        - رصيد البنك 1,234,567.89 ريال

        | البند | المبلغ (ريال) |
        | --- | --- |
        | إيرادات المبيعات | 1,234,567.89 |
    """.trimIndent()

    private fun parts(content: String = body): Map<String, String> {
        val bytes = DocxWriter.write(DocContent.parse(content), "")
        val entries = HashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
            }
        }
        return entries
    }

    @Test
    fun `the package has the parts word needs`() {
        val entries = parts()
        for (name in listOf(
            "[Content_Types].xml",
            "_rels/.rels",
            "word/document.xml",
            "word/_rels/document.xml.rels",
            "word/styles.xml",
            "word/footer1.xml"
        )) {
            assertTrue("the package is missing $name", entries.containsKey(name))
        }
    }

    @Test
    fun `every arabic paragraph is a right-to-left paragraph`() {
        val document = parts()["word/document.xml"].orEmpty()
        assertTrue("the paragraph direction is set", document.contains("<w:bidi/>"))
        assertTrue("the runs are complex script", document.contains("<w:rtl/>"))
        assertTrue("and the paragraph is aligned to the right", document.contains("w:val=\"right\""))
    }

    @Test
    fun `a table reads from the right`() {
        val document = parts()["word/document.xml"].orEmpty()
        assertTrue("the table's columns are laid out right to left", document.contains("<w:bidiVisual/>"))
        assertTrue("its header row repeats on every page it runs onto", document.contains("<w:tblHeader/>"))
    }

    @Test
    fun `a heading keeps with the text under it`() {
        val document = parts()["word/document.xml"].orEmpty()
        val styles = parts()["word/styles.xml"].orEmpty()
        assertTrue("the heading is a heading", document.contains("w:val=\"Heading1\""))
        assertTrue("and the style forbids leaving it alone at a page foot", styles.contains("<w:keepNext/>"))
    }

    @Test
    fun `the footer carries the page number`() {
        val footer = parts()["word/footer1.xml"].orEmpty()
        assertTrue("the page number is a field, not a typed number", footer.contains("PAGE"))
        assertTrue("and the count of pages too", footer.contains("NUMPAGES"))
        assertTrue("the footer reads right to left like the document", footer.contains("<w:bidi/>"))
    }

    @Test
    fun `a date is held together so word does not reverse it`() {
        val document = parts("تمت المراجعة في 2026-12-15 الساعة 14:30.")["word/document.xml"].orEmpty()
        assertTrue("a left-to-right mark on each side of the date", document.contains("\u200E2026-12-15\u200E"))
    }

    @Test
    fun `the text comes back out in the order it was written`() {
        val bytes = DocxWriter.write(DocContent.parse(body), "")
        val mime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        val result = TextExtraction.extract(bytes, mime, "report.docx")

        assertEquals("the document has to be readable: ${result.reason}", ExtractionStatus.OK, result.status)
        assertTrue("the heading came back: ${result.text.take(160)}", result.text.contains("تقرير التسوية البنكية"))
        assertTrue("the prose came back", result.text.contains("إجمالي الإيرادات"))
        assertTrue("the figure came back unchanged", result.text.contains("1,234,567.89"))
        assertTrue("the table came back", result.text.contains("إيرادات المبيعات"))
    }
}
