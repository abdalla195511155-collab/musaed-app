package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiskCopyTest {

    private fun conversation(vararg messages: ChatMessage) = Conversation(messages = messages.toList())

    private fun image(name: String, base64: String = "AAAA") = Attachment(
        name = name,
        mime = "image/jpeg",
        sizeBytes = 3,
        kind = AttachmentKind.IMAGE,
        imageBase64 = base64
    )

    @Test
    fun `image bytes are dropped but the chip survives`() {
        val original = conversation(
            ChatMessage(role = ChatMessage.Role.USER, content = "شوف دي", attachments = listOf(image("photo.jpg")))
        )
        val disk = forDisk(listOf(original))

        val kept = disk.single().messages.single().attachments.single()
        assertEquals("photo.jpg", kept.name)
        assertEquals(3L, kept.sizeBytes)
        assertEquals(AttachmentKind.IMAGE, kept.kind)
        assertTrue(kept.imageBase64.isEmpty())
        // The copy in memory is untouched, so the turn in progress still has the bytes.
        assertEquals("AAAA", original.messages.single().attachments.single().imageBase64)
    }

    @Test
    fun `text attachments and message text are untouched`() {
        val pdf = Attachment(name = "doc.pdf", mime = "application/pdf", sizeBytes = 10, kind = AttachmentKind.TEXT, text = "hello")
        val original = conversation(
            ChatMessage(role = ChatMessage.Role.USER, content = "لخص", attachments = listOf(pdf))
        )
        val disk = forDisk(listOf(original))
        assertEquals("لخص", disk.single().messages.single().content)
        assertEquals("hello", disk.single().messages.single().attachments.single().text)
    }

    @Test
    fun `plain messages are passed through`() {
        val original = conversation(ChatMessage(role = ChatMessage.Role.ASSISTANT, content = "أهلاً"))
        assertEquals(listOf(original), forDisk(listOf(original)))
    }
}
