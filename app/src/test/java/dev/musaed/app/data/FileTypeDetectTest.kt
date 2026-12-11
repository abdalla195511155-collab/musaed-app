package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Type detection from the bytes. The interesting cases are the ones where the name lies and the
 * ones where the file was cut in half on the way in.
 */
class FileTypeDetectTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(bytes: ByteArray, name: String = "sample.bin"): File =
        File(tmp.root, name).apply { writeBytes(bytes) }

    private fun detect(bytes: ByteArray, name: String = "sample.bin"): FileKind = FileTypeDetect.detect(file(bytes, name))

    private fun mime(bytes: ByteArray, name: String = "sample.bin"): String =
        (detect(bytes, name) as? FileKind.Ok)?.mime ?: error("expected a type, got ${detect(bytes, name)}")

    private fun reason(bytes: ByteArray): String =
        (detect(bytes) as? FileKind.Corrupt)?.reason ?: error("expected a corrupt verdict")

    // ---- the formats the app actually receives ------------------------------------------------

    @Test
    fun `a pdf is a pdf`() {
        assertEquals("application/pdf", mime(pdf()))
    }

    @Test
    fun `a png is a png`() {
        assertEquals("image/png", mime(png()))
    }

    @Test
    fun `a jpeg is a jpeg`() {
        assertEquals("image/jpeg", mime(jpeg()))
    }

    @Test
    fun `the name does not decide the type`() {
        // A PDF saved with an image extension is still a PDF: only the bytes are believed.
        assertEquals("application/pdf", mime(pdf(), name = "scan.png"))
    }

    @Test
    fun `a docx is recognised by its archive contents`() {
        assertEquals(FileTypeDetect.DOCX, mime(zip("word/document.xml" to "<w/>")))
    }

    @Test
    fun `an xlsx is recognised by its archive contents`() {
        assertEquals(FileTypeDetect.XLSX, mime(zip("xl/workbook.xml" to "<w/>")))
    }

    @Test
    fun `a plain zip stays a zip`() {
        assertEquals("application/zip", mime(zip("notes/readme.txt" to "hi")))
    }

    @Test
    fun `text is text`() {
        assertEquals("text/plain", mime("كشف الحساب\n1,200.50\n".toByteArray()))
    }

    @Test
    fun `unknown binary is octet-stream, not a crash`() {
        assertEquals("application/octet-stream", mime(byteArrayOf(0x00, 0x01, 0x02, 0x03, 0x7F)))
    }

    // ---- the corrupt cases --------------------------------------------------------------------

    @Test
    fun `an empty file is refused with a reason`() {
        assertTrue(reason(ByteArray(0)).contains("فاضي"))
    }

    @Test
    fun `a pdf that was cut before its end is refused`() {
        val cut = pdf().copyOf(pdf().size - 6)
        assertTrue(reason(cut).contains("PDF"))
    }

    @Test
    fun `a truncated jpeg is refused`() {
        val cut = jpeg().copyOf(jpeg().size - 4)
        assertTrue(reason(cut).contains("JPEG"))
    }

    @Test
    fun `a png without its header chunk is refused`() {
        val broken = png().copyOf(14).also { it[12] = 0x00 }
        assertTrue(reason(broken).contains("PNG"))
    }

    @Test
    fun `a zip that stops in the middle is refused`() {
        val cut = zip("word/document.xml" to "<w>text</w>").copyOf(30)
        assertTrue(reason(cut).contains("تالف"))
    }

    @Test
    fun `every reason is written in Arabic for the user`() {
        val reasons = listOf(reason(ByteArray(0)), reason(zip("a" to "b").copyOf(10)))
        reasons.forEach { text -> assertTrue("not Arabic: $text", text.any { it in '\u0600'..'\u06FF' }) }
    }

    // ---- fixtures ----------------------------------------------------------------------------

    private fun pdf(): ByteArray =
        "%PDF-1.4\n1 0 obj\n<< /Length 20 >>\nstream\nBT (hello) Tj ET\nendstream\n%%EOF\n".toByteArray()

    private fun png(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        out.write(byteArrayOf(0x00, 0x00, 0x00, 0x0D))
        out.write("IHDR".toByteArray())
        out.write(ByteArray(13) { 0x01 })
        out.write(byteArrayOf(0x00, 0x00, 0x00, 0x00))
        out.write("IEND".toByteArray())
        return out.toByteArray()
    }

    private fun jpeg(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))
        out.write(ByteArray(64) { 0x11 })
        out.write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        return out.toByteArray()
    }

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
