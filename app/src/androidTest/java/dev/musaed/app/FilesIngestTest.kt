package dev.musaed.app

import dev.musaed.app.data.ArtifactKind
import dev.musaed.app.data.ContentStore
import dev.musaed.app.data.FileExport
import dev.musaed.app.data.FileIngestor
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.FileStatus
import dev.musaed.app.testing.TestFilesProvider
import dev.musaed.app.ui.files.FILES_LIST_TAG
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The ingestion path on a real Android runtime, driven by `content://` URIs the way the picker
 * hands them over, plus the Files screen itself.
 *
 * The records here are written to their own folder under the app's cache so one test cannot
 * colour another; the last test uses the app's own stores to prove the screen shows them.
 */
class FilesIngestTest : AppUiTest() {

    private lateinit var dir: File
    private lateinit var records: FileRecordStore
    private lateinit var content: ContentStore
    private lateinit var ingestor: FileIngestor

    override val startRoute: String get() = "files"

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
        TestFilesProvider.reset()
        dir = File(app.cacheDir, "ingest-test").apply {
            deleteRecursively()
            mkdirs()
        }
        records = FileRecordStore(File(dir, "files.json"))
        content = ContentStore(File(dir, "store"))
        ingestor = FileIngestor(records, content)
    }

    @Test
    fun threeFilesFromContentUrisBecomeThreeCorrectRows() {
        val uris = listOf(
            // The provider claims an image for a PDF: only the bytes may decide the type.
            TestFilesProvider.publish("a", "كشف الحساب.pdf", "image/png", pdf()),
            TestFilesProvider.publish("b", "صورة.png", "image/png", png()),
            TestFilesProvider.publish("c", "ملاحظات.txt", "text/plain", "سطر أول\n".toByteArray())
        )

        val results = runBlocking { ingestor.ingestAll(app, uris) }

        assertEquals(3, results.size)
        assertTrue(results.all { it.isReady })
        assertEquals(listOf("application/pdf", "image/png", "text/plain"), results.map { it.mime })
        assertEquals(listOf("كشف الحساب", "صورة", "ملاحظات"), results.map { it.displayName })
        assertEquals(listOf("كشف الحساب.pdf", "صورة.png", "ملاحظات.txt"), results.map { it.originalName })
        results.forEach { assertTrue(File(it.storagePath).isFile) }

        // A cold start reads the same index file with nothing in memory: the rows are still there.
        val afterRestart = FileRecordStore(File(dir, "files.json"))
        assertEquals(3, afterRestart.all().size)
        assertEquals(results.map { it.id }.toSet(), afterRestart.all().map { it.id }.toSet())
    }

    @Test
    fun theSameFileTwiceIsOneBlobAndTwoRecords() {
        val bytes = pdf()
        val first = TestFilesProvider.publish("one", "كشف.pdf", "application/pdf", bytes)
        val second = TestFilesProvider.publish("two", "كشف تاني.pdf", "application/pdf", bytes)

        val results = runBlocking { ingestor.ingestAll(app, listOf(first, second)) }

        assertEquals(1, content.blobCount())
        assertEquals(results[0].sha256, results[1].sha256)
        assertEquals(results[0].storagePath, results[1].storagePath)
        assertNotEquals(results[0].id, results[1].id)
        assertEquals(2, records.all().size)
    }

    @Test
    fun aCorruptFileFailsAloneWithAReason() {
        val uris = listOf(
            TestFilesProvider.publish("good", "سليم.pdf", "application/pdf", pdf()),
            TestFilesProvider.publish("bad", "تالف.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", truncatedDocx()),
            TestFilesProvider.publish("also", "تمام.txt", "text/plain", "تمام".toByteArray())
        )

        val results = runBlocking { ingestor.ingestAll(app, uris) }

        assertEquals(FileStatus.READY, results[0].status)
        assertEquals(FileStatus.FAILED, results[1].status)
        assertEquals(FileStatus.READY, results[2].status)
        assertTrue(
            "the reason should be Arabic: '${results[1].failureReason}'",
            results[1].failureReason.any { it in '\u0600'..'\u06FF' }
        )
        assertEquals(3, records.all().size)
        assertEquals(2, content.blobCount())
    }

    @Test
    fun theFilesScreenShowsTheEmptyStateThenTheRows() {
        waitForText("مفيش ملفات لسه")

        runBlocking {
            Graph.ingest.ingestAll(
                app,
                listOf(
                    TestFilesProvider.publish("g1", "كشف الحساب.pdf", "application/pdf", pdf()),
                    TestFilesProvider.publish("g2", "تالف.docx", "application/pdf", truncatedDocx())
                )
            )
        }

        compose.waitUntil(20_000) { hasText("كشف الحساب") }
        assertTrue(hasText("PDF"))
        assertTrue(hasText("جاهز"))
        // The second row can sit below the fold once the search box is above the list, so the
        // list is scrolled by its own name rather than assumed to be on screen.
        scrollListTo(FILES_LIST_TAG, "تالف")
        waitForText("تالف")
        assertTrue(hasText("فشل"))
    }

    /**
     * The Files screen shows the assistant's outputs too, and they can be deleted from their
     * viewer there. That path was broken in the same way as the artifacts screen: the viewer
     * branch returns early, and the confirmation was composed below the return, so tapping حذف
     * set the pending item and no dialog ever appeared.
     */
    @Test
    fun anArtifactDeletedFromItsViewerAsksFirstAndThenGoes() {
        Graph.artifacts.save(
            "تقرير-الملفات.md",
            ArtifactKind.DOCUMENT,
            "# تقرير\nنص من الملفات\n"
        )
            ?: throw AssertionError("Expected the تقرير-الملفات.md test fixture to be saved")
        waitForText("تقرير-الملفات.md")
        tap("تقرير-الملفات.md")
        waitForText("نص من الملفات")
        tap("حذف")
        waitForText("تحذف المخرج؟")
        tapExact("احذف")
        waitGone("نص من الملفات")
        waitGone("تقرير-الملفات.md")
        assertTrue(
            "the artifact is still in the store",
            Graph.artifacts.artifacts.value.none { it.name == "تقرير-الملفات.md" }
        )
    }

    @Test
    fun aStoredFileIsExportedToTheUriThePickerReturned() {
        val source = TestFilesProvider.publish("src", "كشف الحساب.pdf", "application/pdf", pdf())
        val record = runBlocking { ingestor.ingestAll(app, listOf(source)) }.single()

        // The destination a save-as dialog would hand back, with the name the picker suggested.
        val target = TestFilesProvider.publish("target", "saved.pdf", "application/pdf", ByteArray(0))
        val error = FileExport.write(app, target, File(record.storagePath))

        assertNull(error)
        val written = TestFilesProvider.written(app, "target")
        assertNotNull(written)
        assertArrayEquals(File(record.storagePath).readBytes(), written)
        assertEquals("كشف الحساب.pdf", FileExport.suggestName(record.originalName, record.mime))
    }

    @Test
    fun exportingAFileThatIsNotThereSaysSoInArabic() {
        val target = TestFilesProvider.publish("empty", "saved.pdf", "application/pdf", ByteArray(0))

        val error = FileExport.write(app, target, File(dir, "not-there.pdf"))

        assertNotNull(error)
        assertTrue(error!!.any { it in '\u0600'..'\u06FF' })
    }

    // ---- fixtures ----------------------------------------------------------------------------

    private fun pdf(): ByteArray =
        "%PDF-1.4\nstream\nBT (hello) Tj ET\nendstream\n%%EOF\n".toByteArray()

    private fun png(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        out.write(byteArrayOf(0x00, 0x00, 0x00, 0x0D))
        out.write("IHDR".toByteArray())
        out.write(ByteArray(13) { 0x01 })
        return out.toByteArray()
    }

    /** A real docx archive with its tail cut off, the way an interrupted download looks. */
    private fun truncatedDocx(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write("<w:document><w:body>نص</w:body></w:document>".toByteArray())
            zip.closeEntry()
        }
        val bytes = out.toByteArray()
        return bytes.copyOf(28)
    }
}
