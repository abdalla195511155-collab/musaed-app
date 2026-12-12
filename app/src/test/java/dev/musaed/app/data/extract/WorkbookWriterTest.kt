package dev.musaed.app.data.extract

import java.io.ByteArrayInputStream
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The workbook writer, checked the way it will be used: a four-sheet reconciliation written, then
 * read back by the reader that ships in this app.
 *
 * The round trip matters more than the zip: a writer can produce XML that looks right and a reader
 * that sees nothing. So every sheet name, every number and every date here is asserted on what
 * [TextExtraction] returns, and the styling is asserted on the parts the reader does not expose
 * (the style table, the frozen pane, the sheet direction).
 */
class WorkbookWriterTest {

    private val xlsxMime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    private fun workbook(): ByteArray = WorkbookWriter.write(
        listOf(
            WorkbookWriter.Sheet(
                name = "التسوية البنكية",
                title = listOf(
                    "شركة مشد" to "كشف حساب بنكي",
                    "الحساب" to "الراجحي 11905",
                    "الفترة" to "01/09/2026 - 30/09/2026",
                    "الطريقة" to "مطابقة بالمبلغ والاتجاه والتاريخ ±3 أيام"
                ),
                columns = listOf(
                    WorkbookWriter.Column("البند", WorkbookWriter.Kind.TEXT),
                    WorkbookWriter.Column("المبلغ", WorkbookWriter.Kind.MONEY)
                ),
                rows = listOf(
                    WorkbookWriter.Row(listOf("كشف الحساب"), WorkbookWriter.RowKind.BAND),
                    WorkbookWriter.Row(listOf("رصيد الافتتاح", "11,334.20")),
                    WorkbookWriter.Row(listOf("رصيد الإقفال", "13,193.85")),
                    WorkbookWriter.Row(listOf("دفتر الأستاذ"), WorkbookWriter.RowKind.BAND),
                    WorkbookWriter.Row(listOf("رصيد الإقفال", "13,193.85")),
                    WorkbookWriter.Row(listOf("الفرق", "0.00"), WorkbookWriter.RowKind.TOTAL)
                )
            ),
            WorkbookWriter.Sheet(
                name = "دفتر الأستاذ",
                columns = listOf(
                    WorkbookWriter.Column("تاريخ البنك", WorkbookWriter.Kind.DATE),
                    WorkbookWriter.Column("البيان", WorkbookWriter.Kind.TEXT),
                    WorkbookWriter.Column("المبلغ", WorkbookWriter.Kind.MONEY),
                    WorkbookWriter.Column("تاريخ الأستاذ", WorkbookWriter.Kind.DATE),
                    WorkbookWriter.Column("أيام الفرق", WorkbookWriter.Kind.NUMBER)
                ),
                rows = listOf(
                    WorkbookWriter.Row(listOf("08/09/2026", "شركة مشد", "572.00", "09/09/2026", "1")),
                    WorkbookWriter.Row(listOf("10/09/2026", "محطة النجاح", "-11,040.00", "10/09/2026", "0"))
                )
            ),
            WorkbookWriter.Sheet(
                name = "كشف البنك",
                columns = listOf(
                    WorkbookWriter.Column("التاريخ", WorkbookWriter.Kind.DATE),
                    WorkbookWriter.Column("البيان", WorkbookWriter.Kind.TEXT),
                    WorkbookWriter.Column("المبلغ", WorkbookWriter.Kind.MONEY),
                    WorkbookWriter.Column("الرصيد الجاري", WorkbookWriter.Kind.MONEY),
                    WorkbookWriter.Column("يتصل", WorkbookWriter.Kind.TEXT)
                ),
                rows = listOf(
                    WorkbookWriter.Row(listOf("30/09/2026", "شركة مشد", "572.00", "11,905.05", "نعم")),
                    WorkbookWriter.Row(listOf("30/09/2026", "محطة النجاح", "-11,040.00", "11,334.20", "نعم"))
                )
            ),
            WorkbookWriter.Sheet(
                name = "المطابقة اليومية",
                columns = listOf(
                    WorkbookWriter.Column("اليوم", WorkbookWriter.Kind.DATE),
                    WorkbookWriter.Column("مطابق", WorkbookWriter.Kind.NUMBER),
                    WorkbookWriter.Column("غير مطابق", WorkbookWriter.Kind.NUMBER)
                ),
                rows = listOf(
                    WorkbookWriter.Row(listOf("08/09/2026", "2", "0")),
                    WorkbookWriter.Row(listOf("10/09/2026", "1", "1"))
                )
            )
        )
    )

