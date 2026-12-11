package dev.musaed.app.data.extract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests against real files, not mocks: every fixture under src/test/resources/extraction was
 * produced by a real tool (LibreOffice, PyMuPDF, a spreadsheet writer, a text editor) and is
 * committed alongside these tests.
 */
class TextExtractionTest {

    private fun fixture(name: String): ByteArray =
        javaClass.getResourceAsStream("/extraction/$name")?.use { it.readBytes() }
            ?: error("fixture $name is missing from src/test/resources/extraction")

    // ------------------------------------------------------------------ PDF: Arabic, simple fonts

    @Test
    fun `arabic pdf text comes back in reading order`() {
        val result = TextExtraction.extract(fixture("report-with-table.pdf"), "application/pdf")

        assertEquals(ExtractionStatus.OK, result.status)
        assertEquals(DocumentType.PDF, result.type)
        assertEquals(1, result.pageCount)
        assertTrue("Arabic title missing, got:\n${result.text}", result.text.contains("تقرير المشروع"))
        assertTrue("table header missing, got:\n${result.text}", result.text.contains("الصنف"))
        assertTrue("table header missing, got:\n${result.text}", result.text.contains("الكمية"))
        assertTrue("row missing, got:\n${result.text}", result.text.contains("شحن"))
        assertTrue("closing line missing, got:\n${result.text}", result.text.contains("انتهى التقرير"))
        // The Latin line keeps its own order and its own letters.
        assertTrue(result.text.contains("Al Awael Trading Co."))
        // No mangled text: nothing undecodable was left in the output.
        assertFalse("replacement characters leaked: ${result.text}", result.text.contains('\uFFFD'))
        assertNull(result.reason)
    }

    @Test
    fun `arabic pdf text is not reversed`() {
        val text = TextExtraction.extract(fixture("report-with-table.pdf"), "application/pdf").text
        // "تقرير المشروع" reversed would be "عورشملا ريرقت": assert the logical order explicitly.
        assertTrue(text.contains("تقرير المشروع"))
        assertFalse(text.contains("عورشملا ريرقت"))
        assertEquals("تقرير المشروع", text.lines().first().trim())
    }

    // ------------------------------------------------------------------ PDF: two-byte Identity-H

    @Test
    fun `pdf with an identity-h cid font is decoded through its ToUnicode cmap`() {
        val result = TextExtraction.extract(fixture("arabic-identity-h.pdf"), "application/pdf")

        assertEquals(ExtractionStatus.OK, result.status)
        assertEquals(1, result.pageCount)
        // Two-byte glyph codes mapped back to letters, then put in reading order.
        assertTrue("got:\n${result.text}", result.text.contains("تقرير المشروع"))
        assertTrue("got:\n${result.text}", result.text.contains("الصنف: شحن"))
        assertFalse("presentation forms were not normalised: ${result.text}", result.text.any { it.code in 0xFE70..0xFEFF })
    }

    // ------------------------------------------------------------------ PDF: undecodable font

    @Test
    fun `a pdf whose font has no ToUnicode map is reported as partial instead of returning garbage`() {
        // A two-byte CID font with no /ToUnicode: the codes are glyph ids, so nothing about them
        // can be trusted as text.
        val content = "BT /F1 12 Tf 72 700 Td <000100020003> Tj ET"
        val pdf = buildString {
            append("%PDF-1.4\n")
            append("1 0 obj\n<< /Type /Page /Contents 2 0 R /Resources << /Font << /F1 3 0 R >> >> >>\nendobj\n")
            append("2 0 obj\n<< /Length ${content.length} >>\nstream\n$content\nendstream\nendobj\n")
            append("3 0 obj\n<< /Type /Font /Subtype /Type0 /BaseFont /NotThere /Encoding /Identity-H >>\nendobj\n")
            append("trailer\n<<>>\n%%EOF")
        }.toByteArray(Charsets.ISO_8859_1)

        val result = TextExtraction.extract(pdf, "application/pdf")

        assertEquals(ExtractionStatus.PARTIAL, result.status)
        assertNotNull(result.reason)
        assertTrue("reason should name the font: ${result.reason}", result.reason!!.contains("F1"))
        assertFalse("glyph ids must not be emitted as text: '${result.text}'", result.text.contains("\u0001"))
    }

    // ------------------------------------------------------------------ XLSX

    @Test
    fun `xlsx keeps numbers as numbers with their own cell addresses`() {
        val result = TextExtraction.extract(fixture("sales-workbook.xlsx"), "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")

        assertEquals(ExtractionStatus.OK, result.status)
        assertEquals(DocumentType.XLSX, result.type)
        val sales = result.tables.first { it.name == "Sales" }

        val units = sales.cell("B2")
        assertNotNull("B2 is missing", units)
        assertEquals(CellKind.NUMBER, units!!.kind)
        assertEquals(1200.0, units.number!!, 0.0001)
        assertEquals("1200", units.text)

        val revenue = sales.cell("C2")!!
        assertEquals(CellKind.NUMBER, revenue.kind)
        assertEquals(45750.25, revenue.number!!, 0.0001)

        // A negative number and a zero stay numbers, not blank cells.
        assertEquals(CellKind.NUMBER, sales.cell("C4")!!.kind)
        assertEquals(-1250.75, sales.cell("C4")!!.number!!, 0.0001)
        assertEquals(0.0, sales.cell("B4")!!.number!!, 0.0001)

        // Labels stay text.
        assertEquals(CellKind.TEXT, sales.cell("A2")!!.kind)
        assertEquals("Riyadh", sales.cell("A2")!!.text)
    }

