package dev.musaed.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {

    @Test
    fun `fenced code keeps its language and body`() {
        val blocks = Markdown.parse("before\n```kotlin\nval x = 1\n```\nafter")
        assertEquals(3, blocks.size)
        val code = blocks[1] as MdBlock.Code
        assertEquals("kotlin", code.language)
        assertEquals("val x = 1", code.code)
        assertEquals("before", (blocks[0] as MdBlock.Paragraph).text)
    }

    @Test
    fun `headings carry their level`() {
        val blocks = Markdown.parse("# One\n### Three")
        assertEquals(MdBlock.Heading(1, "One"), blocks[0])
        assertEquals(MdBlock.Heading(3, "Three"), blocks[1])
    }

    @Test
    fun `bullets and numbers stay separate lists`() {
        val blocks = Markdown.parse("- a\n- b\n\n1. first\n2. second")
        assertEquals(listOf("a", "b"), (blocks[0] as MdBlock.Bullets).items)
        assertEquals(listOf("first", "second"), (blocks[1] as MdBlock.Numbered).items)
    }

    @Test
    fun `plain lines join into one paragraph`() {
        val blocks = Markdown.parse("line one\nline two")
        assertEquals(1, blocks.size)
        assertEquals("line one\nline two", (blocks[0] as MdBlock.Paragraph).text)
    }

    @Test
    fun `quotes and rules are recognised`() {
        val blocks = Markdown.parse("> quoted\n\n---")
        assertEquals(MdBlock.Quote("quoted"), blocks[0])
        assertEquals(MdBlock.Rule, blocks[1])
    }

    @Test
    fun `an unterminated code fence still renders`() {
        val blocks = Markdown.parse("```\ncode only")
        assertTrue(blocks[0] is MdBlock.Code)
        assertEquals("code only", (blocks[0] as MdBlock.Code).code)
    }
}
