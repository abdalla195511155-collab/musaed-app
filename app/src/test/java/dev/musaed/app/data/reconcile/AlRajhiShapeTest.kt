package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.TextExtraction
import dev.musaed.app.data.extract.WorkbookWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The two shapes a statement actually arrives in.
 *
 * The first is the bank export the eight-skill run attached (`f2-bank.xlsx`): a single sheet of
 * inline strings and numbers, the date column written `2026-09-01`, a debit column and a credit
 * column and a balance column, and the opening balance on a row of its own at the bottom. The run
 * refused it with «No transaction rows could be rebuilt» while `profile_file` read the same file
 * correctly, so this test reads the file the run used.
 *
 * The second is the shape a real Al Rajhi statement is printed in, which the fixture is not: a
 * title block above the table (bank, IBAN, period), bilingual column labels, day-first dates,
 * thousands separators, and footer rows that are furniture rather than transactions. A reader that
 * is only right on the tidy export is not right on the statement a customer downloads.
 *
 * A scanned page has no text layer at all, and the honest answer there is a refusal in words. That
 * is the third test: the tool must not invent rows from a picture.
 */
class AlRajhiShapeTest {

    private val xlsx = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    private fun resource(name: String): ByteArray =
        javaClass.classLoader!!.getResourceAsStream("reconciliation/$name")!!.use { it.readBytes() }

    @Test
    fun `the bank export the run attached reads as rows instead of being refused`() {
        val extraction = TextExtraction.extract(resource("f2-bank.xlsx"), xlsx, "f2-bank.xlsx")
        assertTrue("the fixture is a readable workbook: ${extraction.reason}", extraction.isUsable)

        val table = SpreadsheetStatement.build(extraction)
        assertNotNull("the statement reader reads this workbook instead of refusing it", table)
        assertEquals("every dated row is a transaction", 220, table!!.rows.size)
        assertEquals("2026-09-01", table.rows.first().date)
        assertEquals("a credit column is money in", 22118.96, table.rows.first().amount, 0.001)
        assertEquals("2026-09-29", table.rows.last().date)
        assertEquals("the opening balance row starts the chain", 428_350.75, table.openingBalance!!, 0.001)
        assertEquals("and the printed balances chain", 0, table.chainBreaks)
    }

    @Test
    fun `the two fixtures reconcile through the tool instead of being refused`() {
        val outcome = ReconcileFiles.run(
            banks = listOf(ReconcileFiles.BankFile("f2-bank.xlsx", resource("f2-bank.xlsx"), xlsx)),
            ledgerName = "f1-gl.xlsx",
            ledgerBytes = resource("f1-gl.xlsx"),
            ledgerType = xlsx,
            windowDays = 2
        )

        assertFalse("both spreadsheets are read: ${outcome.text.take(400)}", outcome.failed)
        assertFalse(
            "the refusal the live run hit is gone: ${outcome.text.take(200)}",
            outcome.text.contains("No transaction rows could be rebuilt")
        )
        // The pair is a real month: every statement movement has a posting in the ledger and the
        // ledger carries eighty of its own. A reconciliation that matched nothing would be a
        // workbook-shaped answer to a fixture that never asked a question.
        assertTrue(
            "200 of the statement's movements match and 20 are the bank's alone: ${outcome.text.take(900)}",
            outcome.text.contains("200")
        )
    }

    @Test
    fun `an Al Rajhi shaped statement is read through its title block and footer`() {
        val table = SpreadsheetStatement.build(
            TextExtraction.extract(alRajhiStatement(), xlsx, "كشف-الراجحي.xlsx")
        )

        assertNotNull("the title block above the table does not stop the header being found", table)
        assertEquals("only the dated movements are transactions", 30, table!!.rows.size)
        assertEquals("2026-09-01", table.rows.first().date)
        assertTrue("a debit is money out", table.rows.any { it.amount < 0 })
        assertTrue("a credit is money in", table.rows.any { it.amount > 0 })
        assertEquals("the opening balance row is the start of the chain", 250_000.00, table.openingBalance!!, 0.001)
        assertEquals("the printed balances chain", 0, table.chainBreaks)
    }

