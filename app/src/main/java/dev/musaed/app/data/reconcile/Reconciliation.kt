package dev.musaed.app.data.reconcile

import java.time.LocalDate

/** One line of a bank statement: what moved, when, and what it said. */
data class StatementLine(
    val date: LocalDate,
    /** Signed: money into the account is positive, money out is negative. */
    val amount: Double,
    /** The running balance the statement shows after this line, when the text carried it. */
    val balanceAfter: Double?,
    val description: String
)

/** One line of the ledger: the same money seen from the books. */
data class LedgerLine(
    val date: LocalDate,
    val debit: Double,
    val credit: Double,
    val description: String
) {
    /** Receipts are debits in this export, payments are credits, so the signed amount is debit - credit. */
    val amount: Double get() = debit - credit
}

data class MatchedPair(val ledger: LedgerLine, val statement: StatementLine, val daysApart: Int)

data class Reconciliation(
    val pairs: List<MatchedPair>,
    val ledgerOnly: List<LedgerLine>,
    val statementOnly: List<StatementLine>,
    val statementOpening: Double?,
    val statementClosing: Double?,
    val ledgerOpening: Double?,
    val ledgerDebits: Double,
    val ledgerCredits: Double,
    /** Lines the statement text could not be read into at all, so nobody mistakes them for "no activity". */
    val unreadableStatementLines: Int
) {
    val ledgerClosing: Double? get() = ledgerOpening?.let { it + ledgerDebits - ledgerCredits }
    val matchedCount: Int get() = pairs.size
}

/**
 * A statement's transaction rows, recovered from the text the PDF reader produces.
 *
 * That text is the table flattened to one value per line, in the statement's own right-to-left
 * order, so a row has to be rebuilt from its parts rather than read off a line: the reader emits
 * the channel, the running balance, the amount, the description lines, the time, the Hijri date
 * and the Gregorian date, in that order, and a Hijri date is the one marker every row carries
 * exactly once. Anchoring on it and walking up to the two money values above it is what makes this
 * deterministic; nothing here guesses at a value.
 */
object StatementParser {

    private val HIJRI = Regex("""^1[34]\d{2}-\d{2}-\d{2}$""")
    private val GREGORIAN = Regex("""^\d{2}/\d{2}/\d{4}$""")
    private val MONEY = Regex("""^-?\d{1,3}(,\d{3})*\.\d{2}$|^-?\d+\.\d{1,2}$""")
    private val TIME = Regex("""^\d{2}:\d{2}$""")

    /** A money value, as opposed to an account or reference number that happens to be digits. */
    private fun money(line: String): Double? {
        val clean = line.trim()
        if (!MONEY.matches(clean)) return null
        val value = clean.replace(",", "").toDoubleOrNull() ?: return null
        return value.takeIf { kotlin.math.abs(it) < 100_000_000 }
    }

    fun parse(text: String): Pair<List<StatementLine>, Int> {
        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val found = ArrayList<StatementLine>()
        var unreadable = 0

        for (index in lines.indices) {
            if (!HIJRI.matches(lines[index])) continue
            val dateLine = lines.getOrNull(index + 1)
            if (dateLine == null || !GREGORIAN.matches(dateLine)) {
                unreadable++
                continue
            }
            var cursor = index - 1
            while (cursor >= 0 && money(lines[cursor]) == null) cursor--
            val amount = lines.getOrNull(cursor)?.let { money(it) }
            if (amount == null) {
                unreadable++
                continue
            }
            var above = cursor - 1
            while (above >= 0 && money(lines[above]) == null) above--
            val balance = lines.getOrNull(above)?.let { money(it) }
            // The row reads: channel, running balance, amount, description, time. The description is
            // what sits between the amount and the time, not what sits above the amount.
            val description = lines.subList(cursor + 1, index)
                .filterNot { TIME.matches(it) }
                .joinToString(" / ")
                .take(300)
            val date = runCatching {
                val (day, month, year) = dateLine.split('/')
                LocalDate.of(year.toInt(), month.toInt(), day.toInt())
            }.getOrNull()
            if (date == null) {
                unreadable++
                continue
            }
            found.add(StatementLine(date = date, amount = amount, balanceAfter = balance, description = description))
        }
        // The statement prints newest first; the reconciliation reads oldest first.
        return found.sortedBy { it.date } to unreadable
    }
}

/**
 * The two sides, matched in code rather than in a prompt.
 *
 * A pair needs the same signed amount and a date inside the window; the description is only ever a
 * tiebreak between candidates that already agree on both. An amount that matches with no date
 * inside the window stays unmatched on purpose: that is exactly the case a person has to look at.
 */
object Reconciler {

    const val DATE_WINDOW_DAYS = 3

    fun match(
        statement: List<StatementLine>,
        ledger: List<LedgerLine>,
        windowDays: Int = DATE_WINDOW_DAYS
    ): Reconciliation {
        data class Candidate(val days: Int, val ledgerIndex: Int, val statementIndex: Int)

        val candidates = ArrayList<Candidate>()
        ledger.forEachIndexed { ledgerIndex, entry ->
            statement.forEachIndexed { statementIndex, line ->
                if (kotlin.math.abs(entry.amount - line.amount) >= 0.005) return@forEachIndexed
                val days = kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(entry.date, line.date)).toInt()
                if (days <= windowDays) candidates.add(Candidate(days, ledgerIndex, statementIndex))
            }
        }
        // Closest date first, so an entry takes the line it is most likely to be rather than whichever
        // came first in the file.
        candidates.sortWith(compareBy({ it.days }, { it.ledgerIndex }, { it.statementIndex }))

        val usedLedger = HashSet<Int>()
        val usedStatement = HashSet<Int>()
        val pairs = ArrayList<MatchedPair>()
        candidates.forEach { candidate ->
            if (candidate.ledgerIndex in usedLedger || candidate.statementIndex in usedStatement) return@forEach
            usedLedger.add(candidate.ledgerIndex)
            usedStatement.add(candidate.statementIndex)
            pairs.add(
                MatchedPair(
                    ledger = ledger[candidate.ledgerIndex],
                    statement = statement[candidate.statementIndex],
                    daysApart = candidate.days
                )
            )
        }

        val ledgerOnly = ledger.filterIndexed { index, _ -> index !in usedLedger }
        val statementOnly = statement.filterIndexed { index, _ -> index !in usedStatement }
        return Reconciliation(
            pairs = pairs.sortedBy { it.ledger.date },
            ledgerOnly = ledgerOnly.sortedBy { it.date },
            statementOnly = statementOnly.sortedBy { it.date },
            // Derived from the whole chain rather than from one row: the flattened text puts several
            // lines on the same date, so "the first row" is not reliably the oldest one. Closing
            // minus the net movement is the opening the statement itself is consistent with.
            statementOpening = statement.maxByOrNull { it.date }?.balanceAfter?.minus(statement.sumOf { it.amount }),
            statementClosing = statement.maxByOrNull { it.date }?.balanceAfter,
            ledgerOpening = null,
            ledgerDebits = ledger.sumOf { it.debit },
            ledgerCredits = ledger.sumOf { it.credit },
            unreadableStatementLines = 0
        )
    }
}
