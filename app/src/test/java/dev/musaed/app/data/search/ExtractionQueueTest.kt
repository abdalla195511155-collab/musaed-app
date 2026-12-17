package dev.musaed.app.data.search

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The queue of files waiting to be read, and the one thing it exists for: the app being killed.
 *
 * The break this covers: reading a hundred files takes a while, and a list that only lived in
 * memory meant every file added before the kill was never read and never searchable, with nothing
 * on screen saying so. The second break: one file that cannot be read must not take the queue, or
 * the app, down with it.
 */
class ExtractionQueueTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun queue() = ExtractionQueue(File(tmp.root, "queue.json"))

    @Test
    fun `a file is queued once, however many times it arrives`() {
        val queue = queue()

        assertTrue(queue.enqueue("f1", FileIndex.SOURCE_FILE))
        assertFalse("the same file twice must not be read twice", queue.enqueue("f1", FileIndex.SOURCE_FILE))
        assertEquals(1, queue.pendingCount())
    }

    @Test
    fun `the queue is on disk, so a file queued before a kill is still queued after it`() {
        queue().enqueue("f1", FileIndex.SOURCE_FILE)

        val afterRestart = queue()

        assertEquals(1, afterRestart.pendingCount())
        assertEquals("f1", afterRestart.all().first().fileId)
    }

    @Test
    fun `a file being read when the app died is taken again, and the attempt is counted`() {
        val first = queue()
        first.enqueue("f1", FileIndex.SOURCE_FILE)
        val claimed = first.claimNext()
        assertNotNull(claimed)
        assertEquals(JobState.RUNNING, claimed!!.state)

        // The process died here: nothing wrote DONE, and nothing wrote PENDING either.
        val afterRestart = queue()
        val taken = afterRestart.claimNext()

        assertNotNull("a job left RUNNING has to be picked up again", taken)
        assertEquals("f1", taken!!.fileId)
        assertEquals("the attempt that did not come back still counts", 2, taken.attempts)
    }

    @Test
    fun `a file that keeps failing is failed aloud instead of tried for ever`() {
        val queue = queue()
        queue.enqueue("f1", FileIndex.SOURCE_FILE)

        repeat(ExtractionQueue.MAX_ATTEMPTS) {
            val job = queue.claimNext()
            assertNotNull("attempt ${it + 1} has to be taken", job)
            queue.retryOrFail("f1", "مقدرتش أقرا الملف")
        }

        assertNull("out of attempts, the queue stops handing it out", queue.claimNext())
        val job = queue.jobFor("f1")!!
        assertEquals(JobState.FAILED, job.state)
        assertEquals("مقدرتش أقرا الملف", job.reason)
    }

    @Test
    fun `a file that gave up is tried again when it is asked for again`() {
        val queue = queue()
        queue.enqueue("f1", FileIndex.SOURCE_FILE)
        queue.failNow("f1", "الملف مش موجود")
        assertEquals(JobState.FAILED, queue.jobFor("f1")!!.state)

        assertTrue(queue.enqueue("f1", FileIndex.SOURCE_FILE))

        val job = queue.jobFor("f1")!!
        assertEquals(JobState.PENDING, job.state)
        assertEquals("a fresh start, so it gets its attempts back", 0, job.attempts)
    }

    @Test
    fun `one unreadable file does not starve the ones behind it`() {
        val queue = queue()
        queue.enqueue("bad", FileIndex.SOURCE_FILE)
        queue.enqueue("good", FileIndex.SOURCE_FILE)

        val skipped = queue.claimNext()
        assertEquals("bad", skipped!!.fileId)
        val next = queue.claimNext(excluding = setOf("bad"))

        assertEquals("the file behind it is read in the same pass", "good", next!!.fileId)
    }

    @Test
    fun `a forgotten file leaves the queue`() {
        val queue = queue()
        queue.enqueue("f1", FileIndex.SOURCE_FILE)

        queue.forget("f1")

        assertEquals(0, queue.pendingCount())
        assertTrue(queue.all().isEmpty())
    }
}
