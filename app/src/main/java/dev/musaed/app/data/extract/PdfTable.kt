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

    /**
     * How wide a column's band is, in points.
     *
     * Wide enough to hold a right-aligned figure of any length and narrow enough that two columns
     * of a statement do not merge into one: the gaps between columns on a bank statement are
     * several times this.
     */
    private const val EDGE_BAND = 14.0

    /**
     * The cell without its bidi control characters.
     *
     * This file draws each Arabic word in visual order wrapped in the marks that say so, and the
     * marks sit inside the cell text: a header cell then reads «\u202bخيراتلا\u202c», which matches
     * neither «التاريخ» nor its reverse. The marks say how to lay the word out, not what it says,
     * so they are dropped before anything compares it.
     */
    private fun stripMarks(text: String): String = text.filter { char ->
        char != '\u200e' && char != '\u200f' && char != '\u202a' && char != '\u202b' &&
            char != '\u202c' && char != '\u202d' && char != '\u202e' && char != '\u2066' &&
            char != '\u2067' && char != '\u2068' && char != '\u2069'
    }

    fun of(page: Int, lines: List<PdfExtractor.Page.Line>): ExtractionTable? {
        val usable = lines.filter { line -> line.runs.any { it.text.isNotBlank() } }
        if (usable.size < MIN_LINES) return null

        // A column edge is a band of x positions, not one exact x. A right-aligned figure starts
        // further left the wider it is, so "53,695.80" and "1,247.52" begin a character apart and
        // a rule that only accepts the same x to within a point or two sees a different column for
        // every number - which is why a page that is plainly a table came back with no table at
        // all. The bands are merged while they are close and the average of each band is the edge.
        val starts = usable.flatMap { line -> line.runs.map { it.x } }.sorted()
        val bands = ArrayList<MutableList<Double>>()
        for (x in starts) {
            val last = bands.lastOrNull()
            if (last != null && x - last.last() <= EDGE_BAND) last.add(x) else bands.add(mutableListOf(x))
        }
        val edges = bands.map { band -> band.average() }
        val minimum = maxOf(2, usable.size / SHARE)
        val columns = edges.filter { edge ->
            usable.count { line -> line.runs.any { abs(it.x - edge) <= EDGE_BAND } } >= minimum
        }
        if (columns.size < 3) return null

        val cells = ArrayList<Cell>(usable.size * columns.size)
        usable.forEachIndexed { row, line ->
            val buckets = Array(columns.size) { StringBuilder() }
            for (run in line.runs) {
                // This generator draws Arabic one glyph at a time, so a run holds a single letter and
                // a word arrives as several runs. Joining them with a space spelled the date header
                // out as «ا ل ت ا ر ي خ», which matches no word in any language, and spelled a figure
                // out as «4 2 8 , 3 5 0 . 7 5», which parses as nothing. So the letters of a cell are
                // put back together without a separator, and the space between two words is the one
                // thing the page still draws for itself: a blank run.
                if (run.text.isBlank()) {
                    val blank = columns.indices.minByOrNull { column -> abs(columns[column] - run.x) }
                    if (blank != null && buckets[blank].isNotEmpty()) buckets[blank].append(' ')
                    continue
                }
                // A PDF draws Arabic in visual order: the letters of each word come out reversed,
                // and a header drawn that way reads «خيراتلا» rather than «التاريخ». The plain-text
                // path has always put that back (Parsed.text), and the table path did not, so a
                // table built from an Arabic statement had a header the reader could not recognise
                // even though every cell was in the right column.
                val text = stripMarks(
                    TextUtil.normaliseArabicForms(
                        ArabicBidi.reorder(listOf(run.text.trim()))
                    )
                )
                if (text.isEmpty()) continue
                // The nearest band, not the last one that starts before this run: a right-aligned
                // figure can begin before its column's average x.
                val index = columns.indices.minByOrNull { column -> abs(columns[column] - run.x) }
                    ?: continue
                if (abs(columns[index] - run.x) > EDGE_BAND) continue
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
