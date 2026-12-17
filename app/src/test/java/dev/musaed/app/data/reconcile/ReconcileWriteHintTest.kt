package dev.musaed.app.data.reconcile

import dev.musaed.app.data.AppSettings
import dev.musaed.app.data.CURRENT_TOOL_SENTENCE
import dev.musaed.app.data.DEFAULT_SYSTEM_PROMPT
import dev.musaed.app.data.LEGACY_BLOCKS_SENTENCE
import dev.musaed.app.data.VOICE_MARKER
import dev.musaed.app.data.repairSystemPrompt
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
            fixed.contains(ReconcileReport.BLOCKS_HINT)
        )
        assertTrue(
            "the replacement has to warn against the second write too",
            fixed.contains("do not pass them to write_file")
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
            DEFAULT_SYSTEM_PROMPT.contains("only when a successful")
        )
    }

    @Test
    fun `a prompt saved by an earlier build loses the instruction that no longer applies`() {
        val stored = "You are Musaed. Be concise. $LEGACY_BLOCKS_SENTENCE Be brief."

        val repaired = repairSystemPrompt(stored)

        assertFalse(repaired.contains("write_file with format xlsx turns those blocks"))
        assertTrue(repaired.contains(CURRENT_TOOL_SENTENCE))
        assertTrue("the user's own words stay", repaired.startsWith("You are Musaed. Be concise."))
        assertTrue("and so does the rest of them", repaired.contains("Be brief."))
        assertTrue("the voice rule is added, since no earlier wording of it exists",
            repaired.contains(VOICE_MARKER))
    }

    @Test
    fun `a prompt that never carried the sentence keeps its own words and gains the voice rule`() {
        val stored = "You are Musaed. Answer in Arabic."

        val repaired = repairSystemPrompt(stored)

        assertTrue("nothing the user wrote is lost", repaired.startsWith(stored))
        assertTrue(repaired.contains(VOICE_MARKER))
    }

    @Test
    fun `the voice rule is added once, however many times the prompt is read`() {
        val once = repairSystemPrompt("You are Musaed.")
        val twice = repairSystemPrompt(once)

        assertTrue("a second pass changes nothing", once == twice)
        assertTrue("and the section appears once",
            once.split(VOICE_MARKER).size == 2)
    }

    @Test
    fun `the shipped prompt tells the model how to talk like a person`() {
        assertTrue(DEFAULT_SYSTEM_PROMPT.contains(VOICE_MARKER))
        listOf(
            "Egyptian Arabic",
            "No headings",
            "Do not repeat his question back",
            "Do not narrate what you are doing",
            "Do not close with an offer",
            "one or two lines"
        ).forEach { rule ->
            assertTrue("the prompt carries the rule: $rule", DEFAULT_SYSTEM_PROMPT.contains(rule))
        }
    }

    @Test
    fun `a fresh install follows the prompt the build ships, not a frozen copy`() {
        // Blank is what makes an upgrade reach the chat: a stored copy of the old text never would.
        assertTrue(AppSettings().systemPrompt.isBlank())
    }
}
