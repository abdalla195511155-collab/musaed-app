package dev.musaed.app

import android.os.Handler
import android.os.Looper
import androidx.test.platform.app.InstrumentationRegistry
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ArtifactWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

class WorkbookResponsivenessTest {
    @Test
    fun main_processes_a_frame_callback_while_the_workbook_call_is_pending() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ArtifactStore(context)
        val chat = Graph.chat
        val owner = UUID.randomUUID().toString()
        val body = buildString {
            appendLine("Date,Amount")
            repeat(2500) { appendLine("2026-09-01,$it.00") }
        }
        val result = withTimeout(15_000) {
            withContext(Dispatchers.Main) {
                chat.runLocalWorkbook {
                    // Make the overlap deterministic, even on a fast runner: Main must be able
                    // to run a queued callback before the worker is released to write the XLSX.
                    val callback = CountDownLatch(1)
                    Handler(Looper.getMainLooper()).post { callback.countDown() }
                    assertTrue("Main was blocked by the workbook call", callback.await(3, TimeUnit.SECONDS))
                    ArtifactWriter.write(store, owner, "responsiveness.xlsx", "xlsx", body)
                }
            }
        }
        assertFalse(result.text, result.isError)
        val persisted = ArtifactStore(context).artifacts.value.single { it.conversationId == owner }
        try {
            val file = File(store.pathOf(persisted))
            assertTrue(file.isFile && file.length() == persisted.sizeBytes)
            ZipFile(file).use { assertTrue(it.getEntry("xl/workbook.xml") != null) }
        } finally {
            store.delete(persisted.id)
        }
    }

    @Test
    fun stop_cancels_a_pending_workbook_call_and_interrupts_its_worker() = runBlocking {
        val chat = Graph.chat
        val started = CountDownLatch(1)
        val interrupted = CountDownLatch(1)
        val work = async(Dispatchers.Main) {
            chat.runLocalWorkbook {
                started.countDown()
                try {
                    Thread.sleep(5000)
                    error("Stopped workbook work ran to completion")
                } catch (stopped: InterruptedException) {
                    interrupted.countDown()
                    throw stopped
                }
            }
        }
        assertTrue("Workbook worker did not start", started.await(3, TimeUnit.SECONDS))
        withContext(Dispatchers.Main) { chat.stop() }
        assertTrue("Stop did not interrupt the workbook worker", interrupted.await(3, TimeUnit.SECONDS))
        work.join()
        assertTrue("Stopped workbook result must not resume the conversation", work.isCancelled)
    }
}
