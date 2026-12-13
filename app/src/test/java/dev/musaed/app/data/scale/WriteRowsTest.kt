package dev.musaed.app.data.scale

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

/**
 * The writer behind write_rows, tested on the thing that actually matters: what lands in the sheet.
 *
 * A workbook that looks right and holds its figures as text is the failure this tool exists to
 * prevent, so the assertions are made against the bytes of the file, not against the answer the
 * tool gives about itself: the cell for a number has no string type, the number is not in the
 * shared-string table, a formula is a formula, and the sheet a reader opens says the same values
 * back.
 */
class WriteRowsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val written = mutableListOf<File>()

    private val artifacts: (String, File, String) -> String = { name, file, mime ->
        val extension = if (mime == "text/csv") "csv" else "xlsx"
        val stored = if (name.endsWith(".$extension")) name else "$name.$extension"
        val copy = File(temp.root, stored)
        file.copyTo(copy, overwrite = true)
        written += copy
        stored
    }

    private fun call(json: String): Answer = ScaleTools.run(ScaleTools.WRITE_ROWS, json, { null }, artifacts)

    private fun sheetXml(file: File, index: Int = 1): String = ZipFile(file).use { zip ->
        val entry = zip.getEntry("xl/worksheets/sheet$index.xml") ?: error("no sheet$index in ${file.name}")
        zip.getInputStream(entry).readBytes().toString(Charsets.UTF_8)
    }

    private fun cellOf(xml: String, ref: String): String {
        val start = xml.indexOf("<c r=\"$ref\"")
        assertTrue("the workbook has no cell $ref", start >= 0)
        val end = xml.indexOf("</c>", start)
        return xml.substring(start, if (end < 0) xml.length else end + 4)
    }

    @Test
    fun `a number is stored as a number, not as text that looks like one`() {
        val answer = call(
            """
            {"name":"قيود-نوفمبر","sheets":[{"name":"قيد اليومية","columns":["البيان","مدين","دائن"],
            "rows":[["إجمالي المصروفات",{"number":3905.23},{"number":3905.23}]]}]}
            """.trimIndent()
        )
        assertFalse(answer.text, answer.isError)
        val file = written.single()
        val xml = sheetXml(file)

        // The cell carries a bare <v>, which is what makes it a number cell in the format.
        val debit = cellOf(xml, "B2")
        assertFalse("a number must not be written as a string cell: $debit", debit.contains("t=\"inlineStr\""))
        assertTrue("the figure must be the cell's own value: $debit", debit.contains("<v>3905.23</v>"))
        // And it must not be anywhere in the text of the sheet, which is where a figure stored as
        // text would be. A <v> is the number cell's own value, not text: only a <t> run counts.
        // This assertion used to look for ">3905.23<" anywhere in the sheet, which the number cell
        // itself contains - it failed on the cell the line above had just proved correct.
        assertFalse("the figure was also written as text", xml.contains(">3905.23</t>"))
    }

    @Test
    fun `a reader gets the number back as a number, and the column types itself`() {
        call(
            """
            {"name":"q","sheets":[{"name":"ورقة","columns":["البند","المبلغ"],
            "rows":[["أ",{"number":1200.5}],["ب",{"number":99.5}]]}]}
            """.trimIndent()
        )
        val file = written.single()
        Sources.open(file, "q.xlsx").use { source ->
            val rows = source.rows().toList()
            assertEquals(2, rows.size)
            assertEquals("1200.5", rows[0].cell(1))
            assertEquals("99.5", rows[1].cell(1))
        }
        val profile = FileProfile.ofFile(file, "q.xlsx")
        assertEquals(
            "a column of numbers must read as a number column",
            ColumnType.DECIMAL,
            profile.columns[1].type
        )
    }

    @Test
    fun `a string that looks like a number stays text, and the answer says so`() {
        val answer = call(
            """
            {"name":"s","sheets":[{"name":"ورقة","columns":["المبلغ"],
            "rows":[[{"text":"1,234.50"}],["3905.23"]]}]}
            """.trimIndent()
        )
        assertFalse(answer.text, answer.isError)
        val xml = sheetXml(written.single())
        assertTrue("a string must stay a string cell", cellOf(xml, "A2").contains("t=\"inlineStr\""))
        assertTrue("and its characters must be kept", cellOf(xml, "A2").contains("1,234.50"))
        // One cell, not two. {"text":"1,234.50"} was asked for as text, so it is not an accident
        // to report; the bare "3905.23" is a figure that arrived as a string, and that is the one
        // the answer has to name. The assertion used to demand 2 and the tool says 1, which is
        // the tool's own rule: it flags strings, not explicit text cells.
        assertTrue(
            "the answer has to say what it did with the figures: ${answer.text}",
            answer.text.contains("arrived as text") && answer.text.contains("1 cell(s)")
        )
    }

    @Test
    fun `a formula is written as a formula and points where it was told`() {
        call(
            """
            {"name":"f","sheets":[{"name":"قيد اليومية","columns":["مدين"],
            "rows":[[{"formula":"='تحليل الكشف'!L6"}],[{"formula":"=SUM(A2:A2)"}]]}]}
            """.trimIndent()
        )
        val xml = sheetXml(written.single())
        val first = cellOf(xml, "A2")
        assertTrue("a formula cell carries <f>: $first", first.contains("<f>"))
        assertTrue(first.contains("تحليل الكشف"))
        assertTrue("the leading = is not part of the stored formula", !first.contains("<f>="))
        assertTrue("the SUM row is a formula too", cellOf(xml, "A3").contains("SUM(A2:A2)"))
    }

    @Test
    fun `a sheet is right to left, frozen where it was told, and holds its sheets in order`() {
        call(
            """
            {"name":"b","sheets":[
            {"name":"قيد اليومية","rtl":true,"freeze_at":"A13","columns":["أ"],"rows":[["س"]]},
            {"name":"تحليل الكشف","rtl":true,"freeze_at":"D6","columns":["أ"],"rows":[["س"]]}]}
            """.trimIndent()
        )
        val file = written.single()
        val first = sheetXml(file, 1)
        assertTrue("the sheet must be right to left: $first", first.contains("rightToLeft=\"1\""))
        assertTrue("the freeze cell must be the one asked for", first.contains("topLeftCell=\"A13\""))
        assertTrue(sheetXml(file, 2).contains("topLeftCell=\"D6\""))
        val book = ZipFile(file).use { zip ->
            zip.getInputStream(zip.getEntry("xl/workbook.xml")).readBytes().toString(Charsets.UTF_8)
        }
        assertTrue(book.indexOf("قيد اليومية") < book.indexOf("تحليل الكشف"))
    }

    @Test
    fun `a figure sent as a string under number is refused, not converted`() {
        val answer = call(
            """
            {"name":"r","sheets":[{"name":"ورقة","columns":["م"],"rows":[[{"number":"3905.23"}]]}]}
            """.trimIndent()
        )
        assertTrue("a string under number must be refused", answer.isError)
        assertTrue(answer.text, answer.text.contains("which is a string"))
        assertTrue("nothing may be written when a cell is refused", written.isEmpty())
    }

    @Test
    fun `a cell that is not a cell is refused with the list of what a cell is`() {
        val list = call("""{"name":"x","sheets":[{"name":"و","columns":["م"],"rows":[[[1,2]]]}]}""")
        assertTrue(list.isError)
        assertTrue(list.text, list.text.contains("A cell holds one value"))

        val unknown = call("""{"name":"x","sheets":[{"name":"و","columns":["م"],"rows":[[{"amount":5}]]}]}""")
        assertTrue(unknown.isError)
        assertTrue(unknown.text, unknown.text.contains("is not a cell"))

        val boolean = call("""{"name":"x","sheets":[{"name":"و","columns":["م"],"rows":[[true]]}]}""")
        assertTrue(boolean.isError)
        assertTrue(boolean.text, boolean.text.contains("true/false"))

        val style = call(
            """{"name":"x","sheets":[{"name":"و","columns":["م"],"rows":[[{"text":"س","style":"sparkle"}]]}]}"""
        )
        assertTrue(style.isError)
        assertTrue(style.text, style.text.contains("is not a style this app draws"))
        assertTrue("nothing may be written when a cell is refused", written.isEmpty())
    }

    @Test
    fun `the totals row is drawn as a totals row and its figures stay numbers`() {
        call(
            """
            {"name":"t","sheets":[{"name":"ورقة","columns":["البند","مدين"],
            "rows":[["أ",{"number":10.5}],["ب",{"number":20.25}]],
            "total_row":["الإجمالي",{"formula":"=SUM(B2:B3)"}]}]}
            """.trimIndent()
        )
        val xml = sheetXml(written.single())
        val total = cellOf(xml, "A4")
        assertTrue("the totals row carries the totals style: $total", total.contains("s=\"4\""))
        assertTrue(cellOf(xml, "B4").contains("SUM(B2:B3)"))
    }
}