    private fun parts(bytes: ByteArray): Map<String, String> {
        val out = HashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                out[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return out
    }

    @Test
    fun `the reader finds the four sheets, in order and under their own names`() {
        val result = TextExtraction.extract(workbook(), xlsxMime, "reconciliation.xlsx")
        assertEquals(ExtractionStatus.OK, result.status)
        assertEquals(
            listOf("التسوية البنكية", "دفتر الأستاذ", "كشف البنك", "المطابقة اليومية"),
            result.tables.map { it.name }
        )
    }

    @Test
    fun `a money cell is a number the sheet can total, not text`() {
        val result = TextExtraction.extract(workbook(), xlsxMime, "reconciliation.xlsx")
        val pairs = result.tables.first { it.name == "دفتر الأستاذ" }
        // Row 0 is the header, so the first data row is row 1: "572.00" in column C.
        val amount = pairs.cell(1, 2)
        assertEquals(CellKind.NUMBER, amount?.kind)
        assertEquals(572.0, amount?.number ?: 0.0, 0.001)

        val payment = pairs.cell(2, 2)
        assertEquals(CellKind.NUMBER, payment?.kind)
        assertEquals(-11040.0, payment?.number ?: 0.0, 0.001)
    }

    @Test
    fun `a date stays a date, and reads back as one`() {
        val result = TextExtraction.extract(workbook(), xlsxMime, "reconciliation.xlsx")
        val pairs = result.tables.first { it.name == "دفتر الأستاذ" }
        val date = pairs.cell(1, 0)
        assertEquals(CellKind.DATE, date?.kind)
        assertEquals("2026-09-08", date?.text)
    }

    @Test
    fun `the header row is styled and frozen, and the sheet runs right to left`() {
        val xml = parts(workbook())
        val summary = xml.getValue("xl/worksheets/sheet1.xml")
        assertTrue("the pane above the table is frozen", summary.contains("state=\"frozen\""))
        assertTrue("an Arabic sheet is laid out right to left", summary.contains("rightToLeft=\"1\""))
        // The title block is four rows, then a blank line, so the header is row 6.
        assertTrue("the header cell carries the header style", summary.contains("<c r=\"A6\" s=\"4\""))
        assertTrue("a band spans the table", summary.contains("s=\"8\""))

        val styles = xml.getValue("xl/styles.xml")
        assertTrue("the header fill is the dark blue", styles.contains("FF1F3864"))
        assertTrue("money carries a thousands separator and two decimals", styles.contains("#,##0.00"))
        assertTrue("dates have their own format", styles.contains("yyyy-mm-dd"))
        assertTrue("cells carry a thin border", styles.contains("style=\"thin\""))
    }

    @Test
    fun `a sheet with no title block freezes its header and nothing else`() {
        val xml = parts(
            WorkbookWriter.write(
                listOf(
                    WorkbookWriter.Sheet(
                        name = "مطابقات",
                        columns = listOf(
                            WorkbookWriter.Column("البيان", WorkbookWriter.Kind.TEXT),
                            WorkbookWriter.Column("المبلغ", WorkbookWriter.Kind.MONEY)
                        ),
                        rows = listOf(
                            WorkbookWriter.Row(listOf("شركة مشد", "572.00")),
                            WorkbookWriter.Row(listOf("محطة النجاح", "-11,040.00"))
                        )
                    )
                )
            )
        )
        val sheet = xml.getValue("xl/worksheets/sheet1.xml")

        // The header is row 1, so exactly one row is frozen and the first data row stays scrollable.
        assertTrue("only the header row is frozen: $sheet", sheet.contains("ySplit=\"1\""))
        assertTrue("the pane starts at the first data row", sheet.contains("topLeftCell=\"A2\""))
        assertTrue("the header cell is in row 1", sheet.contains("<c r=\"A1\" s=\"4\""))
        assertTrue(
            "the used range covers the header and both data rows",
            sheet.contains("<dimension ref=\"A1:B3\"/>")
        )
    }

    @Test
    fun `column widths fit the content and are capped so amounts stay on screen`() {
        val xml = parts(workbook())
        val widths = Regex("""width="([0-9.]+)"""")
            .findAll(xml.getValue("xl/worksheets/sheet1.xml"))
            .map { it.groupValues[1].toDouble() }
            .toList()
        assertTrue("every column has a width", widths.size >= 2)
        assertTrue("no column is left at the default", widths.all { it >= 9 })
        assertTrue("a long description does not take the screen", widths.all { it <= 54 })
    }

    @Test
    fun `every number is a value, so nothing waits to be recalculated`() {
        val xml = parts(workbook())
        xml.filterKeys { it.startsWith("xl/worksheets/") }.forEach { (_, sheet) ->
            assertFalse("no formulas: the phone has to see the number", sheet.contains("<f>"))
        }
    }

    @Test
    fun `a column of text that is not money keeps its own format`() {
        assertEquals(WorkbookWriter.Kind.MONEY, WorkbookWriter.inferKind(listOf("46,481.00", "-11,040.00")))
        assertEquals(WorkbookWriter.Kind.DATE, WorkbookWriter.inferKind(listOf("08/09/2026", "2026-09-10")))
        assertEquals(WorkbookWriter.Kind.TEXT, WorkbookWriter.inferKind(listOf("حوالة فورية صادرة")))
        assertEquals(WorkbookWriter.Kind.TEXT, WorkbookWriter.inferKind(listOf("572.00", "غير مطابق")))
        // A count is a count: a page number formatted as money reads like a mistake.
        assertEquals(WorkbookWriter.Kind.NUMBER, WorkbookWriter.inferKind(listOf("1", "2", "3"), "page"))
        assertEquals(WorkbookWriter.Kind.NUMBER, WorkbookWriter.inferKind(listOf("6", "4"), "matched_count"))
        // A whole-number amount is still money when the column says it is.
        assertEquals(WorkbookWriter.Kind.MONEY, WorkbookWriter.inferKind(listOf("572", "100000"), "bank_amount"))
    }

    @Test
    fun `a summary column of amounts beside its formulas is money, not text`() {
        // The exact column B of the reconciliation summary the app writes: ten amounts and ten
        // formulas. Judged with the formulas in, nothing matched and every amount was stored as text.
        val column = listOf(
            "900000.00", "598362.81", "-854421.83", "=SUM(B5:B7)", "643940.98",
            "=ROUND(B8-B9,2)", "0", "0", "=B9+B11-B12", "900000.00",
            "=SUM('دفتر الأستاذ'!H2:H250)", "=-SUM('دفتر الأستاذ'!I2:I250)",
            "=SUM(B16:B18)", "=ROUND(B5-B16,2)", "='المطابقة اليومية'!I62",
            "=B19+B22+B23", "=ROUND(B13-B24,2)", "65", "351", "249"
        )
        assertEquals(WorkbookWriter.Kind.MONEY, WorkbookWriter.inferKind(column))
        // A column of nothing but formulas has no data to type: it stays text, and the formulas still
        // go in as formulas.
        assertEquals(WorkbookWriter.Kind.TEXT, WorkbookWriter.inferKind(listOf("=A1", "=A2")))
    }

    @Test
    fun `every part is well-formed XML, so a real spreadsheet app can open the file`() {
        // The app's own reader is forgiving: it walks the parts it needs and ignores the rest.
        // Excel, LibreOffice and anything else that opens the file are not, so every part has to
        // parse as XML on its own. This is the check that a missing quote in [Content_Types].xml
        // fails here instead of on the user's phone.
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        parts(workbook()).forEach { (name, body) ->
            factory.newDocumentBuilder().parse(InputSource(StringReader(body)))
        }
        val contentTypes = parts(workbook()).getValue("[Content_Types].xml")
        assertTrue(
            "each sheet has to be declared with a quoted path: $contentTypes",
            contentTypes.contains("""PartName="/xl/worksheets/sheet1.xml"""")
        )
    }
}
