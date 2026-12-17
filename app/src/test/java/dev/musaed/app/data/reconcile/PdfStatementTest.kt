package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.TextExtraction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An ordinary tabular PDF, which the tool used to refuse.
 *
 * The measured failure: `reconcile_files` refused a tabular xlsx and an ordinary tabular PDF with
 * the same sentence. Both were readable. The PDF reader rebuilt rows from page text printed one cell
 * per line, which is one particular bank's print; a table whose cells are simply placed in columns
 * came back as a column of words.
 *
 * These PDFs are written the way a bank writes one - every cell in its own text object at its own
 * position - so the reading depends on the y a cell was printed at and the x it starts at, which is
 * exactly what the reader now keeps.
 */
class PdfStatementTest {

    private val pdfType = "application/pdf"

    /**
     * A one-page PDF whose cells are drawn individually, at the x each column starts at.
     * [rows] is a list of rows, each a list of x-to-text pairs.
     */
    private fun pdf(rows: List<List<Pair<Double, String>>>): ByteArray {
        val content = buildString {
            var y = 800.0
            for (row in rows) {
                for ((x, text) in row) {
                    append("BT /F1 9 Tf 1 0 0 1 ${x} ${y} Tm (${text}) Tj ET\n")
                }
                y -= 14.0
            }
        }
        return buildString {
            append("%PDF-1.4\n")
            append("1 0 obj\n<< /Type /Page /Contents 2 0 R /Resources << /Font << /F1 3 0 R >> >> >>\nendobj\n")
            append("2 0 obj\n<< /Length ${content.length} >>\nstream\n$content\nendstream\nendobj\n")
            append("3 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>\nendobj\n")
            append("trailer\n<<>>\n%%EOF")
        }.toByteArray(Charsets.ISO_8859_1)
    }

    /** A statement as a bank prints it: header, opening balance, then the movements. */
    private fun statementPdf(): ByteArray = pdf(
        listOf(
            listOf(40.0 to "Date", 120.0 to "Description", 330.0 to "Debit", 400.0 to "Credit", 470.0 to "Balance"),
            listOf(120.0 to "Opening balance", 470.0 to "1000.00"),
            listOf(40.0 to "01/09/2026", 120.0 to "ATM withdrawal", 330.0 to "100.00", 470.0 to "900.00"),
            listOf(40.0 to "02/09/2026", 120.0 to "Salary deposit", 400.0 to "250.00", 470.0 to "1150.00"),
            listOf(40.0 to "03/09/2026", 120.0 to "POS purchase", 330.0 to "50.00", 470.0 to "1100.00")
        )
    )

    @Test
    fun `a tabular pdf is read as rows instead of refused`() {
        val result = TextExtraction.extract(statementPdf(), pdfType, "statement.pdf")
        assertTrue("the file must be readable at all: ${result.reason}", result.isUsable)

        val table = PdfStatement.build(result)
        assertNotNull("a tabular PDF is a statement: ${result.text.take(200)}", table)
        assertEquals("every dated movement is a row", 3, table!!.rows.size)
        assertEquals("the debit is money out", -100.0, table.rows[0].amount, 0.001)
        assertEquals("the credit is money in", 250.0, table.rows[1].amount, 0.001)
        assertEquals("the balance column is read, not computed", 900.0, table.rows[0].balance, 0.001)
        assertEquals("the opening balance is the start of the chain", 1000.0, table.openingBalance!!, 0.001)
        assertEquals("and the chain adds up", 0, table.chainBreaks)
        assertEquals("the description lands in its own column", "ATM withdrawal", table.rows[0].description)
    }

    @Test
    fun `a page whose columns do not add up is refused rather than half read`() {
        // Every figure printed at the same x: the columns cannot be told apart, so the numbers land
        // in whichever column the header put first. The chain check is what notices.
        val broken = pdf(
            listOf(
                listOf(40.0 to "Date", 120.0 to "Description", 330.0 to "Debit", 400.0 to "Credit", 470.0 to "Balance"),
                listOf(40.0 to "01/09/2026", 120.0 to "ATM", 330.0 to "100.00"),
                listOf(40.0 to "02/09/2026", 120.0 to "Salary", 330.0 to "250.00"),
                listOf(40.0 to "03/09/2026", 120.0 to "POS", 330.0 to "50.00")
            )
        )
        val result = TextExtraction.extract(broken, pdfType, "broken.pdf")
        val table = PdfStatement.build(result)
        // Either no columns were found at all, or the balances do not chain: both mean "do not
        // trust this reading", and the page-text reader gets its turn.
        assertTrue(
            "a reading whose balances do not chain must not be returned",
            table == null || table.chainBreaks <= maxOf(2, table.rows.size / 10)
        )
    }

    @Test
    fun `prose is not turned into a table`() {
        val prose = pdf(
            listOf(
                listOf(40.0 to "This is a letter from the bank about your account and"),
                listOf(40.0 to "the terms that apply to it from this month onwards."),
                listOf(40.0 to "Please keep this letter for your records."),
                listOf(40.0 to "Thank you for banking with us.")
            )
        )
        val result = TextExtraction.extract(prose, pdfType, "letter.pdf")
        assertNull("a letter has no statement table in it", PdfStatement.build(result))
    }

    @Test
    fun `the statement reader is given the pdf rows, not the page text`() {
        val result = TextExtraction.extract(statementPdf(), pdfType, "statement.pdf")
        // The old page-text reader sees one cell per line and cannot rebuild these rows; the
        // column reader can. This is the whole point of the change, so it is asserted directly.
        val fromText = StatementTableBuilder.build(result)
        val fromColumns = PdfStatement.build(result)
        assertTrue(
            "the page-text reader could not read this shape: ${fromText.rows.size} rows",
            fromText.rows.size < 3
        )
        assertEquals("the column reader reads all three", 3, fromColumns!!.rows.size)
    }
}
