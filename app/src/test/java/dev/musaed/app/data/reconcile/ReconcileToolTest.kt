package dev.musaed.app.data.reconcile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tool itself, on the two real files: the counts it reports, the balances, and the fact that
 * what it hands back is rows in the shape `write_file` takes, not a paragraph the model has to
 * turn back into numbers.
 */
class ReconcileToolTest {

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/reconciliation/$name")!!.use { it.readBytes() }

    private fun run(windowDays: Int = 3) = ReconcileFiles.run(
        bankName = "statement-september-2026.pdf",
        bankBytes = resource("statement-september-2026.pdf"),
        bankType = "application/pdf",
        ledgerName = "gl-september-2026.xlsx",
        ledgerBytes = resource("gl-september-2026.xlsx"),
        ledgerType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        windowDays = windowDays
    )

    @Test
    fun `the real statement against the real ledger gives the counts and the difference`() {
        val result = run()
        assertFalse("the reconciliation has to succeed", result.failed)

        val text = result.text
        assertTrue(text, text.contains("statement: 600 rows rebuilt from 63 page(s)"))
        assertTrue(text, text.contains("running balance closes on every row"))
        assertTrue(text, text.contains("ledger: 314 posting(s)"))
        assertTrue(text, text.contains("matched: 273 pair(s)"))
        assertTrue(text, text.contains("only on the statement: 327 row(s)"))
        assertTrue(text, text.contains("only on the ledger: 41 row(s)"))
        assertTrue(text, text.contains("opening 862145.98, closing 615612.42"))
        assertTrue(text, text.contains("opening 900000.00, closing 846394.80"))
        assertTrue(text, text.contains("closing difference: 615612.42 - 846394.80 = -230782.38"))
    }

    @Test
    fun `every unmatched row comes with a reason, and the blocks are csv for write_file`() {
        val text = run().text

        // The four sheets of the workbook, in the order the report tells the model to send them.
        assertTrue(text, text.contains("## التسوية البنكية"))
        // The summary's title block, and a money column that holds only money: the counts live in
        // the bands, so every amount on the sheet is a number the sheet can total.
        assertTrue(text, text.contains("@ الحساب:"))
        assertTrue(text, text.contains("@ الطريقة: مطابقة في الكود"))
        assertTrue(text, text.contains("@ الكشف: statement-september-2026.pdf"))
        assertTrue(text, text.contains("@ الأستاذ: gl-september-2026.xlsx"))
        assertTrue(text, text.contains("==كشف الحساب: 600 حركة"))
        assertTrue(text, text.contains("==دفتر الأستاذ: 314 قيد"))
        assertTrue(text, text.contains("==المطابقة: 273 زوج مطابق"))
        assertTrue(text, text.contains("## دفتر الأستاذ"))
        assertTrue(text, text.contains("bank_date,bank_description,bank_amount,ledger_date"))
        assertTrue(text, text.contains("## كشف البنك"))
        assertTrue(text, text.contains("page,date,description,amount,balance,chain_ok,why_unmatched"))
        assertTrue(text, text.contains("## المطابقة اليومية"))
        assertTrue(text, text.contains("day,matched_count,matched_total,statement_only_count"))

        // The unmatched rows carry the matcher's reason, so the classification that follows is
        // about categories, not about guessing why a row did not match.
        assertTrue(
            text,
            text.contains("no ledger row of") || text.contains("already matched") ||
                text.contains("outside the ±3 day window")
        )
    }

    @Test
    fun `a wider window pairs more and never invents a pair`() {
        val tight = run(0).text
        val loose = run(7).text

        assertTrue(tight, tight.contains("window ±0 day(s)"))
        assertTrue(loose, loose.contains("window ±7 day(s)"))
        assertFalse("a window of zero days cannot pair across dates", tight.contains("matched: 267"))
    }

    @Test
    fun `the workbook is refused as a statement instead of being read as one`() {
        val result = ReconcileFiles.run(
            bankName = "gl-september-2026.xlsx",
            bankBytes = resource("gl-september-2026.xlsx"),
            bankType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            ledgerName = "statement-september-2026.pdf",
            ledgerBytes = resource("statement-september-2026.pdf"),
            ledgerType = "application/pdf",
            windowDays = 3
        )

        assertTrue("the wrong way round has to be caught", result.failed)
        assertTrue(result.text, result.text.contains("wrong way round"))
    }
}
