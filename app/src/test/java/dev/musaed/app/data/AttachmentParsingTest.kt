package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Tests for the on-device file readers: no Android framework involved. */
class AttachmentParsingTest {

    @Test
    fun `pdf text is extracted from a plain content stream`() {
        val pdf = pdfWithContent("BT /F1 12 Tf 72 712 Td (Hello World) Tj ET")
        val text = PdfText.extract(pdf)
        assertTrue("expected the text, got: '$text'", text.contains("Hello World"))
    }

    @Test
    fun `pdf split text runs are joined`() {
        val pdf = pdfWithContent("BT (Hel) Tj (lo) Tj ET")
        assertEquals("Hello", PdfText.extract(pdf).trim())
    }

    @Test
    fun `pdf escapes are decoded`() {
        val pdf = pdfWithContent("BT (line one \\(kept\\) \\\\ ok) Tj ET")
        assertTrue(PdfText.extract(pdf).contains("line one (kept) \\ ok"))
    }

    @Test
    fun `pdf without a text layer returns empty`() {
        val pdf = "%PDF-1.4\n1 0 obj\n<< /Length 0 >>\nstream\n\nendstream\n%%EOF"
            .toByteArray(Charsets.ISO_8859_1)
        assertEquals("", PdfText.extract(pdf))
    }

    @Test
    fun `docx paragraphs are extracted in order`() {
        val xml = """<?xml version="1.0"?><w:document><w:body>
            <w:p><w:r><w:t>First line</w:t></w:r></w:p>
            <w:p><w:r><w:t>Second &amp; last</w:t></w:r></w:p>
        </w:body></w:document>"""
        val text = Ooxml.extract(zipOf(mapOf("word/document.xml" to xml)), "docx")
        assertEquals("First line\nSecond & last", text)
    }

    @Test
    fun `pptx slides are extracted and labelled`() {
        val slide = """<p:sld><p:cSld><p:spTree>
            <a:p><a:r><a:t>Quarterly numbers</a:t></a:r></a:p>
        </p:spTree></p:cSld></p:sld>"""
        val text = Ooxml.extract(zipOf(mapOf("ppt/slides/slide1.xml" to slide)), "pptx")
        assertTrue(text.contains("Quarterly numbers"))
    }

    @Test
    fun `xlsx shared strings are extracted`() {
        val xml = """<sst><si><t>Revenue</t></si><si><t>Costs</t></si></sst>"""
        val text = Ooxml.extract(zipOf(mapOf("xl/sharedStrings.xml" to xml)), "xlsx")
        assertTrue(text.contains("Revenue"))
        assertTrue(text.contains("Costs"))
    }

    @Test
    fun `office file with nothing readable returns empty`() {
        assertEquals("", Ooxml.extract(zipOf(mapOf("other.xml" to "<x/>")), "docx"))
    }

    @Test
    fun `file sizes are human readable`() {
        assertEquals("512 B", humanSize(512))
        assertEquals("2 KB", humanSize(2048))
        assertEquals("1.5 MB", humanSize(1024L * 1024L * 3 / 2))
    }

    private fun pdfWithContent(content: String): ByteArray = buildString {
        append("%PDF-1.4\n1 0 obj\n<< /Length ")
        append(content.length)
        append(" >>\nstream\n")
        append(content)
        append("\nendstream\nendobj\ntrailer\n<<>>\n%%EOF")
    }.toByteArray(Charsets.ISO_8859_1)

    private fun zipOf(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
