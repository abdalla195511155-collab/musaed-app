package dev.musaed.app.data.extract

import kotlin.math.abs

/**
 * Puts a PDF page's runs back into columns, so a statement that is a real table can be read.
 *
 * A PDF has no columns. It has text drawn at positions, and a table is only a table because the
 * figures line up vertically. The reader used to throw the positions away and print one run per
 * line, which is exactly one bank's layout; an ordinary tabular statement came back as a column of
 * words and was refused as unreadable.
 *
 * So the columns are recovered here, before anything tries to read the page: an x that carries a
 * run on many lines is a column's left edge, while a word inside a description starts wherever it
 * starts and appears once. The runs of each line are then placed into those bands, and the page is
 * offered as an ordinary table of cells that the same reader as a spreadsheet can read.
 *
 * What it does not do: it does not decide whether the result is a statement. A page of prose also
 * has runs that start at the same x on every line, so this may well return a table for it. The
 * statement reader is the one that looks for a header naming a date and an amount, and the balance
 * chain is what tells a right reading from a wrong one.
 */
internal object PdfTable {

    /** How close two x positions must be to count as the same column edge, in points. */
    private const val TOLERANCE = 5.0

    /** A page shorter than this cannot say anything about columns. */
    private const val MIN_LINES = 4

    /**
     * A column edge must appear on at least a quarter of the page's lines, and on two lines at the
     * very least.
     *
     * Two, because a sparse column is still a column: a credit column is empty on most rows, and a
     * threshold of a third of the page dropped it - which put the salary into the debit column and
     * broke the balance chain on a statement that was perfectly readable.
     */
    private const val SHARE = 4

    fun of(page: Int, lines: List<PdfExtractor.Page.Line>): ExtractionTable? {
        val usable = lines.filter { line -> line.runs.any { it.text.isNotBlank() } }
        if (usable.size < MIN_LINES) return null

        val starts = usable.flatMap { line -> line.runs.map { it.x } }.sorted()
        val edges = ArrayList<Double>()
        for (x in starts) {
            if (edges.isEmpty() || x - edges.last() > TOLERANCE) edges.add(x)
        }
        val minimum = maxOf(2, usable.size / SHARE)
        val columns = edges.filter { edge ->
            usable.count { line -> line.runs.any { abs(it.x - edge) <= TOLERANCE } } >= minimum
        }
        if (columns.size < 3) return null

        val cells = ArrayList<Cell>(usable.size * columns.size)
        usable.forEachIndexed { row, line ->
            val buckets = Array(columns.size) { StringBuilder() }
            for (run in line.runs) {
                val text = run.text.trim()
                if (text.isEmpty()) continue
                val index = columns.indexOfLast { it <= run.x + TOLERANCE }
                if (index < 0) continue
                if (buckets[index].isNotEmpty()) buckets[index].append(' ')
                buckets[index].append(text)
            }
            buckets.forEachIndexed { column, text ->
                // Every column of every row is written, including the empty ones: a table whose
                // empty cells are missing shifts the columns to its left, and every figure after
                // them lands in the wrong column.
                cells += if (text.isEmpty()) {
                    Cell.empty(row, column)
                } else {
                    Cell(
                        address = Cell.addressOf(row, column),
                        row = row,
                        column = column,
                        kind = CellKind.TEXT,
                        text = text.toString()
                    )
                }
            }
        }
        return ExtractionTable(
            name = null,
            rowCount = usable.size,
            columnCount = columns.size,
            cells = cells,
            page = page
        )
    }
}
