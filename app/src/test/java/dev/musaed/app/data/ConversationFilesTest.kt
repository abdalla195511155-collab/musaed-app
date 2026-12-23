package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which files a conversation's Python is allowed to see.
 *
 * This is the staging rule on its own, without an interpreter or a store: `run_python` used to
 * mount every ready file in the app into `inputs/`, so a script asked for one statement could open
 * every project and every other chat. The rule is that a conversation names its files by attaching
 * them, and nothing else is mounted.
 */
class ConversationFilesTest {

    private fun record(name: String, status: FileStatus = FileStatus.READY) = FileRecord(
        displayName = name.substringBeforeLast('.'),
        originalName = name,
        mime = "application/pdf",
        sizeBytes = 10,
        sha256 = "x",
        storagePath = "/tmp/$name",
        status = status
    )

    private fun attached(vararg names: String) = ChatMessage(
        role = ChatMessage.Role.USER,
        content = "these",
        attachments = names.map {
            Attachment(name = it, mime = "application/pdf", sizeBytes = 10, kind = AttachmentKind.TEXT)
        }
    )

    @Test
    fun `only the files this conversation attached are staged`() {
        val statement = record("statement.pdf")
        val ledger = record("gl.xlsx")
        val library = listOf(statement, ledger, record("another-chat-tax.pdf"), record("project-only.xlsx"))

        val staged = filesForConversation(listOf(attached("statement.pdf"), attached("gl.xlsx")), library)

        assertEquals(listOf("statement.pdf", "gl.xlsx"), staged.map { it.originalName })
    }

    @Test
    fun `a conversation with no attachments stages nothing`() {
        val library = listOf(record("statement.pdf"), record("gl.xlsx"))

        assertTrue(
            "a conversation that attached nothing must not hand the whole library to a script",
            filesForConversation(listOf(ChatMessage(role = ChatMessage.Role.USER, content = "hi")), library).isEmpty()
        )
    }

    @Test
    fun `a file that failed to store is not staged even when it was attached`() {
        val broken = record("broken.pdf", status = FileStatus.FAILED)

        assertTrue(filesForConversation(listOf(attached("broken.pdf")), listOf(broken)).isEmpty())
    }
}
