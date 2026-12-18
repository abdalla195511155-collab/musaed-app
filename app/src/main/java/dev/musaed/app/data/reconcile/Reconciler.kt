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
    val ledger: LedgerTable,
    /** Which side of this ledger carries money into the bank account, as the files showed. */
    val ledgerConvention: LedgerConvention = LedgerConvention.DEBITS_MONEY_IN,
    /** How the convention was decided, in words a person can check. */
    val conventionEvidence: String = ""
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

    /**
     * The statement's own accounting period: the earliest and latest date printed on it.
     *
     * This is the only thing that decides whether a posting belongs to the reconciliation. The
     * ±N-day window is a search window - it proposes a counterpart on the other file - and using
     * it for membership would pull August and October postings into September's totals, which is
     * the defect this whole change exists to remove: a one-month statement compared with a
     * nine-month ledger and the gap presented as the month's difference.
     */
    val periodFrom: String? get() = statement.periodFrom
    val periodTo: String? get() = statement.periodTo

    /** Whether a posting's own date falls inside the statement's accounting period. */
    fun inPeriod(date: String): Boolean {
        val from = periodFrom ?: return false
        val to = periodTo ?: return false
        if (date.length < 10) return false
        return date >= from && date <= to
    }

    /** The ledger postings that belong to the reconciliation: their own date inside the period. */
    val ledgerInPeriod: List<LedgerRow> get() = ledger.rows.filter { inPeriod(it.date) }

    /** The unmatched postings that belong to it, on the same rule. */
    val ledgerOnlyInPeriod: List<UnmatchedLedger> get() = ledgerOnly.filter { inPeriod(it.row.date) }

    /**
     * The postings the statement's period does not cover, counted by their own dates.
     *
     * This is the annual figure, and it is counted - every posting whose date falls outside the
     * period - never derived as "the whole file minus what matched", because a derived figure
     * cannot tell a posting outside the period from one that was dropped for having no date.
     */
    val ledgerOutsidePeriod: List<LedgerRow> get() = ledger.rows.filterNot { inPeriod(it.date) }
    val ledgerOnlyOutsidePeriod: List<UnmatchedLedger>
        get() = ledgerOnly.filterNot { inPeriod(it.row.date) }
    val ledgerOutsidePeriodDebit: Double
        get() = Money.round2(ledgerOutsidePeriod.sumOf { it.debit })
    val ledgerOutsidePeriodCredit: Double
        get() = Money.round2(ledgerOutsidePeriod.sumOf { it.credit })

    val ledgerInPeriodDebit: Double
        get() = Money.round2(ledgerInPeriod.sumOf { it.debit })
    val ledgerInPeriodCredit: Double
        get() = Money.round2(ledgerInPeriod.sumOf { it.credit })
    val ledgerOnlyInPeriodIn: Double
        get() = Money.round2(ledgerOnlyInPeriod.filter { it.row.signed > 0 }.sumOf { it.row.signed })
    val ledgerOnlyInPeriodOut: Double
        get() = Money.round2(ledgerOnlyInPeriod.filter { it.row.signed < 0 }.sumOf { -it.row.signed })
}

object Reconciler {

    /** Below this many candidates, a file pair cannot say which way it prints money. */
    private const val CONVENTION_EVIDENCE = 5

    /** How one-sided the candidates have to be before a convention is read from them. */
    private const val CONVENTION_MAJORITY = 0.8

