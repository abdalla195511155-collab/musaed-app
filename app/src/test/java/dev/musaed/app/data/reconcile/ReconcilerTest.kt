package dev.musaed.app.data.reconcile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The matching rules, on rows small enough to check by hand.
 *
 * The rule is narrow on purpose: same amount to the cent, same direction, inside the date window.
 * The description only breaks a tie between candidates that are already equal on both. Anything
 * else stays unmatched and says why, because a reconciliation that invents a pair is worse than
 * one that reports a gap.
 */
class ReconcilerTest {

    private fun statement(rows: List<StatementRow>): StatementTable = StatementTable(
        rows = rows,
        problems = emptyList(),
        pageCount = 1,
        headerLinesDropped = 0,
        account = null,
        periodFrom = rows.minOfOrNull { it.date },
        periodTo = rows.maxOfOrNull { it.date },
        chainBreaks = 0,
        openingBalance = rows.lastOrNull()?.let { it.balance - it.amount },
        closingBalance = rows.firstOrNull()?.balance
    )

    private fun ledger(rows: List<LedgerRow>, opening: Double? = null): LedgerTable = LedgerTable(
        rows = rows,
        layout = null,
        opening = opening,
        closing = opening?.let { start -> Money.round2(start + rows.sumOf { it.debit } - rows.sumOf { it.credit }) },
        problems = emptyList()
    )

    private fun bankRow(index: Int, date: String, description: String, amount: Double, balance: Double = 0.0) =
        StatementRow(index, 1, date, "10:00", "الفرع", description, "", amount, balance)

    private fun ledgerRow(index: Int, date: String, description: String, debit: Double = 0.0, credit: Double = 0.0) =
        LedgerRow(index, index + 1, date, description, debit, credit)

    @Test
    fun `the same amount on the same day is a pair`() {
        val result = Reconciler.match(
            statement(listOf(bankRow(1, "2026-09-02", "حوالة واردة", 4500.00))),
            ledger(listOf(ledgerRow(1, "2026-09-02", "حوالة واردة من مؤسسة", debit = 4500.00))),
            windowDays = 3
        )

        assertEquals(1, result.pairs.size)
        assertEquals(0, result.bankOnly.size)
        assertEquals(0, result.ledgerOnly.size)
        assertEquals(0, result.pairs[0].dayGap)
    }

    @Test
    fun `money out on the statement pairs with a credit on the ledger`() {
        val result = Reconciler.match(
            statement(listOf(bankRow(1, "2026-09-03", "حوالة فورية صادرة", -11040.00))),
            ledger(listOf(ledgerRow(1, "2026-09-03", "حوالة فورية", credit = 11040.00))),
            windowDays = 3
        )

        assertEquals(1, result.pairs.size)
        assertEquals(-11040.00, result.pairs[0].bank.amount, 0.005)
        assertEquals(11040.00, result.pairs[0].ledger.credit, 0.005)
    }

    @Test
    fun `a pair inside the window matches, and outside it does not and says how far away it was`() {
        val bank = statement(listOf(bankRow(1, "2026-09-10", "دفعة", -500.00)))
        val book = ledger(listOf(ledgerRow(1, "2026-09-13", "دفعة لمورد", credit = 500.00)))

        assertEquals(1, Reconciler.match(bank, book, windowDays = 3).pairs.size)

        val tight = Reconciler.match(bank, book, windowDays = 2)
        assertEquals(0, tight.pairs.size)
        assertEquals(1, tight.bankOnly.size)
        assertTrue(
            "the reason has to say the date was the problem, got: ${tight.bankOnly[0].reason}",
            tight.bankOnly[0].reason.contains("يبعد 3 يوم") &&
                tight.bankOnly[0].reason.contains("خارج نافذة ±2 يوم")
        )
    }

    @Test
    fun `the same amount in the wrong direction is not a pair, and the reason says so`() {
        val result = Reconciler.match(
            statement(listOf(bankRow(1, "2026-09-04", "دفعة", -4500.00))),
            ledger(listOf(ledgerRow(1, "2026-09-04", "تحصيل", debit = 4500.00))),
            windowDays = 3
        )

        assertEquals(0, result.pairs.size)
        assertEquals(1, result.bankOnly.size)
        assertTrue(
            "got: ${result.bankOnly[0].reason}",
            result.bankOnly[0].reason.contains("باتجاه داخل")
        )
        assertTrue(result.ledgerOnly[0].reason.contains("باتجاه خارج"))
    }

    @Test
    fun `two candidates equal on amount and date are settled by the description`() {
        val result = Reconciler.match(
            statement(listOf(bankRow(1, "2026-09-05", "حوالة واردة من شركة مسارات الصدارة", 1000.00))),
            ledger(
                listOf(
                    ledgerRow(1, "2026-09-05", "قسط سيارات ومعدات", debit = 1000.00),
                    ledgerRow(2, "2026-09-05", "حوالة واردة من شركة مسارات الصدارة", debit = 1000.00)
                )
            ),
            windowDays = 3
        )

        assertEquals(1, result.pairs.size)
        assertEquals(2, result.pairs[0].ledger.index)
        assertEquals(1, result.ledgerOnly.size)
        assertEquals(1, result.ledgerOnly[0].row.index)
    }

    @Test
    fun `one statement row takes one ledger row, never two`() {
        val result = Reconciler.match(
            statement(
                listOf(
                    bankRow(1, "2026-09-06", "رسوم", -0.58),
                    bankRow(2, "2026-09-06", "رسوم", -0.58)
                )
            ),
            ledger(listOf(ledgerRow(1, "2026-09-06", "عمولات بنكية", credit = 0.58))),
            windowDays = 3
        )

        assertEquals(1, result.pairs.size)
        assertEquals(1, result.bankOnly.size)
        assertTrue(
            "the second fee has to be told why it did not match, got: ${result.bankOnly[0].reason}",
            result.bankOnly[0].reason.contains("وكلها مطابقة لحركات أخرى في الكشف")
        )
    }

    @Test
    fun `the same two files always produce the same pairs in the same order`() {
        val bank = statement(
            (1..6).map { bankRow(it, "2026-09-0$it", "دفعة $it", -100.00 * it) }
        )
        val book = ledger(
            (1..6).map { ledgerRow(it, "2026-09-0$it", "دفعة $it", credit = 100.00 * it) }
        )

        val first = Reconciler.match(bank, book, windowDays = 3)
        val second = Reconciler.match(bank, book, windowDays = 3)

        assertEquals(6, first.pairs.size)
        assertEquals(
            first.pairs.map { it.bank.index to it.ledger.index },
            second.pairs.map { it.bank.index to it.ledger.index }
        )
    }

    @Test
    fun `the difference is the two closing balances, and the sides add up to it`() {
        val bank = statement(
            listOf(
                bankRow(1, "2026-09-30", "إيداع", 200.00, balance = 1200.00),
                bankRow(2, "2026-09-20", "دفعة", -100.00, balance = 1000.00)
            )
        )
        val book = ledger(
            listOf(ledgerRow(1, "2026-09-30", "إيداع", debit = 200.00)),
            opening = 950.00
        )

        val result = Reconciler.match(bank, book, windowDays = 3)

        assertEquals(1, result.pairs.size)
        assertEquals(1200.00, result.statement.closingBalance!!, 0.005)
        assertEquals(1150.00, result.ledger.closing!!, 0.005)
        assertEquals(50.00, result.closingDifference!!, 0.005)
        assertEquals(1, result.bankOnly.size)
        assertEquals(100.00, result.bankOnlyOut, 0.005)
        assertEquals(0.00, result.bankOnlyIn, 0.005)
    }
}
