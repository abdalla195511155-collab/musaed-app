package dev.musaed.app.data

import dev.musaed.app.data.python.WorkbookPolish
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The two numbers that decide how long a tool-heavy turn may work, and the pass that tidies the
 * workbook it produces.
 *
 * The round ceiling was forty, and the measured reconciliation used all forty and was still
 * working when it ran out: the workbook was finished and the answer was cut to a line. It is
 * eighty now, with a nudge at three quarters of the way that asks the model to start writing its
 * output with what it has. The polish pass is what makes that output look like a financial
 * workbook rather than a dump: cents, money formats, and a stored value beside every formula.
 */
class ToolRoundsAndWorkbookTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `a tool-heavy turn gets eighty rounds and a nudge before the end`() {
        assertEquals("the measured reconciliation needed more than forty", 80, ChatRepository.MAX_TOOL_ROUNDS)
        assertEquals("three quarters of the way through", 60, ChatRepository.TOOL_ROUND_NUDGE_AT)
        assertTrue(
            "the nudge has to arrive while there are still rounds to write with",
            ChatRepository.TOOL_ROUND_NUDGE_AT < ChatRepository.MAX_TOOL_ROUNDS - 10
        )
    }

    @Test
    fun `a file that is not a workbook is left alone`() {
        val text = folder.newFile("notes.txt")
        assertNull("nothing to polish in a text file", WorkbookPolish.polish(text))
    }

    @Test
    fun `a missing file is not an error`() {
        assertNull(WorkbookPolish.polish(java.io.File(folder.root, "not-there.xlsx")))
    }

    /**
     * On a JVM there is no Python runtime, and that is the case this guards: the polish pass is a
     * last hand, so a pass that cannot run must leave the user's workbook exactly as it was rather
     * than failing the write that produced it.
     */
    @Test
    fun `a workbook held as bytes and polished without a runtime is left alone`() {
        val bytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3, 4)
        assertNull("the write path keeps its own bytes", WorkbookPolish.polish(bytes, "book.xlsx"))
        assertNull("and a csv is never touched", WorkbookPolish.polish(bytes, "rows.csv"))
    }

    @Test
    fun `a workbook with no Python runtime is kept as it was`() {
        val file = folder.newFile("book.xlsx")
        file.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04))
        assertNull("the polish pass never throws into the write path", WorkbookPolish.polish(file))
        assertEquals("and the bytes are untouched", 4, file.readBytes().size)
    }
}
