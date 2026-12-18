package dev.musaed.app.data.reconcile

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The closing difference is a result, never a number arranged to appear.
 *
 * The measured defect: «فرق الرصيد الافتتاحي» read 428,350.75 on a file whose ledger states no
 * opening balance, because the cell it subtracts from holds the word «غير مذكور» and the polish
 * pass read that word as zero. With that figure in place «الرصيد الدفتري المعدّل» was defined as
 * B19+B22+B23, which lands exactly on the bank side, so «الفرق النهائي» printed 0 and the sheet
 * told the reader it must be zero. The zero was manufactured by the definition, and it taught the
 * reader to distrust any difference that is not zero - the opposite of what a reconciliation is
 * for.
 *
 * So: a missing opening balance makes the opening difference «غير متاح» with the input named, the
 * net unmatched movements become a number computed from the daily rows rather than a cross-sheet
 * formula, and the closing difference says it cannot be computed instead of closing on a zero.
 */
class ReconciliationBridgeTest {

    private fun statement(opening: Double?, vararg rows: Pair<String, Double>) = StatementTable(
        rows = rows.mapIndexed { i, (date, amount) ->
            StatementRow(i + 1, 1, date, "", "", "حركة $i", "", amount, 0.0)
        },
        problems = emptyList(),
        pageCount = 1,
        headerLinesDropped = 0,
        account = null,
        periodFrom = rows.minOf { it.first },
        periodTo = rows.maxOf { it.first },
        chainBreaks = 0,
        openingBalance = opening,
        closingBalance = null
    )

    private fun ledger(opening: Double?, vararg rows: Pair<String, Double>) = LedgerTable(
        rows = rows.mapIndexed { i, (date, signed) ->
            LedgerRow(
                index = i + 1,
                sheetRow = i + 2,
                date = date,
                description = "قيد $i",
                debit = if (signed > 0) signed else 0.0,
                credit = if (signed < 0) -signed else 0.0
            )
        },
        layout = null,
        opening = opening,
        closing = null,
        problems = emptyList()
    )

    private fun sheet(st: StatementTable, lg: LedgerTable): String {
        val result = Reconciler.match(st, lg, windowDays = 2)
        return ReconcileReport.text("statement.pdf", st, "gl.xlsx", lg, result)
            .substringAfter("## التسوية البنكية")
            .substringBefore("\n## ")
    }

    @Test
    fun `a missing ledger opening balance leaves the difference unavailable, not zero`() {
        val st = statement(428_350.75, "2026-09-10" to 100.0, "2026-09-20" to -40.0)
        val lg = ledger(null, "2026-09-10" to 100.0, "2026-09-20" to -40.0)
        val text = sheet(st, lg)

        assertTrue("the opening difference is unavailable: $text",
            text.contains("(+) فرق الرصيد الافتتاحي (الكشف - الدفتر),غير متاح"))
        assertTrue("and the cell says which input is missing",
            text.contains("B16") && text.contains("غير مذكور"))
        assertTrue("the closing difference says it cannot be computed",
            text.contains("لا يمكن حسابه"))
        assertTrue("and the sheet no longer tells the reader it must be zero",
            !text.contains("يجب أن يكون صفراً"))
    }

    @Test
    fun `the net unmatched movements are a number, not a cross-sheet formula`() {
        val st = statement(1_000.0, "2026-09-10" to 100.0, "2026-09-20" to -40.0)
        val lg = ledger(1_000.0, "2026-09-10" to 100.0, "2026-09-20" to -40.0, "2026-09-25" to -7.0)
        val text = sheet(st, lg)

        val line = text.lines().first { it.startsWith("(-) صافي الحركات بلا مقابل") }
        assertTrue("the figure is a number the sheet carries: $line",
            Regex("""\(\-\) صافي الحركات بلا مقابل,\(?-?[\d,]+\.\d\d""").containsMatchIn(line))
        assertTrue("and it says where it came from: $line",
            line.contains("المطابقة اليومية"))
        assertTrue("no cross-sheet formula is left for a reader to follow: $line",
            !line.contains("!"))
    }

    @Test
    fun `with both opening balances stated the bridge is computed as before`() {
        val st = statement(1_000.0, "2026-09-10" to 100.0)
        val lg = ledger(1_000.0, "2026-09-10" to 100.0)
        val text = sheet(st, lg)

        assertTrue("the opening difference is a formula again: $text",
            text.contains("(+) فرق الرصيد الافتتاحي (الكشف - الدفتر),=ROUND(B5-B16,2)"))
        assertTrue("and the closing difference carries its meaning rather than a demand",
            text.contains("صفر يعني أنهما اتفقا"))
    }
}