    @Test
    fun `xlsx keeps empty cells and their addresses`() {
        val result = TextExtraction.extract(fixture("sales-workbook.xlsx"), "xlsx")
        val sales = result.tables.first { it.name == "Sales" }

        // Row 5 has no date: the cell still exists at D5, marked empty, so addresses stay aligned.
        val gap = sales.cell("D5")
        assertNotNull("D5 should exist as an empty cell", gap)
        assertTrue(gap!!.isEmpty)
        assertEquals(4, gap.row)
        assertEquals(3, gap.column)
        assertEquals(5, sales.rowCount)
        assertEquals(4, sales.columnCount)
        assertEquals(
            listOf("A1", "B1", "C1", "D1", "A2", "B2", "C2", "D2", "A3", "B3", "C3", "D3", "A4", "B4", "C4", "D4", "A5", "B5", "C5", "D5"),
            sales.cells.map { it.address }
        )
    }

    @Test
    fun `xlsx reads every sheet in workbook order and dates as dates`() {
        val result = TextExtraction.extract(fixture("sales-workbook.xlsx"), "xlsx")

        assertEquals(listOf("Sales", "Summary", "ملاحظات"), result.tables.map { it.name })
        assertEquals(3, result.pageCount)

        val sales = result.tables.first { it.name == "Sales" }
        val month = sales.cell("D2")!!
        assertEquals(CellKind.DATE, month.kind)
        assertEquals("2026-03-15", month.text)

        // A formula cell keeps the value the spreadsheet application saved for it.
        val summary = result.tables.first { it.name == "Summary" }
        assertEquals(CellKind.NUMBER, summary.cell("B1")!!.kind)
        assertEquals(2224.0, summary.cell("B1")!!.number!!, 0.0001)

        // An Arabic sheet name survives.
        val notes = result.tables.first { it.name == "ملاحظات" }
        assertEquals("تمت المراجعة", notes.cell("A2")!!.text)
    }

    // ------------------------------------------------------------------ DOCX

    @Test
    fun `docx extracts paragraphs and tables in document order`() {
        val result = TextExtraction.extract(fixture("report-with-table.docx"), "application/vnd.openxmlformats-officedocument.wordprocessingml.document")

        assertEquals(ExtractionStatus.OK, result.status)
        assertEquals(DocumentType.DOCX, result.type)
        assertEquals(4, result.blocks.size)
        assertEquals(Block.Paragraph("تقرير المشروع"), result.blocks[0])
        assertEquals(Block.Paragraph("Al Awael Trading Co."), result.blocks[1])
        assertTrue("third block should be the table", result.blocks[2] is Block.Table)
        assertEquals(Block.Paragraph("انتهى التقرير"), result.blocks[3])
    }

    @Test
    fun `docx table cells keep their addresses and text`() {
        val result = TextExtraction.extract(fixture("report-with-table.docx"), "docx")
        val table = result.tables.single()

        assertEquals(3, table.rowCount)
        assertEquals(3, table.columnCount)
        assertEquals("الصنف", table.cell("A1")!!.text)
        assertEquals("السعر", table.cell("C1")!!.text)
        assertEquals("شحن", table.cell("A2")!!.text)
        assertEquals("12", table.cell("B2")!!.text)
        assertEquals("450.5", table.cell("C3")!!.text)
        assertEquals("تخزين", table.cell(2, 0)!!.text)
    }

    // ------------------------------------------------------------------ CSV

    @Test
    fun `csv handles quoted fields with commas and embedded newlines`() {
        val result = TextExtraction.extract(fixture("orders.csv"), "text/csv")

        assertEquals(ExtractionStatus.OK, result.status)
        val table = result.tables.single()
        assertEquals(4, table.rowCount)
        assertEquals(4, table.columnCount)

        // "Al Awael, Trading Co." is one field, comma and all.
        assertEquals("Al Awael, Trading Co.", table.cell("B2")!!.text)
        // The embedded newline belongs to the field, not to the row structure.
        assertEquals("Line one\nLine two", table.cell("C2")!!.text)
        // Doubled quotes become one quote, and the comma inside stays inside.
        assertEquals("شركة \"النخيل\" للتجارة", table.cell("B3")!!.text)
        assertEquals("ملاحظة\nثانية", table.cell("C3")!!.text)
        assertEquals("Quote \"inside\" a field", table.cell("C4")!!.text)
        assertEquals("1200.50", table.cell("D2")!!.text)
    }

