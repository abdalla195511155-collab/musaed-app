package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.ExtractionTable
import java.time.LocalDate

/**
 * A statement read out of cells that already sit in columns, whether they came from a spreadsheet
 * or from a PDF whose words were placed back into columns by their x position.
 *
 * This is the part both readers share, and the reason it is one object: the two ways a statement
 * arrives must produce the same rows, the same signed amounts, the same opening balance and the
 * same balance-chain check. A second copy of this logic would drift, and a drifted copy is how a
 * tool starts being right on one file and wrong on the next.
 */
internal object StatementCells {

    private val dateWords = listOf("date", "تاريخ", "التاريخ", "تاريخ العملية")
    private val descriptionWords = listOf(
        "description", "details", "narrative", "particulars", "بيان", "البيان", "تفاصيل", "الوصف", "وصف"
    )
    private val amountWords = listOf("amount", "value", "مبلغ", "المبلغ", "قيمة", "القيمة")
    private val debitWords = listOf("debit", "withdrawal", "withdrawals", "مدين", "مدينة", "سحب", "مسحوب")
    private val creditWords = listOf("credit", "deposit", "deposits", "دائن", "دائنة", "ايداع", "إيداع")
    private val balanceWords = listOf("balance", "رصيد", "الرصيد")

    /** What one table yielded: its rows, its opening balance, and what it refused to invent. */
    data class Read(
        val rows: List<StatementRow>,
        val opening: Double?,
        val skipped: Int,
        val headerLines: Int
    )

    /**
     * Reads one table of cells. [carried] is the balance the previous page ended on, so a statement
     * that continues over pages keeps one chain.
     */
    fun read(table: ExtractionTable, carried: Double? = null, page: Int = 1): Read? {
        val headerIndex = headerRow(table) ?: return null
        val header = table.rowText(headerIndex).map { it.trim().lowercase() }

        fun column(words: List<String>): Int =
            header.indexOfFirst { cell -> cell.isNotBlank() && says(cell, words) }

        val dateCol = column(dateWords)
        if (dateCol < 0) return null
        val descriptionCol = column(descriptionWords)
        val amountCol = column(amountWords)
        val debitCol = column(debitWords)
        val creditCol = column(creditWords)
        val balanceCol = column(balanceWords)
        // A statement without an amount somewhere is not a statement: say so by returning nothing.
        if (amountCol < 0 && debitCol < 0 && creditCol < 0) return null

        val rows = ArrayList<StatementRow>()
        var opening: Double? = null
        var previousBalance: Double? = carried
        var skipped = 0

        for (row in (headerIndex + 1) until table.rowCount) {
            val cells = table.rowText(row)
            fun at(index: Int): String = if (index in cells.indices) cells[index].trim() else ""

            val date = parseDate(at(dateCol))
            val amount = amount(cells, amountCol, debitCol, creditCol)
            val balance = if (balanceCol >= 0) Money.parseCell(at(balanceCol)) else null

            if (date == null) {
                // The opening balance sits on a row of its own with no date, and a totals row sits
                // at the bottom with no date either: one is the start of the chain, the other is
                // arithmetic on rows already read, so neither becomes a transaction.
                if (rows.isEmpty() && opening == null && previousBalance == null && amount == null && balance != null) {
                    opening = balance
                    previousBalance = balance
                } else if (amount != null || balance != null) {
                    skipped += 1
                }
                continue
            }
            if (amount == null) {
                skipped += 1
                continue
            }
            rows += StatementRow(
                index = rows.size + 1,
                page = page,
                date = date,
                time = "",
                channel = "",
                description = at(descriptionCol).ifBlank { at(descriptionCol + 1) },
                reference = "",
                amount = Money.round2(amount),
                balance = Money.round2(balance ?: (previousBalance ?: 0.0) + amount)
            )
            previousBalance = rows.last().balance
        }

        if (rows.isEmpty()) return null
        return Read(rows = rows, opening = opening, skipped = skipped, headerLines = headerIndex + 1)
    }

