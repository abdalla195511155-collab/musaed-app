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
        assertTrue("and the paragraph says where it starts", document.contains("<w:jc w:val=\"start\"/>"))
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
        assertTrue("the heading forbids being left alone at a page foot", document.contains("<w:keepNext/>"))
        assertTrue("and carries its own outline level", document.contains("<w:outlineLvl w:val=\"0\"/>"))
        assertTrue("and is bold and larger than the body", document.contains("<w:sz w:val=\"34\"/>"))
    }

    /**
     * The alignment is written on the paragraph, not inherited from a style.
     *
     * LibreOffice drew every heading at the left margin while the body was right-aligned, because a
     * heading was a style reference and the paragraph's own `w:jc` was ignored for it. Word, WPS and
     * Google Docs each decide for themselves what a style means; the paragraph's own alignment is
     * not a matter of interpretation.
     */
    @Test
    fun `every right-to-left paragraph says where it is aligned`() {
        val document = parts()["word/document.xml"].orEmpty()
        val paragraphs = document.split("<w:p>").drop(1)
        assertTrue("the document has paragraphs", paragraphs.isNotEmpty())
        for (paragraph in paragraphs) {
            val properties = paragraph.substringBefore("</w:pPr>")
            if (!properties.contains("<w:bidi/>")) continue
            assertTrue(
                "a right-to-left paragraph with no alignment of its own: ${paragraph.take(160)}",
                properties.contains("<w:jc w:val=\"start\"/>")
            )
        }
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
