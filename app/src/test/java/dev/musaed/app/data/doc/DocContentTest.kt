package dev.musaed.app.data.doc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reading a report's body into the blocks both writers lay out.
 *
 * The model writes a report the way it writes an answer: `# ` for a heading, `- ` for a bullet, a
 * markdown table for a table, and prose in between. It may also send the same thing as JSON, which
 * is the only shape that can carry a comma or a line break inside a cell. Both have to mean the
 * same report, because the two formats read the blocks, not the text.
 */
class DocContentTest {

    @Test
    fun `markup becomes headings, prose, bullets and a table`() {
        val body = """
            # تقرير التسوية
            ## الملخص التنفيذي
            إجمالي الإيرادات 1,234,567.89 ريال،
            والصافي 246,913.57 ريال.

            - رصيد البنك 1,234,567.89
            - الفرق 0.00

            | البند | المبلغ (ريال) | النسبة |
            | --- | --- | --- |
            | إيرادات المبيعات | 1,234,567.89 | 78% |
        """.trimIndent()

        val blocks = DocContent.parse(body)

        assertEquals("heading, heading, paragraph, bullets, table", 5, blocks.size)
        assertEquals(DocBlock.Heading(1, "تقرير التسوية"), blocks[0])
        assertEquals(DocBlock.Heading(2, "الملخص التنفيذي"), blocks[1])
        assertEquals(
            "two source lines are one paragraph, not two",
            "إجمالي الإيرادات 1,234,567.89 ريال، والصافي 246,913.57 ريال.",
            (blocks[2] as DocBlock.Paragraph).text
        )
        assertEquals(listOf("رصيد البنك 1,234,567.89", "الفرق 0.00"), (blocks[3] as DocBlock.Bullets).items)
        val table = blocks[4] as DocBlock.Table
        assertEquals(listOf("البند", "المبلغ (ريال)", "النسبة"), table.header)
        assertEquals(1, table.rows.size)
        assertEquals(
            "a figure column is read off its cells, not guessed from the header",
            listOf(DocBlock.Table.Align.TEXT, DocBlock.Table.Align.NUMBER, DocBlock.Table.Align.NUMBER),
            table.align
        )
    }

    @Test
    fun `the dash row of a markdown table is not data`() {
        val blocks = DocContent.parse(
            """
            | a | b |
            |:---|---:|
            | 1 | 2 |
            """.trimIndent()
        )
        val table = blocks.single() as DocBlock.Table
        assertEquals("the separator row never becomes a row of the table", 1, table.rows.size)
        assertEquals(listOf("1", "2"), table.rows.single())
    }

    @Test
    fun `a json body carries a cell with a comma and a line break`() {
        val body = """
            {"title":"تقرير","blocks":[
              {"type":"heading","level":1,"text":"الملخص"},
              {"type":"paragraph","text":"سطر\nسطر تاني"},
              {"type":"table","header":["البند","المبلغ"],"rows":[["اعتماد فوق 50,000 ريال","50000"]]}
            ]}
        """.trimIndent()

        val blocks = DocContent.parse(body)

        assertEquals("تقرير", DocContent.titleOf(body))
        assertEquals(3, blocks.size)
        assertEquals("سطر\nسطر تاني", (blocks[1] as DocBlock.Paragraph).text)
        val table = blocks[2] as DocBlock.Table
        assertEquals("the comma inside the cell is part of the cell", "اعتماد فوق 50,000 ريال", table.rows[0][0])
    }

    @Test
    fun `a json table pads a short row to the width of the header`() {
        val blocks = DocContent.parse(
            """[{"type":"table","header":["a","b","c"],"rows":[["1","2"]]}]"""
        )
        val table = blocks.single() as DocBlock.Table
        assertEquals(3, table.rows.single().size)
        assertEquals("", table.rows.single()[2])
    }

    @Test
    fun `an empty body is no blocks, never an empty file`() {
        assertTrue(DocContent.parse("   \n\n ").isEmpty())
    }

    @Test
    fun `a title block line is prose, not a heading`() {
        val blocks = DocContent.parse("@ العميل: شركة النور")
        assertEquals(DocBlock.Paragraph("العميل: شركة النور"), blocks.single())
    }

    @Test
    fun `a hash inside a line is not a heading`() {
        val blocks = DocContent.parse("الرقم #12 في القائمة")
        assertEquals(DocBlock.Paragraph("الرقم #12 في القائمة"), blocks.single())
    }
}
