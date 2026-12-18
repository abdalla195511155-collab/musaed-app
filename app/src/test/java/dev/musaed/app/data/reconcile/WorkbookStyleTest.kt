package dev.musaed.app.data.reconcile

import dev.musaed.app.data.ArtifactWriter
import dev.musaed.app.data.ArtifactWriter.WorkbookStyle
import dev.musaed.app.data.extract.WorkbookWriter
import java.util.zip.ZipInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The workbook's presentation, held to the spec in `reconciliation/workbook-style.json`.
 *
 * What that spec is: widths, fonts, fills, number formats, freeze panes and right-to-left, read cell
 * by cell out of the reconciliation workbook this one was compared against. The reference itself is
 * not in this repository - it is a real bank statement - so this test can only catch a workbook that
 * drifts away from what was encoded. It cannot catch a property of the reference that nobody
 * encoded, and it does not pretend to.
 */
class WorkbookStyleTest {

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/reconciliation/$name")!!.use { it.readBytes() }

    private fun spec(): String = String(resource("workbook-style.json"), Charsets.UTF_8)

    /** The widths the spec records for one sheet, in column order. */
    private fun specWidths(spec: String, sheet: String): List<Double> {
        val block = spec.substringAfter("\"$sheet\": {", "")
        assertTrue("the spec has a block for $sheet", block.isNotEmpty())
        val widths = block.substringAfter("\"widths\": {", "").substringBefore("}")
        // json.dumps writes each list item on its own line, so the number is not on the key's line.
        return Regex("\"([A-Z]+)\": \\[\\s*([0-9.]+),")
            .findAll(widths)
            .map { it.groupValues[2].toDouble() }
            .toList()
    }

    @Test
    fun `the widths the workbook uses are the widths the spec records`() {
        val spec = spec()
        ArtifactWriter.RECONCILIATION_WIDTHS.forEach { (sheet, widths) ->
            assertEquals("widths for $sheet", specWidths(spec, sheet), widths)
        }
        assertEquals(
            "every sheet the spec names has widths",
            setOf("التسوية البنكية", "دفتر الأستاذ", "كشف البنك", "المطابقة اليومية"),
            ArtifactWriter.RECONCILIATION_WIDTHS.keys
        )
    }

    @Test
    fun `every sheet runs right to left, and the data sheets freeze their header`() {
        val xml = parts(report())
        // Every worksheet the workbook holds, in order: the request's three and the contract's four.
        val sheets = xml.keys
            .filter { it.matches(Regex("xl/worksheets/sheet\\d+\\.xml")) }
            .sortedBy { it.removePrefix("xl/worksheets/sheet").removeSuffix(".xml").toInt() }
            .map { xml.getValue(it) }
        sheets.forEachIndexed { index, sheet ->
            assertTrue(
                "sheet ${index + 1} is laid out right to left, like the reference",
                sheet.contains("rightToLeft=\"1\"")
            )
        }
        assertTrue(
            "the summary is a page of sections, so it is not frozen",
            !summarySheet().contains("state=\"frozen\"")
        )
        sheets.filter { it != summarySheet() }.forEachIndexed { index, sheet ->
            assertTrue("sheet ${index + 2} freezes its header row", sheet.contains("state=\"frozen\""))
        }
    }

    /**
     * The worksheet part that holds the named sheet, wherever it sits in the workbook.
     *
     * These assertions used to read `sheet1.xml` and `sheet2.xml`, which was true while the
     * workbook held the contract's four sheets in that order. It now opens with the three the
     * request names - «المطابقة»، «ملخص»، «شهري» - and the contract's sheets follow, so a position
     * says nothing about which sheet is which. The name does.
     *
     * [marker] is either markup the sheet carries itself (a merged range) or a word a cell prints
     * (a column header). A word is not in the sheet part at all: this writer, like Excel, keeps
     * every text cell in `xl/sharedStrings.xml` and puts only its index in the cell, so a search of
     * the sheet body for the word finds nothing and a search of the shared table for the index
     * finds the sheet. Both are accepted here, and a word is looked up both ways.
     */
    private fun sheetPart(marker: String): String {
        val all = parts(report())
        val index = sharedStrings(all).indexOf(marker)
        val cell = if (index < 0) null else "t=\"s\"><v>$index</v>"
        val found = all.entries.firstOrNull { (path, body) ->
            path.startsWith("xl/worksheets/sheet") &&
                (body.contains(marker) || (cell != null && body.contains(cell)))
        }
        return found?.value ?: error("no worksheet holds «$marker»")
    }

