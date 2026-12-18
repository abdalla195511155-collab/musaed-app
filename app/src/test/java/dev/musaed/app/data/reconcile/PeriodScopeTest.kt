package dev.musaed.app.data.reconcile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A posting belongs to the reconciliation because its own date is inside the statement's
 * accounting period - not because it fell inside the ±N-day window that proposes counterparts.
 *
 * The measured failure: the ledger file covers January to September and the statement covers
 * September, and the summary printed the ledger whole beside the statement - «قيود بلا حركة في
 * الكشف 1800» where September holds 150, and two "difference" rows that were the nine-month ledger
 * against a one-month statement. Widening membership by the search window would repeat the same
 * mistake in the other direction, letting August and October postings into September's totals.
 */
class PeriodScopeTest {

    private fun statement(vararg rows: Pair<String, Double>): StatementTable {
        val built = rows.mapIndexed { i, (date, amount) ->
            StatementRow(
                index = i + 1,
                page = 1,
                date = date,
                time = "",
                channel = "",
                description = "حركة $i",
                reference = "",
                amount = amount,
                balance = 0.0
            )
        }
        return StatementTable(
            rows = built,
            problems = emptyList(),
            pageCount = 1,
            headerLinesDropped = 0,
            account = null,
            periodFrom = built.minOf { it.date },
            periodTo = built.maxOf { it.date },
            chainBreaks = 0,
            openingBalance = null,
            closingBalance = null
        )
    }

    private fun ledger(vararg rows: Pair<String, Double>): LedgerTable {
        val built = rows.mapIndexed { i, (date, signed) ->
            LedgerRow(
                index = i + 1,
                sheetRow = i + 2,
                date = date,
                description = "قيد $i",
                debit = if (signed > 0) signed else 0.0,
                credit = if (signed < 0) -signed else 0.0
            )
        }
        return LedgerTable(rows = built, layout = null, opening = null, closing = null, problems = emptyList())
    }

    @Test
    fun `a posting outside the statement's period is not part of the reconciliation`() {
        val st = statement("2026-09-10" to 100.0, "2026-09-20" to -40.0)
        val lg = ledger(
            "2026-08-31" to 100.0,   // ten days before the period opens: outside it and outside the window
            "2026-09-10" to 100.0,
            "2026-09-20" to -40.0,
            "2026-10-02" to 999.0    // after the period closes
        )
        val result = Reconciler.match(st, lg, windowDays = 3)

        assertEquals("the pair is still found", 2, result.pairs.size)
        assertEquals("the ledger is whole", 4, result.ledger.rows.size)
        assertEquals("only September postings are in the period", 2, result.ledgerInPeriod.size)
        assertEquals(
            "the August and October postings are not September's unmatched items",
            0,
            result.ledgerOnlyInPeriod.size
        )
        assertEquals(
            "and the whole-file unmatched count still says what the file holds",
            2,
            result.ledgerOnly.size
        )
    }

    @Test
    fun `the period is the statement's own dates, not the window around them`() {
        // The statement covers the whole month; the ledger has a posting a day before it opens and
        // a day after it closes, both of which pair inside a three-day window. Neither is part of
        // the reconciliation: the window proposes a counterpart, it never decides membership.
        val st = statement("2026-09-01" to 100.0, "2026-09-30" to 100.0)
        val lg = ledger(
            "2026-08-31" to 100.0,   // one day before the period, pairs with the 09-01 row
            "2026-09-15" to 100.0,   // inside the period, and nothing on the statement for it
            "2026-10-01" to 100.0    // one day after the period, pairs with the 09-30 row
        )
        val result = Reconciler.match(st, lg, windowDays = 3)

        assertEquals("2026-09-01", result.periodFrom)
        assertEquals("2026-09-30", result.periodTo)
        assertTrue("the day before is outside the period", result.inPeriod("2026-08-31").not())
        assertTrue("the day after is outside the period", result.inPeriod("2026-10-01").not())
        assertTrue("a day inside is in", result.inPeriod("2026-09-15"))
        assertEquals("two pairs are found across the period's edges", 2, result.pairs.size)
        assertEquals("one posting is in the period", 1, result.ledgerInPeriod.size)
        assertEquals("and it is the only unmatched posting in it", 1, result.ledgerOnlyInPeriod.size)
        assertEquals("and the only unmatched posting in the whole file is that one", 1, result.ledgerOnly.size)
    }

