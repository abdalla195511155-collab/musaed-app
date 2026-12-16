package dev.musaed.app.ui.files

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.ArtifactKind
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ContentStore
import dev.musaed.app.data.FileIngestor
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.ProjectStore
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
    private lateinit var projects: ProjectStore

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
        // One instance, so a project created in a test is the one the screen would read.
        projects = ProjectStore(app)
        projects.projects.value.map { it.id }.forEach { projects.remove(it) }
    }

    private fun viewModel() =
        FilesViewModel(
            records,
            ingestor,
            ApplicationProvider.getApplicationContext(),
            artifacts,
            projects
        )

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

    @Test
    fun `a set is picked from stored files only, because a failed file has nothing to send`() {
        ingestor.ingest("ok.txt") { ByteArrayInputStream("ok".toByteArray()) }
        val broken = ingestor.ingest("broken.txt") { null }
        val model = viewModel()

        model.startPicking()
        model.files.value.forEach { model.toggle(it.id) }

        assertEquals(1, model.selected.value.size)
        assertEquals(listOf("ok"), model.selectedFiles().map { it.displayName })
        assertTrue("a failed file must not be picked", broken.id !in model.selected.value)
    }

    @Test
    fun `the picked set is filed into a project, and the picking mode ends with it`() {
        val project = projects.create("مشروع الفواتير")
        ingestor.ingest("a.txt") { ByteArrayInputStream("a".toByteArray()) }
        ingestor.ingest("b.txt") { ByteArrayInputStream("b".toByteArray()) }
        val model = viewModel()

        model.startPicking()
        model.files.value.forEach { model.toggle(it.id) }
        model.moveSelectionTo(project.id)

        assertEquals(2, records.inProject(project.id).size)
        assertTrue("the set is spent once it is filed", model.selected.value.isEmpty())
        assertEquals(false, model.picking.value)
        assertEquals("مشروع الفواتير", model.projectName(project.id))
    }

    @Test
    fun `the set handed to the chat is the ticked files, and only once`() {
        ingestor.ingest("a.txt") { ByteArrayInputStream("a".toByteArray()) }
        val model = viewModel()
        model.startPicking()
        model.files.value.forEach { model.toggle(it.id) }

        val picked = model.takeSelection()

        assertEquals(listOf("a"), picked.map { it.displayName })
        assertTrue(model.selected.value.isEmpty())
        assertEquals(false, model.picking.value)
        assertTrue("a second hand-over cannot resend the same set", model.takeSelection().isEmpty())
    }
}
