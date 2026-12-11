package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The record index on disk: what the screen reads, and what has to survive a restart. */
class FileRecordStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val index: File get() = File(tmp.root, "files.json")

    private fun record(name: String, status: FileStatus = FileStatus.READY, at: Long = 0) = FileRecord(
        displayName = name.substringBeforeLast('.'),
        originalName = name,
        mime = "application/pdf",
        sizeBytes = 12,
        sha256 = "abc",
        storagePath = if (status == FileStatus.FAILED) "" else "/tmp/abc",
        status = status,
        failureReason = if (status == FileStatus.FAILED) "الملف تالف" else "",
        createdAt = at
    )

    @Test
    fun `a new store over the same file reads what the old one wrote`() {
        val first = FileRecordStore(index)
        first.add(record("كشف.pdf", at = 1))
        first.add(record("دفتر.xlsx", at = 2))

        // A fresh instance is exactly what a cold start does: nothing in memory, everything on disk.
        val afterRestart = FileRecordStore(index)

        assertEquals(2, afterRestart.all().size)
        assertEquals(listOf("دفتر.xlsx", "كشف.pdf"), afterRestart.all().map { it.originalName })
    }

    @Test
    fun `a failed record keeps its reason across a restart`() {
        FileRecordStore(index).add(record("تالف.pdf", status = FileStatus.FAILED, at = 5))

        val reloaded = FileRecordStore(index).all().single()

        assertEquals(FileStatus.FAILED, reloaded.status)
        assertEquals("الملف تالف", reloaded.failureReason)
        assertTrue(reloaded.storagePath.isEmpty())
    }

    @Test
    fun `newest first`() {
        val store = FileRecordStore(index)
        store.add(record("a.pdf", at = 10))
        store.add(record("b.pdf", at = 30))
        store.add(record("c.pdf", at = 20))

        assertEquals(listOf("b.pdf", "c.pdf", "a.pdf"), store.all().map { it.originalName })
    }

    @Test
    fun `delete removes one record and leaves the rest`() {
        val store = FileRecordStore(index)
        val keep = store.add(record("keep.pdf", at = 1))
        val drop = store.add(record("drop.pdf", at = 2))

        store.delete(drop.id)

        assertEquals(listOf(keep.id), FileRecordStore(index).all().map { it.id })
        assertNull(store.find(drop.id))
    }

    @Test
    fun `an unreadable index starts empty instead of crashing`() {
        index.writeText("{ this is not json")

        assertTrue(FileRecordStore(index).all().isEmpty())
    }
}