    /**
     * One statement out of one or more tables read in order.
     *
     * The chain is counted in both directions and the better one is reported: a statement prints
     * newest first as often as oldest first, the number is a diagnostic, and a reading that is
     * right one way round should not look broken because of the order.
     */
    fun table(reads: List<Read>, pageCount: Int): StatementTable {
        val rows = ArrayList<StatementRow>()
        val problems = ArrayList<StatementProblem>()
        var headerLines = 0
        reads.forEach { read ->
            headerLines += read.headerLines
            read.rows.forEach { row ->
                rows += row.copy(index = rows.size + 1)
            }
            if (read.skipped > 0) {
                problems += StatementProblem(
                    page = read.rows.firstOrNull()?.page ?: 1,
                    reason = "${read.skipped} row(s) had no date or no amount, so they were not read as transactions",
                    lines = emptyList()
                )
            }
        }
        val opening = reads.firstOrNull()?.opening
        val dates = rows.map { it.date }.sorted()
        return StatementTable(
            rows = rows,
            problems = problems,
            pageCount = pageCount.coerceAtLeast(1),
            headerLinesDropped = headerLines,
            account = null,
            periodFrom = dates.firstOrNull(),
            periodTo = dates.lastOrNull(),
            chainBreaks = minOf(chainBreaks(rows, opening), chainBreaks(rows.reversed(), opening)),
            openingBalance = opening,
            closingBalance = rows.lastOrNull()?.balance
        )
    }

    /** The first row whose cells name a date and an amount: the header of the table. */
    /**
     * Whether a cell says one of these words, in either direction.
     *
     * A PDF draws Arabic in visual order, so a header cell arrives as «خيراتلا» where the word is
     * «التاريخ». Reordering the page fixes most of it and clearly did not fix this one - the reader
     * still found no header on 34 of 34 pages - so the comparison accepts the word and its reverse
     * rather than betting the whole reading on one direction being right.
     */
    private fun says(cell: String, words: List<String>): Boolean =
        words.any { word -> cell.contains(word) || cell.contains(word.reversed()) }

    fun headerRow(table: ExtractionTable): Int? {
        val limit = minOf(table.rowCount, 40)
        for (row in 0 until limit) {
            val cells = table.rowText(row).map { it.trim().lowercase() }
            fun has(words: List<String>) = cells.any { cell -> cell.isNotBlank() && says(cell, words) }
            if (has(dateWords) && (has(amountWords) || has(debitWords) || has(creditWords))) return row
        }
        return null
    }

    /**
     * The row's amount, signed the way the statement prints it: a debit is money out, so it is
     * negative. A single amount column is taken as it stands, which is what an export that already
     * signs its amounts means.
     */
    private fun amount(cells: List<String>, amountCol: Int, debitCol: Int, creditCol: Int): Double? {
        fun at(index: Int): String = if (index in cells.indices) cells[index].trim() else ""
        if (debitCol >= 0 || creditCol >= 0) {
            val debit = if (debitCol >= 0) Money.parseCell(at(debitCol)) else null
            val credit = if (creditCol >= 0) Money.parseCell(at(creditCol)) else null
            if (debit == null && credit == null) return null
            return (credit ?: 0.0) - Math.abs(debit ?: 0.0)
        }
        return if (amountCol >= 0) Money.parseCell(at(amountCol)) else null
    }

    private fun chainBreaks(rows: List<StatementRow>, opening: Double?): Int {
        var breaks = 0
        var previous = opening
        for (row in rows) {
            val expected = previous?.plus(row.amount)
            if (expected != null && kotlin.math.abs(expected - row.balance) > 0.02) breaks += 1
            previous = row.balance
        }
        return breaks
    }

    /**
     * A date cell as `yyyy-MM-dd`: the forms a bank export writes, plus the serial number a
     * spreadsheet stores when the column is formatted as a date but read as a number.
     */
    fun parseDate(text: String): String? {
        val clean = text.trim().removeSuffix("Z")
        if (clean.isEmpty()) return null
        val parts = clean.split('/', '-')
        if (parts.size == 3) {
            val first = parts[0].toIntOrNull()
            val second = parts[1].toIntOrNull()
            val third = parts[2].toIntOrNull()
            if (first != null && second != null && third != null) {
                // A four-digit last part is a year at the end (day first); a four-digit first part
                // is a year at the start. Anything else is not a date this reader will guess at.
                if (third > 1000) {
                    runCatching { LocalDate.of(third, second, first) }.getOrNull()
                        ?.let { return it.toString() }
                }
                if (first > 1000) {
                    runCatching { LocalDate.of(first, second, third) }.getOrNull()
                        ?.let { return it.toString() }
                }
            }
        }
        // An Excel serial date: days since 1899-12-30, which is the epoch Excel actually counts.
        val serial = clean.replace(",", "").toDoubleOrNull()
        if (serial != null && serial > 20_000 && serial < 80_000) {
            return runCatching {
                LocalDate.of(1899, 12, 30).plusDays(serial.toLong()).toString()
            }.getOrNull()
        }
        return null
    }
}
