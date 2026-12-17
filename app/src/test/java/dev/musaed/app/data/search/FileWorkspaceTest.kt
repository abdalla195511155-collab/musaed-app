package dev.musaed.app.data.search

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.ArtifactKind
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ContentStore
import dev.musaed.app.data.FileIngestor
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileRecordStore
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The whole path the File Workspace was missing: a file arrives, it is read once without a screen
 * being open, the text is kept, and a search answers with it.
 *
 * The scope is Unconfined so the background pass runs inside the call that starts it: the test is
 * about what the pass does, not about waiting for a thread.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FileWorkspaceTest {

    private lateinit var dir: File
    private lateinit var records: FileRecordStore
    private lateinit var content: ContentStore
    private lateinit var artifacts: ArtifactStore
    private lateinit var index: FileIndex
    private lateinit var queue: ExtractionQueue
    private lateinit var workspace: FileWorkspace
    private lateinit var ingestor: FileIngestor

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        dir = File(app.cacheDir, "file-workspace-test").apply {
            deleteRecursively()
            mkdirs()
        }
        records = FileRecordStore(File(dir, "files.json"))
        content = ContentStore(File(dir, "store"))
        artifacts = ArtifactStore(app)
        index = FileIndex(File(dir, "index.db"))
        queue = ExtractionQueue(File(dir, "queue.json"))
        workspace = FileWorkspace(
            records = records,
            artifacts = artifacts,
            index = index,
            queue = queue,
            scope = CoroutineScope(Dispatchers.Unconfined)
        )
        ingestor = FileIngestor(records, content) { record -> workspace.onStored(record) }
    }

    private fun search(query: String) = runBlocking { workspace.search(query) }

    private fun add(name: String, bytes: ByteArray) =
        ingestor.ingest(name) { ByteArrayInputStream(bytes) }

    /** A PNG header with its IHDR, which is what the type detector checks before it says PNG. */
    private fun png(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        out.write(byteArrayOf(0x00, 0x00, 0x00, 0x0D))
        out.write("IHDR".toByteArray())
        out.write(ByteArray(13) { 0x01 })
        return out.toByteArray()
    }

    @Test
    fun `a file the user added is searchable by a word inside it`() {
        val record = add("كشف الحساب.txt", "فاتورة مورد\nالمبلغ 1450 جنيه\n".toByteArray())

        val hits = search("فاتوره")

        assertEquals(1, hits.size)
        assertEquals(record.id, hits.first().fileId)
        assertEquals("كشف الحساب", hits.first().name)
        assertTrue("the row shows the words around the match: ${hits.first().snippet}",
            hits.first().snippet.contains("فاتورة"))
        assertEquals(1, workspace.status.value.indexed)
        assertEquals(0, workspace.status.value.waiting)
        assertEquals(FileWorkspace.STATE_INDEXED, workspace.fileStates.value[record.id])
    }

    @Test
    fun `the text is kept, so opening the file does not read it again`() {
        val record = add("كشف الحساب.txt", "فاتورة مورد\nالمبلغ 1450 جنيه\n".toByteArray())

        val stored = workspace.content(record.id)

        assertNotNull("the text has to be there before anyone opens the file", stored)
        assertEquals(StoredContent.Kind.TEXT, stored!!.kind)
        assertTrue(stored.text.contains("فاتورة مورد"))
    }

    @Test
    fun `a picture has no text, is still found by its name, and says why`() {
        val record = add("صورة الكشف.png", png())

        val hits = search("صوره")

        assertEquals(1, hits.size)
        // The reason used to say OCR was not built. It is built now, so what the row says is that
        // the reading came back with nothing usable in it.
        assertTrue("the row says why it is not searchable: ${hits.first().reason}",
            hits.first().reason.contains("قراءة النص"))
        assertEquals(1, workspace.status.value.noText)
        assertEquals(FileWorkspace.STATE_NO_TEXT, workspace.fileStates.value[record.id])
        assertTrue("a word that is not in it finds nothing", search("فاتوره").isEmpty())
    }

    @Test
    fun `a file still waiting when the app was killed is read on the next start`() {
        // A file that arrived while nothing was watching: its record exists, the queue has it,
        // and the process died in the middle of reading it.
        val record = FileIngestor(records, content)
            .ingest("تقرير.txt") { ByteArrayInputStream("الفاتورة 4021\n".toByteArray()) }
        queue.enqueue(record.id, FileIndex.SOURCE_FILE)
        val claimed = queue.claimNext()
        assertEquals(record.id, claimed!!.fileId)

        workspace.resume()

        assertEquals(1, workspace.status.value.indexed)
        assertEquals(1, search("فاتوره").size)
    }

    @Test
    fun `a file that cannot be read is reported, and the one behind it is still read`() {
        val good = add("ملاحظات.txt", "الفاتورة 4021\n".toByteArray())
        val bad = records.add(
            FileRecord(
                displayName = "ناقص",
                originalName = "ناقص.pdf",
                mime = "application/pdf",
                sizeBytes = 10,
                sha256 = "deadbeef",
                storagePath = File(dir, "missing.pdf").absolutePath
            )
        )
        queue.enqueue(bad.id, FileIndex.SOURCE_FILE)

        workspace.refresh()

        assertTrue("the readable file is not held up by the broken one",
            search("فاتوره").any { it.fileId == good.id })
        assertTrue("the broken one says it failed: ${workspace.fileStates.value[bad.id]}",
            workspace.fileStates.value[bad.id]?.startsWith(FileWorkspace.STATE_FAILED_PREFIX) == true)
        assertEquals("one attempt per pass, then it waits for the next one",
            1, queue.pendingCount())

        // Two more passes and it has used its attempts and is failed aloud, not retried for ever.
        workspace.refresh()
        workspace.refresh()

        assertEquals(1, workspace.status.value.failed)
        assertEquals(0, workspace.status.value.waiting)
    }

    @Test
    fun `what the assistant wrote is searchable too`() {
        artifacts.save(
            name = "تقرير.csv",
            kind = ArtifactKind.DOCUMENT,
            content = "بند,مبلغ\nإيجار,3000\n",
            mime = "text/csv"
        ) ?: throw AssertionError("the output has to be saved before it can be searched")

        workspace.refresh()

        val hits = search("ايجار")

        assertEquals(1, hits.size)
        assertEquals(FileIndex.SOURCE_ARTIFACT, hits.first().source)
    }

    @Test
    fun `forgetting an output takes it out of the search`() {
        val artifact = artifacts.save(
            name = "تقرير.csv",
            kind = ArtifactKind.DOCUMENT,
            content = "بند,مبلغ\nإيجار,3000\n",
            mime = "text/csv"
        )!!
        workspace.refresh()
        assertEquals(1, search("ايجار").size)

        workspace.forget(artifact.id)

        assertTrue(search("ايجار").isEmpty())
        assertNull(workspace.content(artifact.id))
    }
}