    /** The workbook's shared string table, in the order the cells index into it. */
    private fun sharedStrings(parts: Map<String, String>): List<String> {
        val table = parts["xl/sharedStrings.xml"].orEmpty()
        return Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL)
            .findAll(table)
            .map { item ->
                Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(item.groupValues[1])
                    .joinToString("") { part -> part.groupValues[1] }
            }
            .toList()
    }

    /** The summary sheet, found by the merged note rows only it has. */
    private fun summarySheet(): String = sheetPart("<mergeCells")

    /** The ledger sheet, found by its own status column, which no other sheet carries. */
    private fun ledgerSheet(): String = sheetPart("حالة المطابقة")

    @Test
    fun `the fonts, the money format and the header fill are the reference's own`() {
        val styles = parts(report()).getValue("xl/styles.xml")
        assertTrue("the workbook is set in Arial", styles.contains("<name val=\"Arial\"/>"))
        assertTrue("money is blue, as the reference prints it", styles.contains("FF0000FF"))
        assertTrue(
            "money carries the reference's format, negatives in red brackets",
            styles.contains("#,##0.00;[Red](#,##0.00);-")
        )
        assertTrue("the header fill is the dark blue", styles.contains("FF1F3864"))
        assertTrue("dates have their own format", styles.contains("yyyy-mm-dd"))
    }

    @Test
    fun `the summary's note rows are merged across its three columns`() {
        val summary = summarySheet()
        assertTrue("the sheet declares merged ranges", summary.contains("<mergeCells count=\"6\">"))
        for (row in 34..39) {
            assertTrue(
                "note row $row is merged across A:C, as the reference merges it",
                summary.contains("<mergeCell ref=\"A$row:C$row\"/>")
            )
        }
    }

    @Test
    fun `the derived figures are formulas that point at the right sheets, not answers`() {
        val summary = summarySheet()
        assertTrue("the computed closing sums the statement side", summary.contains("<f>SUM(B5:B7)</f>"))
        assertTrue("the check subtracts the printed closing", summary.contains("<f>ROUND(B8-B9,2)</f>"))
        assertTrue("the adjusted bank balance uses the two transit rows", summary.contains("<f>B9+B11-B12</f>"))
        assertTrue(
            "the debit total sums the ledger sheet's own column",
            summary.contains("<f>SUM(&apos;دفتر الأستاذ&apos;!H2:H315)</f>")
        )
        assertTrue(
            "the credit total sums the ledger sheet's other column",
            summary.contains("<f>-SUM(&apos;دفتر الأستاذ&apos;!I2:I315)</f>")
        )
        // This used to assert a cross-sheet formula, 'المطابقة اليومية'!I62, for the residual. That
        // formula pointed at a cell in a sheet the reader had to open and follow, and the polish
        // pass could not evaluate it - so the cell it fed was filled with an inferred number. The
        // residual is now a number the report computes from the same daily rows the sheet prints,
        // and the assertion is that no cross-sheet reference is left in the summary.
        assertTrue(
            "the residual is a number computed here, not a reference into another sheet",
            summary.contains("صافي الحركات بلا مقابل") && !summary.contains("المطابقة اليومية&apos;!I")
        )
        assertTrue("the final difference is the two adjusted balances", summary.contains("<f>ROUND(B13-B24,2)</f>"))
    }

    @Test
    fun `ledger sheet includes matched and unmatched postings and agrees with the attached GL`() {
        val xml = parts(report())
        val ledger = ledgerSheet()
        fun sumColumn(col: String): java.math.BigDecimal = Regex(
            "<c r=\"" + col + "([0-9]+)\"(?![^>]*\\bt=)[^>]*><v>(-?[0-9.]+)</v></c>"
        ).findAll(ledger).filter { it.groupValues[1].toInt() > 1 }.fold(java.math.BigDecimal.ZERO) { sum, cell ->
            sum + cell.groupValues[2].toBigDecimal()
        }.setScale(2)
        assertEquals("314 postings plus header", 315, Regex("<row r=").findAll(ledger).count())
        // Independent Decimal totals from the generated GL (posting rows, not the opening row).
        assertEquals("324971.29".toBigDecimal(), sumColumn("H"))
        assertEquals("378576.49".toBigDecimal(), sumColumn("I"))
        assertTrue(xml.getValue("xl/sharedStrings.xml").contains("غير مطابق"))
    }

    /** The workbook the app itself would write for the fixture: same report, same writer. */
    private fun report(): ByteArray {
        val text = ReconcileFiles.run(
            bankName = "statement-september-2026.pdf",
            bankBytes = resource("statement-september-2026.pdf"),
            bankType = "application/pdf",
            ledgerName = "gl-september-2026.xlsx",
            ledgerBytes = resource("gl-september-2026.xlsx"),
            ledgerType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            windowDays = 3
        ).text
        val content = text.substring(text.indexOf("\n## ") + 1)
        return WorkbookWriter.write(ArtifactWriter.sheetsOf(content, WorkbookStyle.RECONCILIATION))
    }

    private fun parts(bytes: ByteArray): Map<String, String> {
        val out = HashMap<String, String>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                out[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
            }
        }
        return out
    }
}
