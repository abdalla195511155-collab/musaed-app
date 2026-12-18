package dev.musaed.app.data.reconcile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The annual figures live in their own section of «ملخص», under a heading and a basis line, and the
 * 1,800 is counted rather than derived.
 *
 * The owner's rule: a September statement must not be compared with a January-September ledger and
 * the result presented as September's. The three counts are separate facts about three windows -
 * statement rows with no posting (inside the statement's period), postings with no statement row
 * inside the period, and postings with no statement row outside it - and none of them may be
 * inferred from the others.
 */
class AnnualSectionTest {

    private fun statement(vararg rows: Pair<String, Double>) = StatementTable(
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
        openingBalance = null,
        closingBalance = null
    )

    private fun ledger(vararg rows: Pair<String, Double>, undated: Int = 0) = LedgerTable(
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
        opening = null,
        closing = null,
        problems = emptyList(),
        undated = undated
    )

    @Test
    fun `the annual counts are their own section, and the 1800 is counted not derived`() {
        // Two postings outside September: one of them unmatched, one matched to nothing.
        val st = statement("2026-09-10" to 100.0, "2026-09-30" to -60.0)
        val lg = ledger(
            "2026-01-15" to 1_000.0,   // outside the period, unmatched
            "2026-02-20" to 250.0,     // outside the period, unmatched
            "2026-09-10" to 100.0,     // in the period, pairs
            "2026-09-25" to -60.0      // in the period, unmatched (five days from the closing row)
        )
        val result = Reconciler.match(st, lg, windowDays = 3)

        assertEquals("two postings outside the period", 2, result.ledgerOutsidePeriod.size)
        assertEquals("and both are unmatched", 2, result.ledgerOnlyOutsidePeriod.size)
        assertEquals("one unmatched posting inside the period", 1, result.ledgerOnlyInPeriod.size)

        val text = ReconcileReport.text("statement.pdf", st, "gl.xlsx", lg, result)
        val summary = text.substringAfter("## ملخص").substringBefore("\n## ")

        assertTrue("the annual section has its own heading: $summary",
            summary.contains("نطاق سنوي - خارج المطابقة"))
        assertTrue("and its own basis line",
            summary.contains("أساس الحساب"))
        assertTrue("the annual unmatched count is the count of outside postings",
            summary.contains("قيود بلا حركة في الكشف (خارج الفترة، يناير-سبتمبر),2"))
        assertTrue("the in-period unmatched count is its own number, not the annual one",
            summary.contains("قيود بلا حركة في الكشف (في الفترة),1"))
        assertTrue("the annual section comes after the September figures",
            summary.indexOf("نطاق سنوي") > summary.indexOf("قيود بلا حركة في الكشف (في الفترة)"))
        assertTrue("and it says it is not part of the month's result",
            summary.contains("لا تدخل في مطابقة الشهر"))
    }

    @Test
    fun `a posting with no readable date is printed and counted in neither figure`() {
        val st = statement("2026-09-10" to 100.0)
        val lg = ledger("2026-09-10" to 100.0, "2026-03-01" to 500.0, undated = 3)
        val result = Reconciler.match(st, lg, windowDays = 2)

        assertEquals("undated rows are not postings", 2, lg.rows.size)
        assertEquals("but the count survives to the report", 3, lg.undated)

        val text = ReconcileReport.text("statement.pdf", st, "gl.xlsx", lg, result)
        val summary = text.substringAfter("## ملخص").substringBefore("\n## ")
        assertTrue("the undated count is printed: $summary",
            summary.contains("قيود بلا تاريخ مقروء,3 (خارج كل من الفترتين)"))
        assertTrue("and it is not folded into the period count",
            summary.contains("قيود الدفتر في الفترة,1"))
        assertTrue("nor into the annual one",
            summary.contains("قيود الدفتر خارج الفترة (يناير-سبتمبر),1"))
    }
}
