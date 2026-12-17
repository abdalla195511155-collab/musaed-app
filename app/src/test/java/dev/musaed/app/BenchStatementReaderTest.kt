package dev.musaed.app

import dev.musaed.app.data.extract.TextExtraction
import dev.musaed.app.data.reconcile.PdfStatement
import dev.musaed.app.data.reconcile.StatementTableBuilder
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The statement reader on the benchmark's own PDF: Arabic, drawn column by column.
 *
 * The generator draws the whole of one column before the next - all the balances, then all the
 * debits, then all the credits, then all the dates, then all the descriptions - so in reading order
 * no amount ever sits beside its date and a reader that takes consecutive lines as rows rebuilds
 * nothing. What puts the cells back together is the y they were drawn on.
 */
class BenchStatementReaderTest {

    private fun fixture(): ByteArray =
        javaClass.getResourceAsStream("/reconciliation/bench-statement-sep-2026.pdf")!!
            .use { it.readBytes() }

    @Test
    fun `the reader rebuilds rows from the column-major Arabic statement`() {
        val extraction = TextExtraction.extract(fixture(), "application/pdf", "bench-statement-sep-2026.pdf")
        println(
            "extraction: usable=${extraction.isUsable} pages=${extraction.pageCount} " +
                "tables=${extraction.tables.size} reason=${extraction.reason}"
        )
        val byColumns = PdfStatement.read(extraction)
        println(
            "column reader: rows=${byColumns.table?.rows?.size ?: 0} " +
                "breaks=${byColumns.table?.chainBreaks ?: -1} refusal=${byColumns.refusal}"
        )
        val byText = StatementTableBuilder.build(extraction)
        println(
            "page-text reader: rows=${byText.rows.size} " +
                "problems=${byText.problems.take(2).map { "${it.page}: ${it.reason}" }}"
        )
        // What the reader actually sees on the first page: the cells of the first few rows, so a
        // header that is not recognised can be looked at rather than guessed about.
        extraction.tables.firstOrNull()?.let { table ->
            for (row in 0 until minOf(4, table.rowCount)) {
                val cells = (0 until table.columnCount).map { column ->
                    table.cell(row, column)?.text.orEmpty()
                }
                println("page1 row $row: " + cells.joinToString(" | "))
            }
            println("page1 columns=${table.columnCount} rows=${table.rowCount}")
        }
        val rows = (byColumns.table?.rows?.size ?: 0) + byText.rows.size
        assertTrue(
            "the reader has to rebuild rows from this layout: column=${byColumns.refusal} " +
                "text=${byText.problems.firstOrNull()?.reason}",
            rows > 0
        )
    }
}
