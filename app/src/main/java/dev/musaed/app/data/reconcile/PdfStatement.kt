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

    /**
     * What the column reader made of the file, and why it made nothing of it.
     *
     * The refusal used to be one sentence for three different defects - no tables on any page, no
     * page with a header the reader recognises, or rows read whose balance does not run - and each
     * of those is a different fix. The counts are here so the message can say which one it was.
     */
    data class Read(val table: StatementTable?, val refusal: String?)

    fun read(result: ExtractionResult): Read {
        val pages = result.tables
        if (pages.isEmpty()) {
            return Read(
                null,
                "no table was detected on any of ${result.pageCount} page(s): the page text came " +
                    "back as lines rather than as columns"
            )
        }
        val reads = ArrayList<StatementCells.Read>()
        var withHeader = 0
        var carried: Double? = null
        for (table in pages) {
            val read = StatementCells.read(table, carried = carried, page = table.page ?: 1)
            if (read == null) continue
            withHeader++
            if (read.rows.isEmpty()) continue
            reads += read
            carried = read.rows.lastOrNull()?.balance
        }
        if (reads.isEmpty()) {
            return Read(
                null,
                "a table was detected on ${pages.size} page(s) and $withHeader of them had a " +
                    "header the reader recognised, but no data row came out of it"
            )
        }
        val table = StatementCells.table(reads, pageCount = pages.size)
        val allowed = maxOf(2, table.rows.size / BREAK_RATIO)
        if (table.chainBreaks > allowed) {
            return Read(
                null,
                "${table.rows.size} row(s) were read and the balance does not run: " +
                    "${table.chainBreaks} step(s) move by something other than the amount beside " +
                    "them, and up to $allowed would have been tolerated"
            )
        }
        return Read(table, null)
    }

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