    fun match(statement: StatementTable, ledger: LedgerTable, windowDays: Int): Reconciliation {
        val window = windowDays.coerceAtLeast(0)
        // Candidates are found on the size of the movement, not on its sign. The sign is where the
        // two files disagree: the same money is a credit on a statement and a debit in a ledger, so
        // bucketing by the signed number threw every real pair away before it was looked at.
        val ledgerByCents = ledger.rows.groupBy { Money.cents(Math.abs(it.signed)) }

        class Candidate(
            val gap: Int,
            val score: Double,
            val bank: StatementRow,
            val ledgerRow: LedgerRow,
            /** Whether the two files printed this money on the same side or on opposite sides. */
            val sameSide: Boolean
        )

        val candidates = ArrayList<Candidate>()
        for (row in statement.rows) {
            val bucket = ledgerByCents[Money.cents(Math.abs(row.amount))] ?: continue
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
                    ledgerRow = posting,
                    sameSide = (Money.cents(row.amount) > 0) == (Money.cents(posting.signed) > 0)
                )
            }
        }

        // Which way this ledger prints the money is a property of the file, so it is decided once,
        // over all the candidates, and only when there are enough of them to be evidence. Below
        // that the accounting default stands and the report says so - a single row cannot tell you
        // how a file is written, and letting it decide would make the rule depend on the data.
        val sameSide = candidates.count { it.sameSide }
        val crossSide = candidates.size - sameSide
        val convention: LedgerConvention
        val evidence: String
        if (candidates.size >= CONVENTION_EVIDENCE) {
            val crossShare = crossSide.toDouble() / candidates.size
            if (crossShare >= CONVENTION_MAJORITY) {
                convention = LedgerConvention.CREDITS_MONEY_IN
                evidence = "$crossSide of ${candidates.size} candidate pair(s) sit on opposite sides " +
                    "of the two files, so this ledger prints money in on its credit column"
            } else if (crossShare <= 1 - CONVENTION_MAJORITY) {
                convention = LedgerConvention.DEBITS_MONEY_IN
                evidence = "$sameSide of ${candidates.size} candidate pair(s) sit on the same side " +
                    "of the two files, so this ledger debits the account when money comes in"
            } else {
                convention = LedgerConvention.DEBITS_MONEY_IN
                evidence = "the candidate pairs split $sameSide same side and $crossSide opposite, " +
                    "which is not a clear convention: the accounting default is used and every " +
                    "unmatched row says why"
            }
        } else {
            convention = LedgerConvention.DEBITS_MONEY_IN
            evidence = "only ${candidates.size} candidate pair(s) were found, too few to say which " +
                "way this ledger prints money, so the accounting default is used"
        }
        val wanted = convention == LedgerConvention.CREDITS_MONEY_IN
        candidates.removeAll { it.sameSide == wanted }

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

        return Reconciliation(window, pairs, bankOnly, ledgerOnly, statement, ledger, convention, evidence)
    }

    private fun direction(signed: Double): String = if (signed > 0) "داخل" else "خارج"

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
                return "في الأستاذ ${Money.format(Math.abs(nearest.signed))} بتاريخ " +
                    "${Dates.printed(nearest.date)} لكن باتجاه ${direction(nearest.signed)}، وحركة " +
                    "الكشف ${direction(row.amount)}"
            }
            return "لا يوجد قيد في الأستاذ بمبلغ ${Money.format(row.amount)} في الفترة"
        }
        val inside = same.filter { (Dates.daysBetween(it.date, row.date) ?: Int.MAX_VALUE) <= window }
        if (inside.isNotEmpty()) {
            val free = inside.count { it.index !in usedLedger }
            return if (free == 0) {
                "${inside.size} قيد في الأستاذ بهذا المبلغ داخل ±$window يوم وكلها مطابقة " +
                    "لحركات أخرى في الكشف"
            } else {
                "${inside.size} قيد في الأستاذ بهذا المبلغ داخل ±$window يوم"
            }
        }
        val nearest = same.minByOrNull { Dates.daysBetween(it.date, row.date) ?: Int.MAX_VALUE }!!
        val gap = Dates.daysBetween(nearest.date, row.date) ?: 0
        return "أقرب قيد في الأستاذ بهذا المبلغ يبعد $gap يوم " +
            "(${Dates.printed(nearest.date)})، خارج نافذة ±$window يوم"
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
                return "في الكشف ${Money.format(Math.abs(nearest.amount))} بتاريخ " +
                    "${Dates.printed(nearest.date)} لكن باتجاه ${direction(nearest.amount)}، وهذا " +
                    "القيد ${direction(row.signed)}"
            }
            return "لا توجد حركة في الكشف بمبلغ ${Money.format(row.signed)} في الفترة"
        }
        val inside = same.filter { (Dates.daysBetween(it.date, row.date) ?: Int.MAX_VALUE) <= window }
        if (inside.isNotEmpty()) {
            val free = inside.count { it.index !in usedBank }
            return if (free == 0) {
                "${inside.size} حركة في الكشف بهذا المبلغ داخل ±$window يوم وكلها مطابقة " +
                    "لقيود أخرى في الأستاذ"
            } else {
                "${inside.size} حركة في الكشف بهذا المبلغ داخل ±$window يوم"
            }
        }
        val nearest = same.minByOrNull { Dates.daysBetween(it.date, row.date) ?: Int.MAX_VALUE }!!
        val gap = Dates.daysBetween(nearest.date, row.date) ?: 0
        return "أقرب حركة في الكشف بهذا المبلغ تبعد $gap يوم " +
            "(${Dates.printed(nearest.date)})، خارج نافذة ±$window يوم"
    }
}
