package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.Cell
import dev.musaed.app.data.extract.CellKind
import java.time.LocalDate

/**
 * The ledger rows of a GL export, read off the cells the workbook reader already produced.
 *
 * The export has no header row: its first row is the opening balance, and every row after it is a
 * journal line whose date is in one column and whose debit and credit are the last two money
 * columns. Columns are found by what they hold rather than by a fixed index, so a workbook with a
 * column inserted does not silently shift every amount into the wrong field.
 */
object LedgerParser {

    private val ISO_DATE = Regex("""^\d{4}-\d{2}-\d{2}$""")

    private fun number(cell: Cell): Double? = when {
        cell.isEmpty -> null
        cell.number != null -> cell.number
        else -> cell.text.replace(",", "").trim().toDoubleOrNull()
    }

    data class Parsed(val opening: Double?, val lines: List<LedgerLine>, val unreadableRows: Int)

    fun parse(cells: List<Cell>): Parsed {
        if (cells.isEmpty()) return Parsed(null, emptyList(), 0)
        val rows = cells.groupBy { it.row }.toSortedMap()
        var opening: Double? = null
        val lines = ArrayList<LedgerLine>()
        var unreadable = 0

        rows.forEach { (rowIndex, rowCells) ->
            val ordered = rowCells.sortedBy { it.column }
            val numbers = ordered.mapNotNull { number(it) }
            if (rowIndex == rows.firstKey()) {
                // The opening row carries the balance in its debit column and a zero credit.
                opening = numbers.lastOrNull()?.let { last ->
                    val before = numbers.getOrNull(numbers.size - 2) ?: 0.0
                    before - last
                }
                return@forEach
            }
            val dateText = ordered.firstOrNull { ISO_DATE.matches(it.text.trim()) }?.text?.trim()
            val date = dateText?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            if (date == null || numbers.size < 2) {
                unreadable++
                return@forEach
            }
            val debit = numbers[numbers.size - 2]
            val credit = numbers.last()
            val description = ordered
                .filter { it.kind == CellKind.TEXT && it.text.trim().length > 8 && !ISO_DATE.matches(it.text.trim()) }
                .joinToString(" / ") { it.text.trim() }
                .take(300)
            lines.add(LedgerLine(date = date, debit = debit, credit = credit, description = description))
        }
        return Parsed(opening, lines.sortedBy { it.date }, unreadable)
    }
}
