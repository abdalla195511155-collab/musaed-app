package dev.musaed.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ContentStore
import dev.musaed.app.data.FileIngestor
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.ocr.OcrText
import dev.musaed.app.data.ocr.ScanReader
import dev.musaed.app.data.ocr.ScannedText
import dev.musaed.app.data.search.ExtractionQueue
import dev.musaed.app.data.search.FileIndex
import dev.musaed.app.data.search.FileWorkspace
import dev.musaed.app.data.search.StoredContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The whole path on a device: a scanned statement arrives, the background pass reads it with the
 * on-device recognizer, and what it read is in the index under the same file.
 *
 * The two files are the ones from the accuracy run: a two-page PDF with no text layer, which must
 * become searchable, and a blurred photo of the same page, which must not be stored as if it were
 * text but must say why.
 */
@RunWith(AndroidJUnit4::class)
class ScanIngestTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val testAssets = instrumentation.context.assets

    private lateinit var dir: File
    private lateinit var records: FileRecordStore
    private lateinit var content: ContentStore
    private lateinit var index: FileIndex
    private lateinit var queue: ExtractionQueue
    private lateinit var workspace: FileWorkspace
    private lateinit var ingestor: FileIngestor

    @Before
    fun setUp() {
        dir = File(app.cacheDir, "scan-ingest-test").apply {
            deleteRecursively()
            mkdirs()
        }
        records = FileRecordStore(File(dir, "files.json"))
        content = ContentStore(File(dir, "store"))
        index = FileIndex(File(dir, "index.db"))
        queue = ExtractionQueue(File(dir, "queue.json"))
        workspace = FileWorkspace(
            records = records,
            artifacts = ArtifactStore(app),
            index = index,
            queue = queue,
            scanner = object : ScanReader {
                override suspend fun read(file: File, mime: String) = ScannedText.read(app, file, mime)
            },
            scope = CoroutineScope(Dispatchers.IO)
        )
        ingestor = FileIngestor(records, content) { record -> workspace.onStored(record) }
    }

    @Test
    fun aScannedStatementBecomesSearchableText() {
        val id = ingest("statement-scan.pdf")
        awaitRead(id, timeoutMs = 180_000)

        val stored = workspace.content(id)
        assertNotNull("the scan was not stored at all", stored)
        assertEquals(StoredContent.Kind.TEXT, stored!!.kind)
        assertTrue("no text was kept from the scan: why=${stored.why} " +
            "state=${workspace.fileStates.value[id]}", stored.hasText)

        // Both pages, by their figures: page two is only in the file if the renderer read it.
        val amounts = OcrText.amounts(stored.searchableText())
        assertTrue("page one is missing: $amounts", amounts.contains("29660.55"))
        assertTrue("page two is missing: $amounts", amounts.contains("28100.15"))
        val dates = OcrText.dates(stored.searchableText())
        assertTrue("page two's dates are missing: $dates", dates.contains("24/09/2026"))

        assertEquals(FileWorkspace.STATE_INDEXED, workspace.fileStates.value[id])
    }

    @Test
    fun aBlurredPhotoIsNotStoredAsTextAndSaysWhy() {
        val id = ingest("statement-photo-2-hard.jpg")
        awaitRead(id, timeoutMs = 120_000)

        val stored = workspace.content(id)
        assertNotNull(stored)
        assertTrue("a blurred photo must not become searchable text", !stored!!.hasText)
        assertTrue("the file must say why it has no text", stored.why.isNotBlank())
        assertEquals(FileWorkspace.STATE_NO_TEXT, workspace.fileStates.value[id])
    }

    @Test
    fun aPhotoOfTheStatementIsRead() {
        val id = ingest("statement-photo-1.jpg")
        awaitRead(id, timeoutMs = 120_000)

        val stored = workspace.content(id)
        assertNotNull(stored)
        assertTrue("the photo of the statement was not read: why=${stored!!.why} " +
            "state=${workspace.fileStates.value[id]}", stored.hasText)
        // The reading keeps the separator the page prints, so the figure is compared as a figure.
        assertTrue(
            "the closing balance is not in the reading: ${OcrText.amounts(stored.searchableText())}",
            OcrText.amounts(stored.searchableText()).contains("29660.55")
        )
    }

    private fun ingest(assetName: String): String {
        val bytes = testAssets.open("ocr/$assetName").use { it.readBytes() }
        val record = ingestor.ingest(assetName) { bytes.inputStream() }
        assertTrue("the file did not make it into the store", record.isReady)
        return record.id
    }

    /** The pass runs in the background; this waits for it to have nothing left to do. */
    private fun awaitRead(fileId: String, timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val state = workspace.fileStates.value[fileId]
            val waiting = workspace.status.value.waiting
            if (waiting == 0 && state != null && state != FileWorkspace.STATE_WAITING &&
                state != FileWorkspace.STATE_READING
            ) {
                return
            }
            // This test has no UiTest base, so it keeps its own poll interval: the loop above has
            // a deadline of its own, and a slow pass costs another turn rather than a failed
            // assertion. It is the one sleep the check allows outside UiTest.pollPause.
            Thread.sleep(500)
        }
        throw AssertionError(
            "the file was still not read after ${timeoutMs}ms: state=" +
                "${workspace.fileStates.value[fileId]} status=${workspace.status.value}"
        )
    }
}