    @Test
    fun `period totals are the period's postings, and they are what the summary prints`() {
        val st = statement("2026-09-10" to 100.0, "2026-09-30" to -60.0)
        val lg = ledger("2026-01-15" to 1_000.0, "2026-09-10" to 100.0, "2026-09-25" to -60.0)
        val result = Reconciler.match(st, lg, windowDays = 3)

        assertEquals("two of the three postings are in the period", 2, result.ledgerInPeriod.size)
        assertEquals(100.0, result.ledgerInPeriodDebit, 0.005)
        assertEquals(60.0, result.ledgerInPeriodCredit, 0.005)
        assertEquals("the January posting is outside the period", 1_000.0, lg.inTotal - 100.0, 0.005)

        val text = ReconcileReport.text(
            bankName = "statement.pdf",
            statement = st,
            ledgerName = "gl.xlsx",
            ledger = lg,
            result = result
        )
        val summary = text.substringAfter("## ملخص").substringBefore("\n## ")
        assertTrue("the summary names the period it is computed over: $summary",
            summary.contains("2026-09-10") && summary.contains("2026-09-30"))
        assertTrue("the ledger count is the period's: $summary",
            summary.contains("قيود الدفتر في الفترة,2"))
        assertTrue("the unmatched postings are the period's: $summary",
            summary.contains("قيود بلا حركة في الكشف (في الفترة),1"))
        assertTrue("the ledger debit total is the period's: $summary",
            summary.contains("إجمالي مدين الدفتر في الفترة,100.00"))
        assertTrue("and so is the credit total: $summary",
            summary.contains("إجمالي دائن الدفتر في الفترة,60.00"))
    }

    /**
     * Amendment 2 of the owner's review: the matching rule is proven, not asserted.
     *
     * A pair is the same amount to the cent, within the day window, and all the pairs in one
     * reconciliation agree on which side of the two files the money is printed - a statement
     * credit against a ledger debit, or the same side for both, never a mixture. And it is 1:1:
     * no statement row and no posting is used in more than one pair.
     */
    @Test
    fun `every pair agrees on amount, window and side, and nothing is used twice`() {
        val st = statement(
            "2026-09-10" to 100.0,
            "2026-09-10" to 100.0,
            "2026-09-12" to 77.0
        )
        val lg = ledger(
            "2026-09-10" to 100.0,
            "2026-09-11" to 100.0,
            "2026-09-12" to 77.0,
            "2026-09-12" to 77.0   // a duplicate posting: only one of them may pair
        )
        val result = Reconciler.match(st, lg, windowDays = 2)

        assertEquals("three pairs", 3, result.pairs.size)
        for (pair in result.pairs) {
            assertEquals(
                "a pair is the same amount to the cent: ${pair.bank.amount} vs ${pair.ledger.signed}",
                Money.cents(pair.bank.amount).toDouble(),
                Money.cents(pair.ledger.signed).toDouble(),
                0.0
            )
            assertTrue("a pair is inside the window: gap ${pair.dayGap}", pair.dayGap <= 2)
        }
        val sides = result.pairs.map {
            (Money.cents(it.bank.amount) > 0) == (Money.cents(it.ledger.signed) > 0)
        }
        assertTrue(
            "all pairs agree on which side the money is printed: $sides",
            sides.distinct().size == 1
        )
        assertEquals(
            "no statement row is used twice",
            result.pairs.size,
            result.pairs.map { it.bank.index }.toSet().size
        )
        assertEquals(
            "no posting is used twice",
            result.pairs.size,
            result.pairs.map { it.ledger.index }.toSet().size
        )
        assertEquals("the duplicate posting stays unmatched", 1, result.ledgerOnly.size)
        assertEquals("every statement row found a posting", 0, result.bankOnly.size)
    }

}
