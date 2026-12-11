package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rule that turns a token stream into a handful of updates.
 *
 * The cost this removes is real and was measured on the shape of the code rather than a profiler:
 * every fragment copied the whole message list, copied the whole conversation list and recomputed
 * the title. Two hundred fragments meant two hundred of each. The buffer is the thing that makes
 * that one per fifty milliseconds, and the property that matters is that nothing is lost.
 */
class StreamBufferTest {

    @Test
    fun `two hundred fragments become a handful of updates, and the text is whole`() {
        var now = 1_000L
        val buffer = StreamBuffer(flushEveryMs = 50, clock = { now })
        val shown = StringBuilder()
        var updates = 0

        repeat(200) { index ->
            now += 1
            buffer.add("$index,")?.let {
                updates++
                shown.append(it)
            }
        }
        shown.append(buffer.take())

        assertTrue("200 tokens must not be 200 updates, got $updates", updates < 20)
        assertEquals(
            "and the answer has to be complete, character for character",
            (0 until 200).joinToString("") { "$it," },
            shown.toString()
        )
    }

    @Test
    fun `the first fragment waits for the flush rather than costing an update on its own`() {
        var now = 5_000L
        val buffer = StreamBuffer(flushEveryMs = 50, clock = { now })

        assertNull("the opening token does not need its own rebuild", buffer.add("مرحبا"))

        now += 60
        val flushed = buffer.add("، ")
        assertEquals("مرحبا، ", flushed)
    }

    @Test
    fun `five thousand fragments cost a hundred rebuilds, not five thousand`() {
        var now = 1_000L
        val buffer = StreamBuffer(flushEveryMs = 50, clock = { now })
        var rebuilds = 0
        repeat(5_000) {
            buffer.add("x")?.let { rebuilds++ }
            now += 1
        }
        println("stream rebuilds: 5000 fragments -> $rebuilds list rebuilds (was 5000)")
        assertTrue("a long answer must not be a rebuild per token, got $rebuilds", rebuilds <= 110)
    }

    @Test
    fun `an empty fragment is not an update`() {
        val buffer = StreamBuffer(clock = { 0L })
        assertNull(buffer.add(""))
        assertEquals("", buffer.take())
    }
}
