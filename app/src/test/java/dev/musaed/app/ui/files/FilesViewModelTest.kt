package dev.musaed.app.ui.files

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.ArtifactKind
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ContentStore
import dev.musaed.app.data.FileIngestor
import dev.musaed.app.data.FileRecordStore
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Files screen's two lists: what the user brought in, and what the assistant produced.
 *
 * The break this covers is the sentence a tool says when it writes a file: "it is in the Files
 * screen". For a while that was false, because the workbook went to المخرجات and the Files screen
 * showed only the user's own files. Both are the Files screen's list now, so the sentence holds.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FilesViewModelTest {

    private lateinit var records: FileRecordStore
    private lateinit var ingestor: FileIngestor
    private lateinit var artifacts: ArtifactStore

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.cacheDir, "files-view-model").apply {
            deleteRecursively()
            mkdirs()
        }
        records = FileRecordStore(File(dir, "files.json"))
        ingestor = FileIngestor(records, ContentStore(File(dir, "store")))
        artifacts = ArtifactStore(app)
    }

    private fun viewModel() =
        FilesViewModel(records, ingestor, ApplicationProvider.getApplicationContext(), artifacts)

    @Test
    fun `a file a tool wrote is on the Files screen, next to the files the user brought in`() {
        artifacts.saveBytes(
            name = "reconciliation-september-2026.xlsx",
            kind = ArtifactKind.DOCUMENT,
            mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            bytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
        ) ?: throw AssertionError("Expected the sample XLSX to be saved before opening the Files screen")
        ingestor.ingest("note.txt") { ByteArrayInputStream("hello".toByteArray()) }

        val model = viewModel()

        assertEquals("the user's file is in its own list", 1, model.files.value.size)
        assertTrue(
            "the tool's output has to be on this screen too, or the tool's own message is a lie",
            model.outputs.value.any { it.name == "reconciliation-september-2026.xlsx" }
        )
    }

    @Test
    fun `deleting an output from the Files screen removes it`() {
        val artifact = artifacts.saveBytes(
            name = "matched.csv",
            kind = ArtifactKind.DOCUMENT,
            mime = "text/csv",
            bytes = "a,b\n1,2\n".toByteArray()
        ) ?: throw AssertionError("Expected matched.csv to be saved before deleting it from Files")
        val model = viewModel()
        assertTrue(model.outputs.value.any { it.id == artifact.id })

        model.deleteArtifact(artifact.id)

        assertTrue("the row has to go when the user deletes it", model.outputs.value.none { it.id == artifact.id })
    }
}
