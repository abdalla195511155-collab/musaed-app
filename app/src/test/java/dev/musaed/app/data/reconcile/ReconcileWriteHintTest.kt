package dev.musaed.app.data.reconcile

import dev.musaed.app.data.DEFAULT_SYSTEM_PROMPT
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reconciliation tool writes the workbook itself. The text the model reads used to tell it to
 * pass four CSV blocks to write_file instead - and the tool does not return those blocks, so on a
 * real phone the model retyped them from memory and then said a file had been saved. These pin the
 * wording both places it appears: the tool's own result and the system prompt.
 */
class ReconcileWriteHintTest {

    @Test
    fun `the tool's result stops telling the model to build the workbook it already built`() {
        val asReturned = "figures\n\n${ReconcileReport.BLOCKS_HINT}\n\n## التسوية البنكية\n1,2,3"

        val fixed = ReconcileReport.withoutWriteInstruction(asReturned)

        assertFalse(
            "the model must not be told to pass blocks to write_file once the file exists",
            fixed.contains("pass them to write_file")
        )
        assertTrue("the replacement has to say the file exists", fixed.contains("already written"))
        assertTrue("the figures have to survive untouched", fixed.startsWith("figures"))
        assertTrue("and so do the rows", fixed.contains("## التسوية البنكية"))
    }

    @Test
    fun `text without the sentence is left exactly as it is`() {
        val plain = "statement: 600 rows rebuilt from 64 page(s)\nmatched: 249 pair(s)"

        assertTrue(ReconcileReport.withoutWriteInstruction(plain) == plain)
    }

    @Test
    fun `the system prompt says the tool writes the file, not the model`() {
        assertFalse(
            "the prompt must not describe reconcile_files as returning blocks for write_file",
            DEFAULT_SYSTEM_PROMPT.contains("write_file with format xlsx turns those blocks")
        )
        assertTrue(
            "the prompt has to say the tool writes the workbook itself",
            DEFAULT_SYSTEM_PROMPT.contains("writes the workbook itself")
        )
        assertTrue(
            "and that the model reports the name the tool gave",
            DEFAULT_SYSTEM_PROMPT.contains("report that name")
        )
    }
}
