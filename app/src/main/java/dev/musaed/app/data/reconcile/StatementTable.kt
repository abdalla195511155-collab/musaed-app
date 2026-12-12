package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.Block
import dev.musaed.app.data.extract.ExtractionResult

/** One transaction row rebuilt from a statement page, with the numbers exactly as printed. */
data class StatementRow(
    /** Position in the rebuilt table, 1 for the first row the reader meets (usually the latest). */
    val index: Int,
    val page: Int,
    /** `yyyy-MM-dd`. */
    val date: String,
    val time: String,
    val channel: String,
    val description: String,
    /** The reference, notes and beneficiary lines that sat between the amounts and the description. */
    val reference: String,
    /** Signed as the statement prints it: positive is money in, negative is money out. */
    val amount: Double,
    /** The running balance printed on this row. */
    val balance: Double
)

/** A block of a page that looked like a transaction row and could not be rebuilt. */
data class StatementProblem(val page: Int, val reason: String, val lines: List<String>)

/**
 * A statement's transactions, rebuilt from the extractor's page text.
 *
 * Why this exists: the PDF reader returns the table flattened, one cell per line, in reading
 * order. That is enough to rebuild rows, because a row's cells stay together: the channel, the
 * running balance, the amount, the reference and notes, the description, the time, the Hijri date
 * and finally the Gregorian date that closes the row. So the reader splits each page at its date
 * lines, finds where a row's amounts begin, and keeps what sits between as that row's own fields.
 *
 * Two things make it trustworthy rather than hopeful:
 *  - every rebuilt row is checked against the running balance, so a row read wrong (or a row
 *    glued to its neighbour) shows up as a break in the chain instead of a silent wrong number;
 *  - anything that cannot be rebuilt is kept as a [StatementProblem] with the lines it came from,
 *    so the answer says "I could not read this" instead of quietly dropping a transaction.
 */
data class StatementTable(
    val rows: List<StatementRow>,
    val problems: List<StatementProblem>,
    val pageCount: Int,
    /** Lines dropped as repeated column labels, counted so the report can show the reader ran. */
    val headerLinesDropped: Int,
    val account: String?,
    val periodFrom: String?,
    val periodTo: String?,
    /** Rows whose balance does not follow from the row above: a sign the row was read wrong. */
    val chainBreaks: Int,
    val openingBalance: Double?,
    val closingBalance: Double?
) {
    val inTotal: Double get() = Money.round2(rows.filter { it.amount > 0 }.sumOf { it.amount })
    val outTotal: Double get() = Money.round2(rows.filter { it.amount < 0 }.sumOf { -it.amount })
    val net: Double get() = Money.round2(rows.sumOf { it.amount })
}

object StatementTableBuilder {

    private val dateLine = Regex("""^\d{1,2}/\d{1,2}/\d{4}$""")
    private val hijriLine = Regex("""^\d{4}-\d{2}-\d{2}$""")
    private val timeLine = Regex("""^\d{1,2}:\d{2}(:\d{2})?$""")
    // The bank prints the account on a line of its own, bare on one statement and after the word
    // "Account" on another. Either way it is the account, and neither should come back as nothing.
    private val accountLine = Regex("""^(?:Account\s+)?(\d{10,})$""", RegexOption.IGNORE_CASE)

    /** A row's own fields, before the running balance has had its say. */
    private class Candidate(
        val page: Int,
        val lines: List<String>,
        val channel: String,
        val balance: Double,
        val movements: List<Double>,
        val reference: String,
        val description: String,
        val time: String,
        val date: String
    )

    fun build(result: ExtractionResult): StatementTable {
        val pages = pagesOf(result)
        val candidates = ArrayList<Candidate>()
        val problems = ArrayList<StatementProblem>()
        var headerLinesDropped = 0
        val preamble = ArrayList<String>()

        for ((number, text) in pages) {
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            // Each page ends with a printed date, so a date line closes a row.
            var start = 0
            for (index in lines.indices) {
                if (!dateLine.matches(lines[index])) continue
                val block = lines.subList(start, index + 1)
                val firstAmount = block.indexOfFirst { Money.parseCell(it) != null }
                when {
                    firstAmount < 0 -> preamble += block
                    firstAmount == 0 -> problems += StatementProblem(
                        number,
                        "the row has amounts but no channel cell before them, so it was not rebuilt",
                        block
                    )
                    else -> {
                        headerLinesDropped += firstAmount - 1
                        val row = block.subList(firstAmount - 1, block.size)
                        val candidate = candidateOf(number, row)
                        if (candidate == null) {
                            problems += StatementProblem(number, shapeProblem(row), row)
                        } else {
                            candidates += candidate
                        }
                    }
                }
                start = index + 1
            }
            // What is left after the last date is either the page's own furniture (the footer,
            // the page number) or a row whose closing date fell off the page. Only the second
            // kind is a row that went missing, and the time and Hijri date are what tell them
            // apart: a fragment of a transaction carries both.
            val tail = lines.subList(start, lines.size)
            if (tail.isNotEmpty()) {
                val looksLikeRow = tail.any { timeLine.matches(it) } && tail.any { hijriLine.matches(it) }
                if (looksLikeRow) {
                    problems += StatementProblem(
                        number,
                        "the page ends with a row's cells but no closing date, so the row could not " +
                            "be closed",
                        tail
                    )
                } else {
                    preamble += tail
                }
            }
        }

        val resolved = resolveMovements(candidates, problems)
        val rows = ArrayList<StatementRow>(resolved.size)
        resolved.forEachIndexed { index, candidate ->
            rows += StatementRow(
                index = index + 1,
                page = candidate.page,
                date = candidate.date,
                time = candidate.time,
                channel = candidate.channel,
                description = candidate.description,
                reference = candidate.reference,
                amount = candidate.movement,
                balance = candidate.balance
            )
        }

        var chainBreaks = 0
        for (position in 0 until rows.size - 1) {
            val expected = Money.round2(rows[position].balance - rows[position].amount)
            if (Money.cents(expected) != Money.cents(rows[position + 1].balance)) chainBreaks++
        }

        val periodDates = preamble.mapNotNull { Dates.iso(it) } + rows.map { it.date }
        return StatementTable(
            rows = rows,
            problems = problems,
            pageCount = pages.size,
            headerLinesDropped = headerLinesDropped,
            account = preamble.firstNotNullOfOrNull { line ->
                accountLine.find(line.trim())?.groupValues?.get(1)
            },
            periodFrom = periodDates.minOrNull(),
            periodTo = periodDates.maxOrNull(),
            chainBreaks = chainBreaks,
            openingBalance = if (rows.isEmpty()) null
            else Money.round2(rows.last().balance - rows.last().amount),
            closingBalance = if (rows.isEmpty()) null else rows.first().balance
        )
    }

