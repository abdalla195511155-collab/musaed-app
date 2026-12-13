package dev.musaed.app

import dev.musaed.app.data.Artifact
import dev.musaed.app.data.ArtifactKind
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ToolCallRecord
import dev.musaed.app.ui.chat.ChatArtifacts
import dev.musaed.app.ui.chat.ChatToolSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The chat draws a file card only for a file the turn actually wrote, and shows a tool result as a
 * line until the person asks for the body.
 *
 * The binding is the store's own record of which call wrote which file. An older turn that wrote
 * the same name cannot claim the new file, and a failed call has nothing to show, because the
 * binding is written only when a call returns successfully.
 */
class ChatArtifactCardTest {

    private fun call(id: String) = ToolCallRecord(id = id, name = "write_file")

    private fun artifact(id: String, name: String, callId: String?) = Artifact(
        id = id,
        name = name,
        kind = ArtifactKind.DOCUMENT,
        mime = "text/xlsx",
        conversationId = "chat-1",
        callId = callId
    )

    private fun assistant(vararg ids: String) = ChatMessage(
        id = "m-assistant",
        role = ChatMessage.Role.ASSISTANT,
        content = "تم، الملف اتحفظ.",
        toolCalls = ids.map { call(it) }
    )

    @Test
    fun `a turn shows the file its own call wrote`() {
        val mine = artifact("a-1", "reconciliation-nov.xlsx", callId = "call-1")
        val cards = ChatArtifacts.forTurn(assistant("call-1"), listOf(mine))
        assertEquals(listOf(mine), cards)
    }

    @Test
    fun `an older file with the same name is not claimed by this turn`() {
        val older = artifact("a-old", "reconciliation-nov.xlsx", callId = "call-0")
        val mine = artifact("a-new", "reconciliation-nov.xlsx", callId = "call-1")
        val cards = ChatArtifacts.forTurn(assistant("call-1"), listOf(older, mine))
        assertEquals("only the one this call wrote", listOf(mine), cards)
    }

    @Test
    fun `a call that wrote nothing shows nothing, even with a file of that name in the library`() {
        val unbound = artifact("a-2", "reconciliation-nov.xlsx", callId = null)
        assertEquals(emptyList<Artifact>(), ChatArtifacts.forTurn(assistant("call-1"), listOf(unbound)))
    }

    @Test
    fun `a user turn never shows a file card`() {
        val mine = artifact("a-1", "out.xlsx", callId = "call-1")
        val user = ChatMessage(id = "m-user", role = ChatMessage.Role.USER, content = "اعمل الملف")
        assertEquals(emptyList<Artifact>(), ChatArtifacts.forTurn(user, listOf(mine)))
    }

    @Test
    fun `a tool result is one line, and the body is there when asked for`() {
        val body = "## التسوية البنكية\n" + "row,data\n".repeat(400)
        val line = ChatToolSummary.line(body)
        assertTrue("one line only: $line", !line.contains("\n"))
        assertTrue("and it is the first real line", line.startsWith("## التسوية البنكية"))
        assertTrue("the body is available", ChatToolSummary.hasDetail(body))
        assertTrue(
            "and it is capped as before",
            ChatToolSummary.detail(body).length <= ChatToolSummary.DETAIL_CHARS
        )
    }

    @Test
    fun `a short result gets no detail toggle`() {
        assertEquals("تم", ChatToolSummary.line("تم"))
        assertFalse(ChatToolSummary.hasDetail("تم"))
    }

    @Test
    fun `a long first line is trimmed, not left to run off the card`() {
        val long = "x".repeat(300)
        val line = ChatToolSummary.line(long)
        assertTrue("trimmed: ${line.length}", line.length <= 90)
        assertTrue("and marked as trimmed", line.endsWith("…"))
    }

    @Test
    fun `an empty result says so instead of drawing an empty card`() {
        assertEquals("خلص من غير نتيجة", ChatToolSummary.line("   \n  \n"))
    }

    @Test
    fun `an opened step is a label per fact, never the answer's text`() {
        val steps = dev.musaed.app.data.TurnSteps.begin(emptyList(), "قراءة الكشف", 1_000L).first
        val step = steps.first()
        val answer = "statement: 600 rows rebuilt\nmatched 94 of 96\n2 exceptions\n" + "بيانات ".repeat(400)
        val done = dev.musaed.app.data.TurnSteps.finish(steps, step.id, true, answer, 2_200L).first()

        assertTrue("the closed row is one line: ${done.detail}", !done.detail.contains("\n"))
        assertTrue("the opened row has facts", done.facts.isNotEmpty())
        assertTrue("none of them is the answer's own prose", done.facts.none { it.contains("بيانات") })
        assertTrue("the counts it states are kept", done.facts.any { it.contains("94") && it.contains("96") })
        assertTrue("and the duration is one of them", done.facts.any { it.contains("1.2") })
        assertTrue(
            "no more than a few labels",
            done.facts.size <= dev.musaed.app.data.TurnSteps.OPENED_LINES
        )
    }

    @Test
    fun `a step that says nothing in numbers opens to nothing`() {
        val steps = dev.musaed.app.data.TurnSteps.begin(emptyList(), "خطوة", 0L).first
        val done = dev.musaed.app.data.TurnSteps.finish(steps, steps.first().id, true, "تم", 0L).first()
        assertEquals(emptyList<String>(), done.facts)
    }

    @Test
    fun `a step is named in words in both places, never by its wire name`() {
        val label = dev.musaed.app.data.TurnSteps.label(
            "musaed__reconcile_files",
            """{"bank_file":"sep.pdf","ledger_file":"gl.xlsx"}"""
        )
        assertTrue("the wire name is not shown: $label", !label.contains("musaed__"))
        assertTrue("the label says what the step was: $label", label.contains("مطابقة"))
    }
}
