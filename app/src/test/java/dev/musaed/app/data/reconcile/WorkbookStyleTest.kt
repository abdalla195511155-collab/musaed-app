package dev.musaed.app.data.reconcile

import dev.musaed.app.data.ArtifactWriter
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
        val sheets = (1..4).map { xml.getValue("xl/worksheets/sheet$it.xml") }
        sheets.forEachIndexed { index, sheet ->
            assertTrue(
                "sheet ${index + 1} is laid out right to left, like the reference",
                sheet.contains("rightToLeft=\"1\"")
            )
        }
        assertTrue(
            "the summary is a page of sections, so it is not frozen",
            !sheets[0].contains("state=\"frozen\"")
        )
        sheets.drop(1).forEachIndexed { index, sheet ->
            assertTrue("sheet ${index + 2} freezes its header row", sheet.contains("state=\"frozen\""))
        }
    }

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
        return WorkbookWriter.write(ArtifactWriter.sheetsOf(content))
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
