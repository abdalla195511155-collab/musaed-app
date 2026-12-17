package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.ExtractionResult

/**
 * A statement that is already a table: an xlsx or csv export of the account.
 *
 * The PDF reader rebuilds rows from flattened page text, because that is all a PDF used to offer. A
 * spreadsheet offers the rows themselves, and the tool ran it through the PDF reader anyway: a real
 * 1,501-row xlsx export came back as «Its text does not look like a statement table» while
 * `profile_file` read the same file correctly a second later. That is a tool defect, not a model
 * one, and this is the reader that fixes it.
 *
 * What it does not do: it does not guess. Without a header row that names a date column and an
 * amount column, it returns nothing and the page-text reader says its own sentence, so a file it
 * cannot read is never half-read into a wrong workbook.
 *
 * The reading itself lives in [StatementCells], because a PDF with real columns is read by the same
 * rules and must not drift from this one.
 */
object SpreadsheetStatement {

    /** The first sheet that reads as a statement, or null when none of them does. */
    fun build(result: ExtractionResult): StatementTable? {
        for (table in result.tables) {
            val read = StatementCells.read(table) ?: continue
            if (read.rows.isNotEmpty()) return StatementCells.table(listOf(read), pageCount = 1)
        }
        return null
    }

    /** A date cell as `yyyy-MM-dd`, or null when it is not a date this reader will guess at. */
    fun parseDate(text: String): String? = StatementCells.parseDate(text)
}
