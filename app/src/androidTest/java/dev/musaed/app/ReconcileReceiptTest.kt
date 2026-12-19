package dev.musaed.app

import androidx.test.platform.app.InstrumentationRegistry
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.FileStatus
import dev.musaed.app.data.reconcile.ReconcileTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * What the reconciliation tool leaves behind, checked against the store rather than against what
 * the assistant says afterwards.
 *
 * The workbook is written by the tool, so the receipt is an Artifact: a name, a size, the xlsx mime
 * and the conversation it belongs to. The model's sentence is not evidence - on a real phone a
 * plausible file name appeared in the chat with nothing behind it - so these tests read the store,
 * and they also hold the failure side: a call that cannot write must say so and leave no artifact.
 *
 * Synthetic fixtures only: the statement and ledger are the ones the fixture generator makes, and
 * nothing here touches the user's documents.
 */
class ReconcileReceiptTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val xlsx = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    private fun asset(name: String): ByteArray =
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).readBytes()

    /** A file record whose bytes are on disk, which is where the tool reads them from. */
    private fun stored(name: String, assetName: String, mime: String): FileRecord {
        val target = File(context.cacheDir, "receipt-$name")
        target.writeBytes(asset(assetName))
        return FileRecord(
            displayName = name.substringBeforeLast('.'),
            originalName = name,
            mime = mime,
            sizeBytes = target.length(),
            sha256 = "",
            storagePath = target.absolutePath,
            status = FileStatus.READY
        )
    }

    private fun storeWith(vararg records: FileRecord): FileRecordStore {
        val index = File(context.filesDir, "receipt-test-files.json").apply { delete() }
        val store = FileRecordStore(index)
        records.forEach { store.add(it) }
        return store
    }

    private fun arguments(bank: String, ledger: String) =
        """{"bank_file":"$bank","ledger_file":"$ledger","date_window_days":3}"""

    @Test
    fun a_reconciled_month_leaves_one_workbook_in_the_store() {
        val files = storeWith(
            stored("statement-september-2026.pdf", "statement-september-2026.pdf", "application/pdf"),
            stored(
                "gl-september-2026.xlsx",
                "gl-september-2026.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            )
        )
        val artifacts = ArtifactStore(context)

        val result = ReconcileTool.run(
            files = files,
            argumentsJson = arguments("statement-september-2026.pdf", "gl-september-2026.xlsx"),
            artifacts = artifacts,
            conversationId = "receipt-test-conversation"
        )

        assertFalse("the tool reported an error: ${result.text.take(300)}", result.isError)
        assertTrue(
            "the call has to return the artifact id the chat persists",
            !result.artifactId.isNullOrBlank()
        )
        // The store is process-wide, and other device tests write into it, so «what this call
        // added» is selected by this test's own conversation id rather than by slicing the list.
        // Slicing by size returned whatever older artifact happened to be sitting in the store.
        val added = artifacts.artifacts.value.filter { it.conversationId == "receipt-test-conversation" }
        assertEquals("exactly one workbook has to be written", 1, added.size)
        val artifact = added.single()
        assertTrue("the name has to be an xlsx: ${artifact.name}", artifact.name.endsWith(".xlsx"))
        assertEquals(xlsx, artifact.mime)
        assertTrue("the workbook has to hold bytes", artifact.sizeBytes > 0)
        assertEquals("receipt-test-conversation", artifact.conversationId)
        assertEquals("the id the tool returned is the one in the store", artifact.id, result.artifactId)

        // The receipt is what the model may quote: the store's own name, and never the instruction
        // to build the file again.
        assertTrue(
            "the result has to name the file the store kept: ${result.text.takeLast(300)}",
            result.text.contains(artifact.name)
        )
        // The old sentence ("pass them to write_file") must be gone; the new one says the opposite
        // and contains the same words, so the check is on the two sentences themselves rather than
        // on a substring that both of them contain.
        assertFalse(
            "the result must not ask for a write_file pass: ${result.text.take(300)}",
            result.text.contains(dev.musaed.app.data.reconcile.ReconcileReport.BLOCKS_HINT)
        )
        assertTrue(
            "the result has to say the workbook is already written",
            result.text.contains(dev.musaed.app.data.reconcile.ReconcileReport.BLOCKS_WRITTEN)
        )
    }

    @Test
    fun a_call_that_cannot_write_says_so_and_leaves_no_artifact() {
        val files = storeWith(
            stored("statement-september-2026.pdf", "statement-september-2026.pdf", "application/pdf")
        )
        val artifacts = ArtifactStore(context)
        val before = artifacts.artifacts.value.size

        val result = ReconcileTool.run(
            files = files,
            argumentsJson = arguments("statement-september-2026.pdf", "missing-ledger.xlsx"),
            artifacts = artifacts,
            conversationId = "receipt-test-conversation"
        )

        assertTrue("a missing file has to be an error, not a workbook", result.isError)
        assertFalse("an error must not claim a file", result.text.contains("Wrote "))
        assertEquals("nothing may be added to the store", before, artifacts.artifacts.value.size)
    }
}
