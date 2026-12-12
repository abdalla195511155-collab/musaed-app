package dev.musaed.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.reconcile.ReconcileTool
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * One file, one record, two readers: the model's text and the tool's bytes come from the same copy.
 *
 * The break this covers was the two halves never meeting: the composer read a file into an
 * attachment and stopped there, so `reconcile_files` looked in a store that the chat never wrote
 * to and answered "there is no file called ..." for a file the user had just attached. The join is
 * `AttachmentReader.from(record)`: the attachment is built from the stored record, which is also
 * what a tool looks up by name.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AttachmentIntakeTest {

    private lateinit var dir: File
    private lateinit var records: FileRecordStore
    private lateinit var content: ContentStore
    private lateinit var ingestor: FileIngestor

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        dir = File(app.cacheDir, "attachment-intake").apply {
            deleteRecursively()
            mkdirs()
        }
        records = FileRecordStore(File(dir, "files.json"))
        content = ContentStore(File(dir, "store"))
        ingestor = FileIngestor(records, content)
    }

    private fun ingest(name: String, bytes: ByteArray, maxBytes: Long = 0L): FileRecord =
        ingestor.ingest(name, maxBytes) { ByteArrayInputStream(bytes) }

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/reconciliation/$name")!!.use { it.readBytes() }

    @Test
    fun `a file brought in through the app becomes a record and the model's text from the same bytes`() {
        val csv = ("date,description,amount\n" +
            "2026-11-01,Opening balance,12500.00\n" +
            "2026-11-09,Supplier payment,-1450.75\n").toByteArray()

        val record = ingest("bank-statement-nov.csv", csv)

        assertEquals(FileStatus.READY, record.status)
        assertEquals("text/plain", record.mime)
        assertTrue(
            "the record has to be in the store the tools read",
            records.all().any { it.id == record.id }
        )

        val attachment = AttachmentReader.from(record)
        assertEquals(AttachmentKind.TEXT, attachment.kind)
        assertEquals("bank-statement-nov.csv", attachment.name)
        assertTrue(attachment.text, attachment.text.contains("Supplier payment"))
        assertTrue(attachment.text, attachment.text.contains("12500.00"))
    }

    @Test
    fun `the statement and the ledger attached the same way are what reconcile_files reads`() {
        ingest("statement-september-2026.pdf", resource("statement-september-2026.pdf"))
        ingest("gl-september-2026.xlsx", resource("gl-september-2026.xlsx"))

        val result = ReconcileTool.run(
            records,
            """{"bank_file":"statement-september-2026.pdf","ledger_file":"gl-september-2026.xlsx"}"""
        )

        assertFalse(
            "a file attached in the chat has to be findable by the tool: ${result.text.take(300)}",
            result.isError
        )
        assertTrue(result.text, result.text.contains("statement: 600 rows rebuilt"))
        assertTrue(result.text, result.text.contains("## التسوية البنكية"))
    }

    @Test
    fun `a file that could not be stored is still a record and the message says why`() {
        val truncated = "%PDF-1.4\nstream\nBT (half a file) Tj ET\n".toByteArray()

        val record = ingest("half.pdf", truncated)

        assertEquals(FileStatus.FAILED, record.status)
        assertTrue("the reason has to be in the record", record.failureReason.isNotBlank())
        assertTrue(
            "a failed file is still listed, so the screen can say which one did not make it",
            records.all().any { it.id == record.id }
        )

        val attachment = AttachmentReader.from(record)
        assertEquals(AttachmentKind.UNREADABLE, attachment.kind)
        assertEquals(record.failureReason, attachment.note)
    }

    @Test
    fun `a file over the ceiling the chat sets is refused before it is copied`() {
        // The reader used to refuse a file over 25 MB before reading it. The record is written
        // first now, so the ceiling moved into the copy itself: nothing over the limit is stored.
        val big = ByteArray(4096) { 0x41 }

        val record = ingest("recording.mp4", big, maxBytes = 1024)

        assertEquals(FileStatus.FAILED, record.status)
        assertTrue("the reason has to be in the record", record.failureReason.isNotBlank())
        assertTrue(
            "the reason says how big is too big: ${record.failureReason}",
            record.failureReason.contains("أكبر من")
        )
        assertEquals("nothing over the ceiling may be left on disk", 0, content.blobCount())
    }
}
