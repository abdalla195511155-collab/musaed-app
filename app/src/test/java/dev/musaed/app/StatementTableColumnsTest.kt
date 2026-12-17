package dev.musaed.app

import dev.musaed.app.data.extract.Block
import dev.musaed.app.data.extract.Cell
import dev.musaed.app.data.extract.CellKind
import dev.musaed.app.data.extract.DocumentType
import dev.musaed.app.data.extract.ExtractionResult
import dev.musaed.app.data.extract.ExtractionStatus
import dev.musaed.app.data.extract.ExtractionTable
import dev.musaed.app.data.reconcile.StatementTableBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The statement reader on a page the reader rebuilt as a table of columns.
 *
 * This is the shape of his own statements: a JasperReports export whose runs line up vertically, so
 * the reader offers a table and the row reader that expected one cell per line rebuilt nothing from
 * it. The table path is what has to rebuild these rows, and this test builds that table by hand -
 * with invented figures, because his file must not be in this repository - so the arithmetic and
 * the balance chain are checked without a device.
 */
class StatementTableColumnsTest {

    /** A page as the reader offers it: one cell per column, the headings as the bank prints them. */
    private fun table(rows: List<List<String>>): ExtractionTable {
        val cells = ArrayList<Cell>()
        rows.forEachIndexed { row, values ->
            values.forEachIndexed { column, value ->
                cells += Cell(
                    address = Cell.addressOf(row, column),
                    row = row,
                    column = column,
                    kind = if (value.toDoubleOrNull() != null) CellKind.NUMBER else CellKind.TEXT,
                    text = value,
                    number = value.toDoubleOrNull()
                )
            }
        }
        return ExtractionTable(
            name = "page 2",
            rowCount = rows.size,
            columnCount = rows.maxOf { it.size },
            cells = cells
        )
    }

    private fun statement(pageCount: Int): ExtractionTable {
        val rows = ArrayList<List<String>>()
        rows += listOf("القناة", "الرصيد", "الحركة", "الوصف", "الوقت", "الهجري", "التاريخ")
        // Newest first, the way the bank prints it: each row's balance is the one above it minus
        // that row's movement.
        var balance = 54_782.25
        for (index in 0 until pageCount) {
            val movement = if (index % 3 == 0) -1_250.50 else 2_000.00
            rows += listOf(
                "الراجحي",
                balance.toString(),
                movement.toString(),
                "تحويل داخل الراجحي $index",
                "03:48",
                "1448-04-15",
                "26/09/2026"
            )
            balance = Math.round((balance - movement) * 100.0) / 100.0
        }
        return table(rows)
    }

    private fun extraction(table: ExtractionTable) = ExtractionResult(
        type = DocumentType.PDF,
        status = ExtractionStatus.OK,
        text = "",
        blocks = listOf(Block.Table(table)),
        pageCount = 1
    )

    @Test
    fun `rows are rebuilt from the table the reader offers`() {
        val result = StatementTableBuilder.build(extraction(statement(12)))
        assertEquals("every row of the table is a row of the statement", 12, result.rows.size)
        assertEquals("the running balance closes", 0, result.chainBreaks)
        assertEquals("the first row keeps the balance the statement printed", 54_782.25, result.rows.first().balance, 0.001)
        assertTrue("the account's dates are kept", result.rows.all { it.date == "2026-09-26" })
    }

    @Test
    fun `a broken chain is counted, not hidden`() {
        val rows = ArrayList<List<String>>()
        rows += listOf("القناة", "الرصيد", "الحركة", "الوصف", "الوقت", "الهجري", "التاريخ")
        rows += listOf("الراجحي", "1000.00", "-100.00", "سحب", "01:00", "1448-04-15", "26/09/2026")
        // The balance should read 1100, 1000, 900 under a movement of -100. It does not, on any
        // row: this is what a column read from the wrong place looks like.
        rows += listOf("الراجحي", "900.00", "-100.00", "سحب", "01:01", "1448-04-15", "26/09/2026")
        rows += listOf("الراجحي", "700.00", "-100.00", "سحب", "01:02", "1448-04-15", "26/09/2026")
        rows += listOf("الراجحي", "600.00", "-100.00", "سحب", "01:03", "1448-04-15", "26/09/2026")
        val result = StatementTableBuilder.build(extraction(table(rows)))
        assertEquals("the rows are read even when the chain is wrong", 4, result.rows.size)
        assertEquals("every jump is counted", 3, result.chainBreaks)
    }
}
