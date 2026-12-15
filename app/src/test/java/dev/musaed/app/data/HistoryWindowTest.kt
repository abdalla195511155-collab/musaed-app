package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What of a long conversation still travels.
 *
 * The rule the window has to keep: the newest turns always go, the cut lands on a user turn so the
 * model never opens on an answer to a question it cannot see, and the number left behind is said
 * out loud instead of being silently dropped.
 */
class HistoryWindowTest {

    private fun message(role: ChatMessage.Role, size: Int, id: String = role.name + size): ChatMessage =
        ChatMessage(id = id, role = role, content = "x".repeat(size))

    @Test
    fun `a conversation that fits is sent whole`() {
        val messages = listOf(message(ChatMessage.Role.USER, 40), message(ChatMessage.Role.ASSISTANT, 40))
        val window = WireHistory.fit(messages, budgetTokens = 1_000)
        assertEquals(2, window.messages.size)
        assertEquals(0, window.leftOut)
        assertTrue(window.note.isEmpty())
    }

    @Test
    fun `a conversation too big keeps its newest turns and opens on a user turn`() {
        val messages = buildList {
            repeat(10) {
                add(message(ChatMessage.Role.USER, 4_000, "u$it"))
                add(message(ChatMessage.Role.ASSISTANT, 4_000, "a$it"))
            }
        }
        val window = WireHistory.fit(messages, budgetTokens = 12_000)

        assertTrue("something has to be left out: ${window.leftOut}", window.leftOut > 0)
        assertEquals("the newest message always travels", "a9", window.messages.last().id)
        assertEquals("and the window opens on a question", ChatMessage.Role.USER, window.messages.first().role)
        assertTrue("the cost fits the budget", WireHistory.tokens(window.messages) <= 12_000)
        assertTrue("and the user is told: ${window.note}", window.note.contains("${window.leftOut}"))
    }
}
