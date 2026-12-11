package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * The ingestion path with the Android part left out: the same code the app runs, driven with
 * bytes instead of a content URI. The instrumented test covers the URI path itself.
 */
class FileIngestorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var records: FileRecordStore
    private lateinit var content: ContentStore
    private lateinit var ingestor: FileIngestor

    private fun fresh() {
        records = FileRecordStore(File(tmp.root, "files.json"))
        content = ContentStore(File(tmp.root, "store"))
        ingestor = FileIngestor(records, content)
    }

    private fun ingest(name: String, bytes: ByteArray) =
        ingestor.ingest(name) { ByteArrayInputStream(bytes) }

    private fun pdf(text: String = "hello"): ByteArray =
        "%PDF-1.4\nstream\nBT ($text) Tj ET\nendstream\n%%EOF\n".toByteArray()

    @Test
    fun `three files at once become three ready records`() {
        fresh()

        val results = listOf(
            ingest("كشف.pdf", pdf("one")),
            ingest("صورة.png", png()),
            ingest("ملاحظات.txt", "سطر أول\nسطر تاني\n".toByteArray())
        )

        assertEquals(3, results.size)
        assertTrue(results.all { it.isReady })
        assertEquals(listOf("application/pdf", "image/png", "text/plain"), results.map { it.mime })
        assertEquals(3, records.all().size)
        assertEquals(3, content.blobCount())
        results.forEach { record ->
            assertEquals(FileStatus.READY, record.status)
            assertTrue(record.storagePath.isNotEmpty())
            assertTrue(File(record.storagePath).isFile)
        }
    }

    @Test
    fun `the same bytes twice are one blob and two records pointing at it`() {
        fresh()

        val first = ingest("كشف.pdf", pdf("same"))
        val second = ingest("نسخة تانية.pdf", pdf("same"))

        assertEquals(1, content.blobCount())
        assertEquals(first.sha256, second.sha256)
        assertEquals(first.storagePath, second.storagePath)
        assertNotEquals(first.id, second.id)
        assertEquals(2, records.all().size)
    }

    @Test
    fun `a corrupt file fails alone while the others still succeed`() {
        fresh()
        val truncatedZip = zipOf("word/document.xml").copyOf(24)

        val results = listOf(
            ingest("سليم.pdf", pdf()),
            ingest("تالف.docx", truncatedZip),
            ingest("كمان سليم.txt", "تمام".toByteArray())
        )

        assertEquals(FileStatus.READY, results[0].status)
        assertEquals(FileStatus.FAILED, results[1].status)
        assertEquals(FileStatus.READY, results[2].status)

        val failed = results[1]
        assertTrue("the reason should be Arabic: '${failed.failureReason}'",
            failed.failureReason.any { it in '\u0600'..'\u06FF' })
        assertTrue(failed.storagePath.isEmpty())
        // The refused bytes are not kept, so the store holds only the two good files.
        assertEquals(2, content.blobCount())
        assertEquals(3, records.all().size)
    }

    @Test
    fun `the type comes from the bytes even when the name says otherwise`() {
        fresh()

        val record = ingest("scan.png", pdf())

        assertEquals("application/pdf", record.mime)
        assertEquals("scan.png", record.originalName)
        assertEquals("scan", record.displayName)
    }

    @Test
    fun `a source that cannot be opened becomes a failed record`() {
        fresh()

        val record = ingestor.ingest("مفيش.pdf") { null }

        assertEquals(FileStatus.FAILED, record.status)
        assertTrue(record.failureReason.isNotEmpty())
        assertEquals(0, content.blobCount())
    }

    @Test
    fun `a stream that dies halfway leaves no blob behind`() {
        fresh()
        val broken = object : InputStream() {
            private var served = false
            override fun read(): Int = throw IOException("cut")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (served) throw IOException("cut")
                served = true
                val take = minOf(length, 8)
                for (i in 0 until take) buffer[offset + i] = 0x41
                return take
            }
        }

        val record = ingestor.ingest("ناقص.pdf") { broken }

        assertEquals(FileStatus.FAILED, record.status)
        assertTrue(record.failureReason.any { it in '\u0600'..'\u06FF' })
        assertEquals(0, content.blobCount())
    }

    // ---- fixtures ----------------------------------------------------------------------------

    private fun png(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        out.write(byteArrayOf(0x00, 0x00, 0x00, 0x0D))
        out.write("IHDR".toByteArray())
        out.write(ByteArray(13) { 0x01 })
        return out.toByteArray()
    }

    private fun zipOf(vararg entries: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            entries.forEach { name ->
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write("<x/>".toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
