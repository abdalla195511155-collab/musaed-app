package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.WorkbookWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A bank export that is a spreadsheet, which is the shape a real statement arrives in today.
 *
 * The measured failure: an ordinary 1,501-row xlsx export was refused twice with «Its text does not
 * look like a statement table» while `profile_file` read the same file correctly a second later.
 * The tool was built around PDF statements, so the rows it needed were already in cells and it
 * never looked at them. These tests build a real workbook with the app's own writer and read it
 * back through the same path the tool uses, so a spreadsheet that stops being readable fails here.
 *
 * The PDF path is deliberately untouched by this change, and its own tests still run.
 */
class SpreadsheetStatementTest {

    private val xlsx = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    /** The statement as a bank exports it: a header row, an opening balance, then the movements. */
    private fun statementWorkbook(rows: Int): ByteArray {
        val columns = listOf(
            WorkbookWriter.Column("التاريخ", WorkbookWriter.Kind.TEXT),
            WorkbookWriter.Column("البيان", WorkbookWriter.Kind.TEXT),
            WorkbookWriter.Column("مدين", WorkbookWriter.Kind.MONEY),
            WorkbookWriter.Column("دائن", WorkbookWriter.Kind.MONEY),
            WorkbookWriter.Column("الرصيد", WorkbookWriter.Kind.MONEY)
        )
        val data = ArrayList<WorkbookWriter.Row>()
        data += WorkbookWriter.Row(listOf("", "رصيد افتتاحي", "", "", "1000.00"))
        var balance = 1000.0
        for (index in 1..rows) {
            val day = (index % 28) + 1
            val date = "%02d/09/2026".format(day)
            val debit = if (index % 2 == 0) "%.2f".format(50.0 + index) else ""
            val credit = if (index % 2 == 0) "" else "%.2f".format(70.0 + index)
            balance += if (index % 2 == 0) -(50.0 + index) else (70.0 + index)
            data += WorkbookWriter.Row(listOf(date, "حركة $index", debit, credit, "%.2f".format(balance)))
        }
        return WorkbookWriter.write(
            listOf(WorkbookWriter.Sheet(name = "كشف", columns = columns, rows = data))
        )
    }

    /** The ledger side, in the two-column shape the ledger reader expects. */
    private fun ledgerWorkbook(rows: Int): ByteArray {
        val columns = listOf(
            WorkbookWriter.Column("التاريخ", WorkbookWriter.Kind.TEXT),
            WorkbookWriter.Column("البيان", WorkbookWriter.Kind.TEXT),
            WorkbookWriter.Column("مدين", WorkbookWriter.Kind.MONEY),
            WorkbookWriter.Column("دائن", WorkbookWriter.Kind.MONEY)
        )
        val data = ArrayList<WorkbookWriter.Row>()
        for (index in 1..rows) {
            val day = (index % 28) + 1
            val date = "%02d/09/2026".format(day)
            val debit = if (index % 2 == 0) "%.2f".format(50.0 + index) else ""
            val credit = if (index % 2 == 0) "" else "%.2f".format(70.0 + index)
            data += WorkbookWriter.Row(listOf(date, "قيد $index", debit, credit))
        }
        return WorkbookWriter.write(
            listOf(WorkbookWriter.Sheet(name = "دفتر", columns = columns, rows = data))
        )
    }

    @Test
    fun `a spreadsheet statement is read as rows instead of refused`() {
        val outcome = ReconcileFiles.run(
            banks = listOf(ReconcileFiles.BankFile("كشف-البنك.xlsx", statementWorkbook(120), xlsx)),
            ledgerName = "دفتر-الأستاذ.xlsx",
            ledgerBytes = ledgerWorkbook(120),
            ledgerType = xlsx,
            windowDays = 3
        )

        assertFalse("a spreadsheet statement is not an error: ${outcome.text}", outcome.failed)
        assertFalse(
            "the old answer must be gone: ${outcome.text.take(200)}",
            outcome.text.contains("No transaction rows could be rebuilt")
        )
        // Every row of the statement has a posting in the ledger, so the matched count is the
        // statement's own count and nothing is left unmatched.
        assertTrue("the report counts the rows it read: ${outcome.text.take(300)}", outcome.text.contains("120"))
    }

    @Test
    fun `a row without a date is not invented as a transaction`() {
        val columns = listOf(
            WorkbookWriter.Column("التاريخ", WorkbookWriter.Kind.TEXT),
            WorkbookWriter.Column("البيان", WorkbookWriter.Kind.TEXT),
            WorkbookWriter.Column("مدين", WorkbookWriter.Kind.MONEY),
            WorkbookWriter.Column("دائن", WorkbookWriter.Kind.MONEY),
            WorkbookWriter.Column("الرصيد", WorkbookWriter.Kind.MONEY)
        )
        val bytes = WorkbookWriter.write(
            listOf(
                WorkbookWriter.Sheet(
                    name = "كشف",
                    columns = columns,
                    rows = listOf(
                        WorkbookWriter.Row(listOf("", "رصيد افتتاحي", "", "", "500.00")),
                        WorkbookWriter.Row(listOf("01/09/2026", "حركة", "100.00", "", "400.00")),
                        WorkbookWriter.Row(listOf("", "إجمالي", "100.00", "", "400.00"))
                    )
                )
            )
        )

        val table = SpreadsheetStatement.build(
            dev.musaed.app.data.extract.TextExtraction.extract(bytes, xlsx, "كشف.xlsx")
        )

        assertNotNull("the sheet reads as a statement", table)
        assertEquals("only the dated movement is a transaction", 1, table!!.rows.size)
        assertEquals("01/09/2026 was read day first", "2026-09-01", table.rows.single().date)
        assertEquals("the debit is money out", -100.0, table.rows.single().amount, 0.001)
        assertEquals("the opening balance is the start of the chain", 500.0, table.openingBalance!!, 0.001)
        assertEquals("and the chain closes", 0, table.chainBreaks)
    }

    @Test
    fun `a sheet with no header row is not half read`() {
        val columns = listOf(
            WorkbookWriter.Column("A", WorkbookWriter.Kind.TEXT),
            WorkbookWriter.Column("B", WorkbookWriter.Kind.TEXT)
        )
        val bytes = WorkbookWriter.write(
            listOf(
                WorkbookWriter.Sheet(
                    name = "ورقة",
                    columns = columns,
                    rows = listOf(
                        WorkbookWriter.Row(listOf("مرحبا", "بالعالم")),
                        WorkbookWriter.Row(listOf("سطر", "تاني"))
                    )
                )
            )
        )

        val table = SpreadsheetStatement.build(
            dev.musaed.app.data.extract.TextExtraction.extract(bytes, xlsx, "ورقة.xlsx")
        )

        assertNull("a sheet with no date and amount columns is not a statement", table)
    }

    @Test
    fun `the date forms a bank export writes are all read`() {
        assertEquals("2026-09-01", SpreadsheetStatement.parseDate("01/09/2026"))
        assertEquals("2026-09-01", SpreadsheetStatement.parseDate("1/9/2026"))
        assertEquals("2026-09-01", SpreadsheetStatement.parseDate("2026-09-01"))
        assertEquals("2026-09-01", SpreadsheetStatement.parseDate("01-09-2026"))
        // An Excel serial for 2026-09-01.
        assertEquals("2026-09-01", SpreadsheetStatement.parseDate("46266"))
        assertNull(SpreadsheetStatement.parseDate("رصيد افتتاحي"))
    }
}
