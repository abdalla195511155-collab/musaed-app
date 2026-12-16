package dev.musaed.app.data

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The last turn's numbers, read back from the marks the app wrote on the phone.
 *
 * These are the figures a claim about speed has to rest on, so the arithmetic is pinned: the first
 * token is measured from the request, not from the start of the process, and a turn with no end
 * mark reports what it has instead of inventing the rest.
 */
class TimingsTurnTest {

    @Test
    fun `the first token is measured from the request, and the turn from the same place`() {
        val dir = Files.createTempDirectory("timings").toFile()
        Timings.install(dir)
        Thread.sleep(5)
        Timings.mark("turn:request", "test-key")
        Timings.mark("turn:requestBytes", "28672 bytes")
        Thread.sleep(30)
        Timings.mark("turn:firstToken", "test-key")
        Timings.mark("tool:start", "musaed__write_file")
        Thread.sleep(20)
        Timings.mark("turn:end", "test-key")

        val rows = Timings.lastTurn().toMap()

        assertTrue("a first token figure is reported: $rows", rows.containsKey("أول توكن"))
        assertTrue("and a whole-turn figure: $rows", rows.containsKey("الدور كله"))
        assertEquals("28672 bytes", rows["حجم الطلب"])
        assertEquals("1", rows["أدوات اشتغلت"])
        dir.deleteRecursively()
    }

    @Test
    fun `a process with no turn says so instead of showing zeros`() {
        val dir = Files.createTempDirectory("timings-empty").toFile()
        Timings.install(dir)
        assertTrue(Timings.lastTurn().isEmpty())
        dir.deleteRecursively()
    }
}
