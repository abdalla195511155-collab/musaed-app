package dev.musaed.app

import dev.musaed.app.ui.CommandBidi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A command is typed as Latin text into an Arabic line, and drawn as one left-to-right run.
 *
 * The bubble and the review's list both put an isolate around the command so the slash stays in
 * front of the name; these assertions are the rule behind that, and the last one is the guard that
 * matters most: nothing isolated is ever part of the words that are sent.
 */
class CommandBidiTest {

    @Test
    fun `the name is one left to right run and the Arabic argument is left alone`() {
        assertEquals(
            "\u2066/brainstorm\u2069 ربحية الربع",
            CommandBidi.isolate("/brainstorm ربحية الربع")
        )
    }

    @Test
    fun `a latin hint belongs to the name`() {
        assertEquals(
            "\u2066/discover-brand <topic>\u2069",
            CommandBidi.isolate("/discover-brand <topic>")
        )
    }

    @Test
    fun `an Arabic argument with no space still keeps the name to itself`() {
        assertEquals("\u2066/brainstorm\u2069ربحية", CommandBidi.isolate("/brainstormربحية"))
    }

    @Test
    fun `a name with nothing after it is still isolated`() {
        assertEquals("\u2066/enforce-voice\u2069", CommandBidi.isolate("/enforce-voice"))
    }

    @Test
    fun `an ordinary Arabic message is drawn exactly as it was written`() {
        val arabic = "ربحية الربع الأول كانت ٢٤٪"
        assertEquals(arabic, CommandBidi.isolate(arabic))
    }

    @Test
    fun `a line that is not a command is not touched even when it carries Latin`() {
        val line = "المهارة في الرسالة: brand-voice"
        assertEquals(line, CommandBidi.isolate(line))
    }

    @Test
    fun `a bare slash is wrapped on its own and the argument keeps its space`() {
        assertEquals("\u2066/\u2069 ربحية", CommandBidi.isolate("/ ربحية"))
    }

    @Test
    fun `isolating what is already isolated changes nothing`() {
        val once = CommandBidi.isolate("/brainstorm ربحية الربع")
        assertEquals(once, CommandBidi.isolate(once))
    }

    @Test
    fun `the cursor maps across the two characters the isolate adds and back again`() {
        val typed = "/brainstorm ربحية الربع"
        val end = CommandBidi.runEnd(typed)
        assertEquals("the run is the name, not the argument", "/brainstorm".length, end)
        for (offset in 0..typed.length) {
            val drawn = CommandBidi.displayOffset(offset, end)
            assertEquals(
                "a cursor at $offset in the typed line has to come back to $offset",
                offset,
                CommandBidi.originalOffset(drawn, end)
            )
        }
        // And the drawn offsets stay inside the drawn string: two characters are added, no more.
        assertEquals(typed.length + 2, CommandBidi.displayOffset(typed.length, end))
        assertEquals(0, CommandBidi.displayOffset(0, end).let { CommandBidi.originalOffset(it, end) })
    }

    @Test
    fun `a field with no command maps its cursor straight through`() {
        val typed = "ربحية الربع"
        for (offset in 0..typed.length) {
            assertEquals(offset, CommandBidi.displayOffset(offset, CommandBidi.runEnd(typed)))
            assertEquals(offset, CommandBidi.originalOffset(offset, CommandBidi.runEnd(typed)))
        }
    }

    @Test
    fun `nothing drawn is part of what is sent`() {
        val typed = "/brainstorm ربحية الربع"
        val drawn = CommandBidi.isolate(typed)
        assertTrue("the isolate is what is drawn", drawn.contains(CommandBidi.LRI))
        assertEquals(
            "strip the isolate and the typed line is what is left, which is what the request carries",
            typed,
            drawn.filterNot { it == CommandBidi.LRI || it == CommandBidi.PDI }
        )
    }
}
