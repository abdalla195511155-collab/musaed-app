package dev.musaed.app.data.reconcile

/** One statement row and one ledger row that carry the same amount in the same few days. */
data class MatchedPair(
    val bank: StatementRow,
    val ledger: LedgerRow,
    /** How many days apart the two dates are. */
    val dayGap: Int,
    /** Word overlap of the two descriptions, used only to choose between equal candidates. */
    val descriptionScore: Double
)

/** A statement row nothing on the ledger accounts for, with the reason the matcher gives. */
data class UnmatchedBank(val row: StatementRow, val reason: String)

/** A ledger posting nothing on the statement accounts for, with the reason the matcher gives. */
data class UnmatchedLedger(val row: LedgerRow, val reason: String)

/**
 * The whole reconciliation: what matched, what did not, and the balances on each side.
 *
 * The matcher is deliberately narrow. A pair is only a pair when the two rows carry the same
 * amount (to the cent), in the same direction, inside the date window. The description never
 * creates a match; it only decides between candidates that are already equal on amount and date.
 * Anything else stays unmatched and says why, because a reconciliation that invents a match is
 * worse than one that reports a gap.
 */
data class Reconciliation(
    val windowDays: Int,
    val pairs: List<MatchedPair>,
    val bankOnly: List<UnmatchedBank>,
    val ledgerOnly: List<UnmatchedLedger>,
    val statement: StatementTable,
    val ledger: LedgerTable
) {
    val bankOnlyIn: Double get() = Money.round2(bankOnly.filter { it.row.amount > 0 }.sumOf { it.row.amount })
    val bankOnlyOut: Double get() = Money.round2(bankOnly.filter { it.row.amount < 0 }.sumOf { -it.row.amount })
    val ledgerOnlyIn: Double get() = Money.round2(ledgerOnly.filter { it.row.signed > 0 }.sumOf { it.row.signed })
    val ledgerOnlyOut: Double get() = Money.round2(ledgerOnly.filter { it.row.signed < 0 }.sumOf { -it.row.signed })

    /** Statement closing minus ledger closing: the number the whole exercise is about. */
    val closingDifference: Double?
        get() = if (statement.closingBalance != null && ledger.closing != null) {
            Money.round2(statement.closingBalance - ledger.closing)
        } else {
            null
        }

    val openingDifference: Double?
        get() = if (statement.openingBalance != null && ledger.opening != null) {
            Money.round2(statement.openingBalance - ledger.opening)
        } else {
            null
        }

    val matchedBankTotal: Double get() = Money.round2(pairs.sumOf { it.bank.amount })
    val matchedLedgerTotal: Double get() = Money.round2(pairs.sumOf { it.ledger.signed })
}

object Reconciler {

    fun match(statement: StatementTable, ledger: LedgerTable, windowDays: Int): Reconciliation {
        val window = windowDays.coerceAtLeast(0)
        val ledgerByCents = ledger.rows.groupBy { Money.cents(it.signed) }

        class Candidate(
            val gap: Int,
            val score: Double,
            val bank: StatementRow,
            val ledgerRow: LedgerRow
        )

        val candidates = ArrayList<Candidate>()
        for (row in statement.rows) {
            val bucket = ledgerByCents[Money.cents(row.amount)] ?: continue
            for (posting in bucket) {
                val gap = Dates.daysBetween(row.date, posting.date) ?: continue
                if (gap > window) continue
                candidates += Candidate(
                    gap = gap,
                    score = Descriptions.similarity(
                        row.description + " " + row.reference,
                        posting.description
                    ),
                    bank = row,
                    ledgerRow = posting
                )
            }
        }

        // Closest date first, then the description, then document order: the same two files always
        // produce the same pairs, in the same order, on every device.
        candidates.sortWith(
            compareBy<Candidate> { it.gap }
                .thenByDescending { it.score }
                .thenBy { it.bank.index }
                .thenBy { it.ledgerRow.index }
        )

        val usedBank = HashSet<Int>()
        val usedLedger = HashSet<Int>()
        val pairs = ArrayList<MatchedPair>()
        for (candidate in candidates) {
            if (candidate.bank.index in usedBank) continue
            if (candidate.ledgerRow.index in usedLedger) continue
            usedBank += candidate.bank.index
            usedLedger += candidate.ledgerRow.index
            pairs += MatchedPair(candidate.bank, candidate.ledgerRow, candidate.gap, candidate.score)
        }
        pairs.sortBy { it.bank.index }

        val bankOnly = statement.rows.filterNot { it.index in usedBank }.map {
            UnmatchedBank(it, bankReason(it, ledger, usedLedger, window))
        }
        val ledgerOnly = ledger.rows.filterNot { it.index in usedLedger }.map {
            UnmatchedLedger(it, ledgerReason(it, statement, usedBank, window))
        }

        return Reconciliation(window, pairs, bankOnly, ledgerOnly, statement, ledger)
    }

