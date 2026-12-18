package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.CellKind
import dev.musaed.app.data.extract.ExtractionResult
import dev.musaed.app.data.extract.ExtractionTable

/** One posted line of the ledger, with the two money columns kept apart as the sheet prints them. */
data class LedgerRow(
    /** Position among the dated rows, 1 for the first. */
    val index: Int,
    /** The spreadsheet row it came from, so a person can find it in the workbook. */
    val sheetRow: Int,
    val date: String,
    val description: String,
    val debit: Double,
    val credit: Double,
    /** The entry's own number, as the export prints it; empty when the file does not carry one. */
    val journal: String = "",
    /** The document the entry was posted from; empty when the file does not carry one. */
    val document: String = "",
    /** The entry type the export names, such as Bank Receipt; empty when the file names none. */
    val type: String = ""
) {
    /** Signed the way the statement prints it: positive is money in, negative is money out. */
    val signed: Double get() = Money.round2(debit - credit)
}

/**
 * Which columns were read as what. Reported with the result, because a reconciliation is only as
 * good as the columns it read: a person must be able to see that the date came from C, the
 * description from K, and the amounts from T and U.
 */
data class LedgerLayout(
    val dateColumn: Int,
    val descriptionColumn: Int,
    val debitColumn: Int,
    val creditColumn: Int,
    val openingSheetRow: Int?,
    val openingAmount: Double?,
    val notes: List<String>,
    /**
     * The header text each column carries in the file, when the file names it.
     *
     * The note used to print only the role - "date A" - and a model reading that copied "date"
     * into a query filter on a file whose column is called التاريخ, and lost a whole run to it.
     * The file's own words are what a filter has to use, so they are what the note prints.
     */
    val headers: Map<Int, String> = emptyMap()
) {
    fun letter(column: Int): String = dev.musaed.app.data.extract.Cell.columnName(column)

    /** "A (التاريخ)" when the file names the column, "A" when it does not. */
    fun column(column: Int): String {
        val header = headers[column]?.trim().orEmpty()
        return if (header.isEmpty()) letter(column) else letter(column) + " (" + header + ")"
    }
}

data class LedgerTable(
    val rows: List<LedgerRow>,
    val layout: LedgerLayout?,
    val opening: Double?,
    val closing: Double?,
    val problems: List<String>,
    /**
     * Rows the file holds that carry money but no date the reader could parse.
     *
     * They are not postings, because a posting without a date cannot be placed in a period, and
     * they are not nothing either: the workbook used to drop them before anything counted them, so
     * every count in it could be short without a word. They are counted here and printed on their
     * own line, in neither the period figure nor the annual one.
     */
    val undated: Int = 0
) {
    val inTotal: Double get() = Money.round2(rows.sumOf { it.debit })
    val outTotal: Double get() = Money.round2(rows.sumOf { it.credit })
    val net: Double get() = Money.round2(rows.sumOf { it.signed })
}

/**
 * The ledger side of a reconciliation, read from the workbook the app already extracts.
 *
 * A GL export has no header row a parser can trust and no fixed column order, so the columns are
 * found from what they contain rather than from where they sit: the column that holds dates is the
 * date column, the pair of columns where each row has a value in exactly one of them is the
 * debit/credit pair, and the column with the longest text is the description. What was found is
 * reported, so a wrong reading is visible instead of silently producing wrong numbers.
 */
object LedgerTableBuilder {