    @Test
    fun `csv text keeps the rows and their quoting`() {
        val result = TextExtraction.extract(fixture("orders.csv"), "csv")
        assertTrue(result.text.startsWith("order_id,customer,notes,amount"))
        assertTrue(result.text.contains("\"Al Awael, Trading Co.\""))
    }

    // ------------------------------------------------------------------ plain text encodings

    @Test
    fun `windows-1256 text is detected and decoded`() {
        val result = TextExtraction.extract(fixture("arabic-windows-1256.txt"), "text/plain")

        assertEquals(ExtractionStatus.OK, result.status)
        assertEquals("windows-1256", result.encoding)
        assertTrue(result.text.startsWith("تقرير المبيعات الشهري"))
        assertTrue(result.text.contains("بلغت المبيعات 45,750.25 ريال في منطقة الرياض."))
        assertTrue(result.text.contains("شركة النخيل للتجارة"))
        assertFalse("replacement characters leaked: ${result.text}", result.text.contains('\uFFFD'))
    }

    @Test
    fun `utf-8 with a bom is detected and the bom is not kept`() {
        val result = TextExtraction.extract(fixture("arabic-utf8-bom.txt"), "text/plain")

        assertEquals("UTF-8", result.encoding)
        assertEquals('ت', result.text.first())
        assertTrue(result.text.startsWith("تقرير المبيعات الشهري"))
        assertFalse(result.text.startsWith("\uFEFF"))
    }

    @Test
    fun `the same text decodes identically from both encodings`() {
        val from1256 = TextExtraction.extract(fixture("arabic-windows-1256.txt"), "text/plain")
        val fromUtf8 = TextExtraction.extract(fixture("arabic-utf8-bom.txt"), "text/plain")
        assertEquals(fromUtf8.text, from1256.text)
    }

    // ------------------------------------------------------------------ failure modes

    @Test
    fun `a corrupt pdf fails with a reason and does not throw`() {
        val result = TextExtraction.extract(fixture("corrupt.pdf"), "application/pdf")

        assertEquals(ExtractionStatus.UNSUPPORTED, result.status)
        assertNotNull(result.reason)
        assertTrue("reason should say what went wrong: ${result.reason}", result.reason!!.isNotBlank())
        assertEquals("", result.text)
        assertFalse(result.isUsable)
    }

    @Test
    fun `a corrupt docx fails with a reason and does not throw`() {
        val result = TextExtraction.extract(fixture("corrupt.docx"), "docx")

        assertEquals(ExtractionStatus.UNSUPPORTED, result.status)
        assertTrue("reason should mention the container: ${result.reason}", result.reason!!.contains("corrupt"))
        assertEquals("", result.text)
    }

    @Test
    fun `an unknown format is unsupported with a reason`() {
        val result = TextExtraction.extract("hello".toByteArray(), "application/octet-stream", "thing.bin")
        assertEquals(ExtractionStatus.UNSUPPORTED, result.status)
        assertTrue(result.reason!!.contains("no extractor"))
    }

    @Test
    fun `an empty file is unsupported with a reason`() {
        val result = TextExtraction.extract(ByteArray(0), "application/pdf")
        assertEquals(ExtractionStatus.UNSUPPORTED, result.status)
        assertEquals("the file is empty", result.reason)
    }

    // ------------------------------------------------------------------ the contract itself

    @Test
    fun `the declared type can be a mime type or an extension`() {
        assertEquals(DocumentType.PDF, DocumentType.fromDeclared("application/pdf"))
        assertEquals(DocumentType.PDF, DocumentType.fromDeclared("PDF"))
        assertEquals(DocumentType.XLSX, DocumentType.fromDeclared("application/octet-stream", "book.xlsx"))
        assertEquals(DocumentType.CSV, DocumentType.fromDeclared("text/csv; charset=utf-8"))
        assertEquals(DocumentType.DOCX, DocumentType.fromDeclared(null, "letter.DOCX"))
        assertEquals(DocumentType.UNKNOWN, DocumentType.fromDeclared(null, null))
    }

    @Test
    fun `cell addresses are spelled the way spreadsheets spell them`() {
        assertEquals("A1", Cell.addressOf(0, 0))
        assertEquals("B3", Cell.addressOf(2, 1))
        assertEquals("Z1", Cell.addressOf(0, 25))
        assertEquals("AA1", Cell.addressOf(0, 26))
        assertEquals("AB2", Cell.addressOf(1, 27))
        assertEquals("A", Cell.columnName(0))
        assertEquals("Z", Cell.columnName(25))
        assertEquals("AA", Cell.columnName(26))
    }

    @Test
    fun `extraction is deterministic`() {
        val bytes = fixture("sales-workbook.xlsx")
        val first = TextExtraction.extract(bytes, "xlsx")
        val second = TextExtraction.extract(bytes, "xlsx")
        assertEquals(first, second)
    }

    @Test
    fun `extraction does not depend on the file name when the type is declared`() {
        val bytes = fixture("orders.csv")
        assertEquals(
            TextExtraction.extract(bytes, "text/csv").text,
            TextExtraction.extract(bytes, "text/csv", "renamed-without-extension").text
        )
    }
}