    private fun direction(signed: Double): String = if (signed > 0) "money in" else "money out"

    private fun bankReason(
        row: StatementRow,
        ledger: LedgerTable,
        usedLedger: Set<Int>,
        window: Int
    ): String {
        val cents = Money.cents(row.amount)
        val same = ledger.rows.filter { Money.cents(it.signed) == cents }
        if (same.isEmpty()) {
            val opposite = ledger.rows.filter { Money.cents(it.signed) == -cents }
            if (opposite.isNotEmpty()) {
                val nearest = opposite.minByOrNull {
                    Dates.daysBetween(it.date, row.date) ?: Int.MAX_VALUE
                }!!
                return "the ledger has ${Money.format(Math.abs(nearest.signed))} on " +
                    "${Dates.printed(nearest.date)} but as ${direction(nearest.signed)}, and this " +
                    "statement row is ${direction(row.amount)}"
            }
            return "no ledger row of ${Money.format(row.amount)} anywhere in the period"
        }
        val inside = same.filter { (Dates.daysBetween(it.date, row.date) ?: Int.MAX_VALUE) <= window }
        if (inside.isNotEmpty()) {
            val free = inside.count { it.index !in usedLedger }
            return if (free == 0) {
                "${inside.size} ledger row(s) with this amount fall inside ±$window day(s) and every " +
                    "one of them is already matched to another statement row"
            } else {
                "${inside.size} ledger row(s) with this amount fall inside ±$window day(s)"
            }
        }
        val nearest = same.minByOrNull { Dates.daysBetween(it.date, row.date) ?: Int.MAX_VALUE }!!
        val gap = Dates.daysBetween(nearest.date, row.date) ?: 0
        return "the nearest ledger row with this amount is $gap day(s) away " +
            "(${Dates.printed(nearest.date)}), outside the ±$window day window"
    }

    private fun ledgerReason(
        row: LedgerRow,
        statement: StatementTable,
        usedBank: Set<Int>,
        window: Int
    ): String {
        val cents = Money.cents(row.signed)
        val same = statement.rows.filter { Money.cents(it.amount) == cents }
        if (same.isEmpty()) {
            val opposite = statement.rows.filter { Money.cents(it.amount) == -cents }
            if (opposite.isNotEmpty()) {
                val nearest = opposite.minByOrNull {
                    Dates.daysBetween(it.date, row.date) ?: Int.MAX_VALUE
                }!!
                return "the statement has ${Money.format(Math.abs(nearest.amount))} on " +
                    "${Dates.printed(nearest.date)} but as ${direction(nearest.amount)}, and this " +
                    "ledger row is ${direction(row.signed)}"
            }
            return "no statement row of ${Money.format(row.signed)} anywhere in the period"
        }
        val inside = same.filter { (Dates.daysBetween(it.date, row.date) ?: Int.MAX_VALUE) <= window }
        if (inside.isNotEmpty()) {
            val free = inside.count { it.index !in usedBank }
            return if (free == 0) {
                "${inside.size} statement row(s) with this amount fall inside ±$window day(s) and " +
                    "every one of them is already matched to another ledger row"
            } else {
                "${inside.size} statement row(s) with this amount fall inside ±$window day(s)"
            }
        }
        val nearest = same.minByOrNull { Dates.daysBetween(it.date, row.date) ?: Int.MAX_VALUE }!!
        val gap = Dates.daysBetween(nearest.date, row.date) ?: 0
        return "the nearest statement row with this amount is $gap day(s) away " +
            "(${Dates.printed(nearest.date)}), outside the ±$window day window"
    }
}