    fun build(result: ExtractionResult): LedgerTable {
        val table = result.tables.firstOrNull()
            ?: return LedgerTable(
                emptyList(), null, null, null,
                listOf("the workbook came back with no table: ${result.reason ?: "nothing was extracted"}")
            )

        val problems = ArrayList<String>()
        val notes = ArrayList<String>()
        val dateColumn = dateColumnOf(table)
        if (dateColumn == null) {
            return LedgerTable(
                emptyList(), null, null, null,
                listOf("no column holds dates, so the workbook could not be read as a ledger")
            )
        }

        val numeric = numericColumns(table, dateColumn)
        if (numeric.size < 2) {
            return LedgerTable(
                emptyList(), null, null, null,
                listOf(
                    "the workbook has ${numeric.size} numeric column(s) besides the date; a ledger " +
                        "needs a debit and a credit column"
                )
            )
        }
        val pair = moneyPair(table, numeric)
        val opening = openingRowOf(table, dateColumn, pair.first, pair.second)
        // The header is asked first: it is the only thing in the file that says which money column
        // is which. Taking the first one in sheet order was right here by luck, and would have been
        // silently wrong on an export that prints credit before debit.
        val labelled = labelledMoneyColumns(table, numeric)
        // A bank account is an asset: its opening balance sits in the column the account is
        // debited in, which is the next best evidence when no header names the columns.
        val debitColumn: Int
        val creditColumn: Int
        if (labelled != null) {
            debitColumn = labelled.first
            creditColumn = labelled.second
        } else if (opening != null && opening.second != null) {
            debitColumn = opening.second!!
            creditColumn = if (debitColumn == pair.first) pair.second else pair.first
        } else {
            debitColumn = pair.first
            creditColumn = pair.second
            notes += "no header names the two money columns and there is no opening-balance row, " +
                "so the first money column is read as the debit"
        }

        val descriptionColumn = descriptionColumnOf(table, setOf(dateColumn, debitColumn, creditColumn))
        val references = labelledColumns(table)

        val rows = ArrayList<LedgerRow>()
        var undated = 0
        for (row in 0 until table.rowCount) {
            val date = dateAt(table, dateColumn, row)
            if (date == null) {
                // A row with money on it and no readable date is kept as a count, never dropped in
                // silence: the workbook says how many there are and leaves them out of every total.
                val d = table.cell(row, debitColumn)?.number ?: 0.0
                val c = table.cell(row, creditColumn)?.number ?: 0.0
                if (Money.cents(d) != 0L || Money.cents(c) != 0L) undated++
                continue
            }
            val debit = table.cell(row, debitColumn)?.number ?: 0.0
            val credit = table.cell(row, creditColumn)?.number ?: 0.0
            if (Money.cents(debit) == 0L && Money.cents(credit) == 0L) {
                problems += "row ${row + 1} has a date but no amount, so it is not a posting"
                continue
            }
            rows += LedgerRow(
                index = rows.size + 1,
                sheetRow = row + 1,
                date = date,
                description = descriptionColumn?.let { table.cell(row, it)?.text.orEmpty() }.orEmpty().trim(),
                debit = Money.round2(debit),
                credit = Money.round2(credit),
                journal = references.first?.let { table.cell(row, it)?.text.orEmpty() }.orEmpty().trim(),
                document = references.second?.let { table.cell(row, it)?.text.orEmpty() }.orEmpty().trim(),
                type = references.third?.let { table.cell(row, it)?.text.orEmpty() }.orEmpty().trim()
            )
        }

        val openingAmount = opening?.let { it.first }
        val closing = if (openingAmount != null) {
            Money.round2(openingAmount + rows.sumOf { it.debit } - rows.sumOf { it.credit })
        } else {
            null
        }
        if (openingAmount != null && opening?.second == null) {
            notes += "an opening-balance row was found but both money columns were empty on it"
        }

        return LedgerTable(
            rows = rows,
            layout = LedgerLayout(
                dateColumn = dateColumn,
                descriptionColumn = descriptionColumn ?: -1,
                debitColumn = debitColumn,
                creditColumn = creditColumn,
                openingSheetRow = opening?.let { it.third },
                openingAmount = openingAmount,
                notes = notes,
                headers = listOfNotNull(dateColumn, descriptionColumn, debitColumn, creditColumn)
                    .filter { it >= 0 }
                    .associateWith { column -> headerTextOf(table, column) }
                    .filterValues { it.isNotEmpty() }
            ),
            opening = openingAmount,
            closing = closing,
            problems = problems,
            undated = undated
        )
    }

    /** The column whose cells are dates most often. */
    private fun dateColumnOf(table: ExtractionTable): Int? {
        var best: Int? = null
        var bestCount = 0
        for (column in 0 until table.columnCount) {
            var count = 0
            for (row in 0 until table.rowCount) {
                val cell = table.cell(row, column) ?: continue
                if (cell.kind == CellKind.DATE || (cell.kind == CellKind.TEXT && Dates.iso(cell.text) != null)) {
                    count++
                }
            }
            if (count > bestCount) {
                best = column
                bestCount = count
            }
        }
        return if (bestCount >= 2) best else null
    }

    /**
     * The reference columns, found by the labels the export prints rather than by where they sit:
     * a ledger carries a journal number, a document number and an entry type, and a reader that
     * skipped them would hand back a thinner row than the file holds. An absent label is null, not
     * an empty column, so a file that does not carry them reads exactly as it did before.
     */
    private fun labelledColumns(table: ExtractionTable): Triple<Int?, Int?, Int?> {
        var journal: Int? = null
        var document: Int? = null
        var type: Int? = null
        for (row in 0 until minOf(3, table.rowCount)) {
            for (column in 0 until table.columnCount) {
                val text = table.cell(row, column)?.text?.trim()?.lowercase() ?: continue
                if (text.isEmpty()) continue
                if (journal == null && (text.startsWith("journal no") || text == "رقم القيد")) {
                    journal = column
                } else if (document == null &&
                    (text.startsWith("doc no") || text.startsWith("document") || text == "رقم المستند")
                ) {
                    document = column
                } else if (type == null && (text == "type" || text == "النوع")) {
                    type = column
                }
            }
        }
        return Triple(journal, document, type)
    }