    /** The document's pages, or the whole text as one page when the reader kept no page blocks. */
    private fun pagesOf(result: ExtractionResult): List<Pair<Int, String>> {
        val blocks = result.blocks.filterIsInstance<Block.Page>()
        if (blocks.isNotEmpty()) return blocks.map { it.number to it.text }
        return listOf(1 to result.text)
    }

    /**
     * A row's fields, read from the shape the reader produces: channel, balance, movement, the
     * reference and notes, the description, the time, the Hijri date, the Gregorian date.
     */
    private fun candidateOf(page: Int, row: List<String>): Candidate? {
        if (row.size < 6) return null
        if (Money.parseCell(row[0]) != null) return null
        val balance = Money.parseCell(row[1]) ?: return null
        val movements = ArrayList<Double>()
        var cursor = 2
        while (cursor < row.size) {
            val value = Money.parseCell(row[cursor]) ?: break
            movements += value
            cursor++
        }
        if (movements.isEmpty()) return null
        // The last three cells are the time, the Hijri date and the Gregorian date.
        if (cursor > row.size - 3) return null
        val time = row[row.size - 3]
        if (!timeLine.matches(time)) return null
        if (!hijriLine.matches(row[row.size - 2])) return null
        val date = Dates.iso(row.last()) ?: return null
        val middle = row.subList(cursor, row.size - 3)
        if (middle.isEmpty()) return null
        val description = middle.last()
        val reference = middle.dropLast(1).joinToString(" ").trim()
        return Candidate(
            page = page,
            lines = row,
            channel = row[0],
            balance = balance,
            movements = movements,
            reference = reference,
            description = description,
            time = time,
            date = date
        )
    }

    private fun shapeProblem(row: List<String>): String = when {
        row.size < 6 -> "only ${row.size} cells, fewer than a row needs"
        Money.parseCell(row[0]) != null -> "the first cell is a number, so the row has no channel"
        Money.parseCell(row[1]) == null -> "the second cell is not a balance"
        else -> "the row does not end with a time, a Hijri date and a Gregorian date"
    }

    /** A row's own movement, with the sign settled from the running balance when it is ambiguous. */
    private class Resolved(
        val page: Int,
        val lines: List<String>,
        val channel: String,
        val balance: Double,
        val movement: Double,
        val reference: String,
        val description: String,
        val time: String,
        val date: String
    )

    /**
     * A statement with one amount column per row is unambiguous. One with a debit column and a
     * credit column prints two amounts, and which is which is not visible in flattened text, so
     * the running balance decides: only one reading makes `balance - movement` equal the balance
     * printed on the next row. When neither reading fits, the row is reported, not guessed.
     */
    private fun resolveMovements(
        candidates: List<Candidate>,
        problems: MutableList<StatementProblem>
    ): List<Resolved> {
        val out = ArrayList<Resolved>(candidates.size)
        candidates.forEachIndexed { position, candidate ->
            val movement = when (candidate.movements.size) {
                1 -> candidate.movements[0]
                else -> {
                    val next = candidates.getOrNull(position + 1)?.balance
                    val options = ArrayList<Double>()
                    for (debit in candidate.movements.indices) {
                        for (credit in candidate.movements.indices) {
                            if (debit == credit) continue
                            options += candidate.movements[debit] - candidate.movements[credit]
                        }
                    }
                    val fits = options.firstOrNull { option ->
                        next != null && Money.cents(candidate.balance - option) == Money.cents(next)
                    }
                    if (fits == null) {
                        problems += StatementProblem(
                            candidate.page,
                            "the row prints ${candidate.movements.size} amounts and the running balance " +
                                "does not say which is the debit and which the credit",
                            candidate.lines
                        )
                        return@forEachIndexed
                    }
                    fits
                }
            }
            out += Resolved(
                page = candidate.page,
                lines = candidate.lines,
                channel = candidate.channel,
                balance = candidate.balance,
                movement = Money.round2(movement),
                reference = candidate.reference,
                description = candidate.description,
                time = candidate.time,
                date = candidate.date
            )
        }
        return out
    }
}
