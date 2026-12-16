package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.ExtractionResult

/**
 * A statement that is a PDF laid out as a real table.
 *
 * The old reader rebuilt rows from the page text printed one cell per line, which is one particular
 * bank's print and not a normal table. An ordinary tabular PDF was refused with the same sentence a
 * spreadsheet was refused with, so the model was told a readable statement was unreadable.
 *
 * The extractor now keeps where each run of text starts, and puts the runs of a page back into
 * columns by their x position, so this reader sees cells and hands them to [StatementCells], the
 * same reading the spreadsheet path uses.
 *
 * It is deliberately suspicious of its own column assignment: if the balance chain does not add up
 * across the rows it produced, the columns were probably assigned wrong, and it returns nothing so
 * the page-text reader gets its turn. A statement that was read the wrong way round is worse than
 * one that was not read at all, because nothing downstream can tell.
 */
object PdfStatement {

    /** How many rows may break the chain before the column assignment is treated as wrong. */
    private const val BREAK_RATIO = 10

    fun build(result: ExtractionResult): StatementTable? {
        val pages = result.tables
        if (pages.isEmpty()) return null
        val reads = ArrayList<StatementCells.Read>()
        var carried: Double? = null
        for (table in pages) {
            val read = StatementCells.read(table, carried = carried, page = table.page ?: 1) ?: continue
            if (read.rows.isEmpty()) continue
            reads += read
            // The next page continues the balance this one ended on, so one chain spans the file.
            carried = read.rows.lastOrNull()?.balance
        }
        if (reads.isEmpty()) return null
        val table = StatementCells.table(reads, pageCount = pages.size)
        if (table.chainBreaks > maxOf(2, table.rows.size / BREAK_RATIO)) return null
        return table
    }
}