    /** Columns that hold numbers in most rows, which is where a debit or credit column can be. */
    /**
     * The two money columns as the file's own header names them.
     *
     * Only the first few rows are searched: a header sits at the top, and a description cell deep in
     * the file that happens to contain the word "debit" is not a header.
     */
    /**
     * The text the file itself puts at the top of a column.
     *
     * Only the first few rows are searched, for the same reason the header search is: a description
     * deep in the file is not a header. Empty when the column has no label at all, which the note
     * then prints as the bare letter rather than inventing a name.
     */
    private fun headerTextOf(table: ExtractionTable, column: Int): String {
        for (row in 0 until minOf(5, table.rowCount)) {
            val text = table.cell(row, column)?.text?.trim().orEmpty()
            if (text.isNotEmpty()) return text
        }
        return ""
    }

    private fun labelledMoneyColumns(table: ExtractionTable, columns: List<Int>): Pair<Int, Int>? {
        for (row in 0 until minOf(5, table.rowCount)) {
            val header = table.rowText(row)
            val debit = MoneyColumns.indexOf(header, MoneyColumns.debit)
            val credit = MoneyColumns.indexOf(header, MoneyColumns.credit)
            if (debit >= 0 && credit >= 0 && debit != credit &&
                debit in columns && credit in columns
            ) {
                return debit to credit
            }
        }
        return null
    }

    private fun numericColumns(table: ExtractionTable, dateColumn: Int): List<Int> {
        // Debit and credit are complementary: each posting sits in one column and leaves the other
        // empty, so each of the two holds a number in about half the rows and never in all of them.
        // Requiring half the rows put the fixture's ledger one cell over the line - the run was told
        // its ledger "has 1 numeric column" when it has two - so a quarter is the bar. A column of
        // reference numbers or years is not excluded by this count anyway: moneyPair wants the pair
        // where a row has a value in exactly one of them.
        val needed = maxOf(2, table.rowCount / 4)
        return (0 until table.columnCount).filter { column ->
            if (column == dateColumn) return@filter false
            var count = 0
            for (row in 0 until table.rowCount) {
                if (table.cell(row, column)?.kind == CellKind.NUMBER) count++
            }
            count >= needed
        }
    }

    /**
     * The debit/credit pair: the two columns where a row has a value in exactly one of them. That
     * is what separates money columns from reference numbers, years and sequence numbers, which
     * carry a value in every row at once.
     */
    private fun moneyPair(table: ExtractionTable, columns: List<Int>): Pair<Int, Int> {
        var best = columns[0] to columns[1]
        var bestScore = -1L
        var bestWeight = -1.0
        for (left in columns) {
            for (right in columns) {
                if (right <= left) continue
                var exclusive = 0L
                var weight = 0.0
                for (row in 0 until table.rowCount) {
                    val a = table.cell(row, left)?.number ?: 0.0
                    val b = table.cell(row, right)?.number ?: 0.0
                    val aSet = Money.cents(a) != 0L
                    val bSet = Money.cents(b) != 0L
                    if (aSet != bSet) exclusive++
                    weight += Math.abs(a) + Math.abs(b)
                }
                if (exclusive > bestScore || (exclusive == bestScore && weight > bestWeight)) {
                    best = left to right
                    bestScore = exclusive
                    bestWeight = weight
                }
            }
        }
        return best
    }

    /** The first row with no date but a value in one money column: the opening balance, usually. */
    private fun openingRowOf(
        table: ExtractionTable,
        dateColumn: Int,
        left: Int,
        right: Int
    ): Triple<Double, Int?, Int>? {
        for (row in 0 until table.rowCount) {
            if (dateAt(table, dateColumn, row) != null) continue
            val a = table.cell(row, left)?.number ?: 0.0
            val b = table.cell(row, right)?.number ?: 0.0
            val aSet = Money.cents(a) != 0L
            val bSet = Money.cents(b) != 0L
            if (aSet == bSet) continue
            return Triple(Money.round2(if (aSet) a else b), if (aSet) left else right, row + 1)
        }
        return null
    }

    /** The text column with the most substance: the descriptions, not the type codes. */
    private fun descriptionColumnOf(table: ExtractionTable, taken: Set<Int>): Int? {
        var best: Int? = null
        var bestScore = 0L
        for (column in 0 until table.columnCount) {
            if (column in taken) continue
            var score = 0L
            for (row in 0 until table.rowCount) {
                val cell = table.cell(row, column) ?: continue
                if (cell.kind != CellKind.TEXT) continue
                val length = cell.text.trim().length
                if (length >= 8) score += length
            }
            if (score > bestScore) {
                best = column
                bestScore = score
            }
        }
        return best
    }

    private fun dateAt(table: ExtractionTable, column: Int, row: Int): String? {
        val cell = table.cell(row, column) ?: return null
        if (cell.kind == CellKind.DATE) return Dates.iso(cell.text)
        if (cell.kind == CellKind.TEXT) return Dates.iso(cell.text)
        return null
    }
}
