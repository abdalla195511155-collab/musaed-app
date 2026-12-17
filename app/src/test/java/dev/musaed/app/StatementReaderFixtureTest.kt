package dev.musaed.app

import dev.musaed.app.data.extract.TextExtraction
import dev.musaed.app.data.reconcile.PdfStatement
import dev.musaed.app.data.reconcile.StatementTableBuilder
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The statement reader, on a real PDF rather than a hand-built table.
 *
 * The last reader fix was tested against a table the test made itself, and every real file still
 * refused: a test built from a hand-made table proves the parser, not the reader. This one runs the
 * app's own extractor over the benchmark fixture and states the numbers, so a claim about the
 * reader is a row count rather than the word "fixed".
 *
 * The fixture is the same file the benchmark uses: a 63-page statement whose cells are drawn one
 * per text run, with the header CHANNEL BALANCE AMOUNT DESCRIPTION TIME HIJRI DATE and the
 * Gregorian date last.
 */
class StatementReaderFixtureTest {

    private fun fixture(name: String): ByteArray =
        javaClass.getResourceAsStream("/reconciliation/$name")!!.use { it.readBytes() }

    @Test
    fun `the reader rebuilds rows from the real statement fixture`() {
        val bytes = fixture("statement-september-2026.pdf")
        val extraction = TextExtraction.extract(bytes, "application/pdf", "statement-september-2026.pdf")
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

        val rows = (byColumns.table?.rows?.size ?: 0) + byText.rows.size
        assertTrue(
            "the reader has to rebuild rows from a real statement PDF: " +
                "column reader said ${byColumns.refusal}, page-text reader said " +
                "${byText.problems.firstOrNull()?.reason}",
            rows > 0
        )
    }
}
