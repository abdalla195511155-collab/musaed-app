package dev.musaed.app

import dev.musaed.app.ui.chat.Markdown
import dev.musaed.app.ui.chat.MdBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A table in an answer is a table, not pipes in a paragraph.
 *
 * The models answer with pipe tables, and the chat drew them as text: the person saw the pipes and
 * the dashes row in their answer. Parsing is pure, so the shape is tested here and the drawing is
 * checked on the screen.
 */
class MarkdownTableTest {

    private val answer = """
        الأرصدة:

        | البند | المبلغ | ملاحظة |
        | --- | ---: | :--- |
        | رصيد البنك | 153,545.29 | كما في 07/12/2026 |
        | رصيد الدفاتر | 226,355.29 | فرق 3.79 |

        وبعد كده بقى في فرق افتتاحي.
    """.trimIndent()

    @Test
    fun `a pipe table becomes a table with its header and rows`() {
        val table = Markdown.parse(answer).filterIsInstance<MdBlock.Table>().single()

        assertEquals(listOf("البند", "المبلغ", "ملاحظة"), table.header)
        assertEquals(2, table.rows.size)
        assertEquals(listOf("رصيد البنك", "153,545.29", "كما في 07/12/2026"), table.rows[0])
        assertEquals("رصيد الدفاتر", table.rows[1][0])
    }

    @Test
    fun `the dashes row is not a row of data and the pipes are gone`() {
        val blocks = Markdown.parse(answer)
        val table = blocks.filterIsInstance<MdBlock.Table>().single()
        assertTrue(
            "no dashes row",
            table.rows.none { row -> row.all { it.all { ch -> ch == '-' || ch == ':' } } }
        )
        val text = blocks.filterIsInstance<MdBlock.Paragraph>().joinToString(" ") { it.text }
        assertTrue("no pipes left in the text: $text", !text.contains("|"))
    }

    @Test
    fun `the paragraphs around the table are kept`() {
        val blocks = Markdown.parse(answer)
        assertEquals(1, blocks.filterIsInstance<MdBlock.Table>().size)
        assertTrue(
            "the line before it",
            blocks.filterIsInstance<MdBlock.Paragraph>().any { it.text.contains("الأرصدة") }
        )
        assertTrue(
            "and the line after it",
            blocks.filterIsInstance<MdBlock.Paragraph>().any { it.text.contains("فرق افتتاحي") }
        )
    }

    @Test
    fun `a pipe in an ordinary sentence is not a table`() {
        val blocks = Markdown.parse("اختر أ أو ب | بسرعة")
        assertTrue(blocks.none { it is MdBlock.Table })
    }

    @Test
    fun `a table with a leading and trailing pipe reads the same`() {
        val bare = Markdown.parse("| a | b |\n| --- | --- |\n| 1 | 2 |")
        val padded = Markdown.parse("| a | b |\n|---|---|\n| 1 | 2 |")
        assertEquals(
            bare.filterIsInstance<MdBlock.Table>().single(),
            padded.filterIsInstance<MdBlock.Table>().single()
        )
        assertEquals(listOf("1", "2"), bare.filterIsInstance<MdBlock.Table>().single().rows.single())
    }

    @Test
    fun `a row with fewer cells than the header still parses`() {
        val table = Markdown.parse("| a | b | c |\n| --- | --- | --- |\n| 1 | 2 |")
            .filterIsInstance<MdBlock.Table>().single()
        assertEquals(1, table.rows.size)
        assertEquals(listOf("1", "2"), table.rows.single())
    }
}
