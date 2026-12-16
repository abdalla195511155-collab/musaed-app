package dev.musaed.app.data

import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A file's project is a label on the record, not a second copy of the bytes.
 *
 * The two things that would make this wrong are easy to ship and hard to notice: a file that
 * leaves its project when the app is closed (the label never reached the index file), and a file
 * that is duplicated into a project folder (two copies of one document, and a delete that frees
 * only one of them). Both are checked here, against the real store and the real index file.
 */
class FileProjectTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var index: File
    private lateinit var records: FileRecordStore
    private lateinit var ingestor: FileIngestor

    private fun fresh() {
        index = File(tmp.root, "files.json")
        records = FileRecordStore(index)
        ingestor = FileIngestor(records, ContentStore(File(tmp.root, "store")))
    }

    private fun ingest(name: String, projectId: String? = null): FileRecord =
        ingestor.ingest(name, projectId = projectId) {
            ByteArrayInputStream("سطر أول\n".toByteArray())
        }

    @Test
    fun `a file filed in a project is still in it after a cold start`() {
        fresh()
        val file = ingest("كشف الحساب.pdf")

        records.setProject(file.id, "project-1")

        // Nothing in memory: the store reads the index file the way the next launch will.
        val afterRestart = FileRecordStore(index)
        assertEquals("project-1", afterRestart.find(file.id)?.projectId)
        assertEquals(listOf(file.id), afterRestart.inProject("project-1").map { it.id })
    }

    @Test
    fun `filing is a label, so the bytes are not copied and the record keeps its own id`() {
        fresh()
        val file = ingest("تقرير.xlsx")
        val pathBefore = file.storagePath
        val hashBefore = file.sha256

        val filed = records.setProject(file.id, "project-1")

        assertEquals(pathBefore, filed?.storagePath)
        assertEquals(hashBefore, filed?.sha256)
        assertEquals(1, records.all().size)
        assertEquals(1, ContentStore(File(tmp.root, "store")).blobCount())
    }

    @Test
    fun `a file stored before projects existed reads back with no project`() {
        // The index as the previous version wrote it: no projectId key at all.
        File(tmp.root, "files.json").writeText(
            """
            [{"id":"f1","displayName":"كشف الحساب","originalName":"كشف الحساب.pdf",
              "mime":"application/pdf","sizeBytes":10,"sha256":"abc",
              "storagePath":"/tmp/nowhere","status":"READY","failureReason":"","createdAt":1000}]
            """.trimIndent()
        )

        val store = FileRecordStore(File(tmp.root, "files.json"))

        assertEquals(1, store.all().size)
        assertNull("an old file belongs to no project, which is what it was", store.all().single().projectId)
        assertTrue(store.inProject("project-1").isEmpty())
    }

    @Test
    fun `a file can be taken out of a project, and an id that is not there changes nothing`() {
        fresh()
        val file = ingest("ملاحظات.txt")
        records.setProject(file.id, "project-1")

        records.setProject(file.id, null)
        assertNull(records.find(file.id)?.projectId)
        assertTrue(records.inProject("project-1").isEmpty())

        val before = records.all()
        assertNull(records.setProject("no-such-file", "project-1"))
        assertEquals(before, records.all())
    }

    @Test
    fun `a file ingested for a project arrives filed in it`() {
        fresh()

        val filed = ingest("بيان.csv", projectId = "project-1")
        val loose = ingest("ملاحظة.txt")

        assertEquals("project-1", filed.projectId)
        assertNull(loose.projectId)
        assertEquals(listOf(filed.id), records.inProject("project-1").map { it.id })
    }

    @Test
    fun `a file that failed is still filed where it was added, so the reason stays findable`() {
        fresh()

        val failed = ingestor.ingest("تالف.docx", projectId = "project-1") { null }

        assertEquals(FileStatus.FAILED, failed.status)
        assertEquals("project-1", failed.projectId)
        assertEquals(listOf(failed.id), records.inProject("project-1").map { it.id })
    }
}