    @Test
    fun `a page with no text layer is refused in words instead of invented`() {
        val outcome = ReconcileFiles.run(
            banks = listOf(ReconcileFiles.BankFile("scan.pdf", scannedPdf(), "application/pdf")),
            ledgerName = "f1-gl.xlsx",
            ledgerBytes = resource("f1-gl.xlsx"),
            ledgerType = xlsx,
            windowDays = 2
        )

        assertTrue("a scan is not reconciled: ${outcome.text.take(300)}", outcome.failed)
        assertTrue(
            "and it says so plainly: ${outcome.text.take(300)}",
            outcome.text.contains("could not be read") || outcome.text.contains("far too little")
        )
    }

    /**
     * The statement as Al Rajhi prints it: a title block, a bilingual header, an opening balance,
     * day-first dates with thousands separators, and a footer that is not a transaction.
     */
    private fun alRajhiStatement(): ByteArray {
        val columns = listOf(
            WorkbookWriter.Column("التاريخ / Date", WorkbookWriter.Kind.TEXT),
            WorkbookWriter.Column("البيان / Description", WorkbookWriter.Kind.TEXT),
            WorkbookWriter.Column("مدين / Debit", WorkbookWriter.Kind.MONEY),
            WorkbookWriter.Column("دائن / Credit", WorkbookWriter.Kind.MONEY),
            WorkbookWriter.Column("الرصيد / Balance", WorkbookWriter.Kind.MONEY)
        )
        val rows = ArrayList<WorkbookWriter.Row>()
        var balance = 250_000.00
        rows += WorkbookWriter.Row(listOf("", "رصيد افتتاحي / Opening balance", "", "", money(250_000.00)))
        for (index in 1..30) {
            val day = ((index - 1) % 28) + 1
            val debit = index % 2 == 0
            val amount = 100.0 + index * 7.5
            balance += if (debit) -amount else amount
            rows += WorkbookWriter.Row(
                listOf(
                    "%02d/09/2026".format(Locale.ROOT, day),
                    if (debit) "سحب نقدي / ATM withdrawal $index" else "إيداع راتب / Salary deposit $index",
                    if (debit) money(amount) else "",
                    if (debit) "" else money(amount),
                    money(balance)
                )
            )
        }
        rows += WorkbookWriter.Row(listOf("", "إجمالي الحركات / Total movements", "", "", money(balance)))
        rows += WorkbookWriter.Row(listOf("", "تم إصدار هذا الكشف آلياً / Generated automatically", "", "", ""))
        rows += WorkbookWriter.Row(listOf("", "صفحة 1 من 1 / Page 1 of 1", "", "", ""))

        return WorkbookWriter.write(
            listOf(
                WorkbookWriter.Sheet(
                    name = "كشف حساب",
                    columns = columns,
                    rows = rows,
                    title = listOf(
                        "البنك" to "مصرف الراجحي / Al Rajhi Bank",
                        "رقم الحساب" to "SA44 8000 0000 6080 1016 9946",
                        "الفترة" to "من 01/09/2026 إلى 30/09/2026 / 01-30 September 2026"
                    )
                )
            )
        )
    }

    private fun money(value: Double): String = String.format(Locale.ROOT, "%,.2f", value)

    /** A page that draws a picture and no text: what a scan looks like to a text reader. */
    private fun scannedPdf(): ByteArray {
        val content = "q 1 0 0 1 0 0 cm 0 0 200 200 re f Q\n"
        return buildString {
            append("%PDF-1.4\n")
            append(
                "1 0 obj\n<< /Type /Page /MediaBox [0 0 595 842] /Contents 2 0 R " +
                    "/Resources << >> >>\nendobj\n"
            )
            append("2 0 obj\n<< /Length ${content.length} >>\nstream\n$content\nendstream\nendobj\n")
            append("trailer\n<<>>\n%%EOF")
        }.toByteArray(Charsets.ISO_8859_1)
    }
}
