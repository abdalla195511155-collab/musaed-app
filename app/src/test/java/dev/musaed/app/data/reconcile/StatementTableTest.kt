package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.ExtractionResult
import dev.musaed.app.data.extract.ExtractionStatus
import dev.musaed.app.data.extract.Block
import dev.musaed.app.data.extract.DocumentType
import dev.musaed.app.data.extract.TextExtraction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The statement side on the real September statement: 63 pages of Arabic, 600 transactions, the
 * table flattened to one value per line by the app's own PDF reader.
 *
 * The running balance is the proof that the rows are right: every row prints the balance after it,
 * so `balance - amount` has to equal the balance on the row below. If a row were rebuilt from the
 * wrong cells, or two rows were glued together, that chain would break.
 */
class StatementTableTest {

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/reconciliation/$name")!!.use { it.readBytes() }

    private fun realStatement(): StatementTable {
        val bytes = resource("statement-september-2026.pdf")
        val extraction = TextExtraction.extract(bytes, "application/pdf", "statement-september-2026.pdf")
        assertEquals(ExtractionStatus.OK, extraction.status)
        assertEquals(63, extraction.pageCount)
        return StatementTableBuilder.build(extraction)
    }

    @Test
    fun `the whole statement comes out as rows, and the running balance closes on every one`() {
        val table = realStatement()

        assertEquals(600, table.rows.size)
        assertEquals(0, table.problems.size)
        assertEquals(63, table.pageCount)
        assertEquals(
            "a row rebuilt from the wrong cells shows up as a break in the balance chain",
            0,
            table.chainBreaks
        )
        assertEquals("0000000000000000", table.account)
        assertEquals("2026-08-07", table.periodFrom)
        assertEquals("2026-09-30", table.periodTo)
    }

    @Test
    fun `the balances and the period totals match what the statement itself prints`() {
        val table = realStatement()

        // The fixture statement's own figures, from the generator that writes it.
        assertEquals(615612.42, table.closingBalance!!, 0.005)
        assertEquals(862145.98, table.openingBalance!!, 0.005)
        assertEquals(609437.85, table.inTotal, 0.005)
        assertEquals(855971.41, table.outTotal, 0.005)
        // Opening plus everything that moved has to land on the closing balance.
        assertEquals(table.closingBalance!!, table.openingBalance!! + table.net, 0.005)
    }

    @Test
    fun `a row keeps its own cells - date, channel, description, reference and amount`() {
        val table = realStatement()
        val first = table.rows.first()

        // The fixture prints its newest movement first, on page 2: page 1 carries the cover.
        assertEquals(2, first.page)
        assertEquals("2026-09-30", first.date)
        assertEquals("SALARY REF 274988950", first.description)
        assertEquals(1769.35, first.amount, 0.005)
        assertEquals(615612.42, first.balance, 0.005)
        // The channel and the time sit on their own lines in the fixture the way the bank prints
        // them, so a row rebuilt from the wrong cells would come back with one of them empty.
        assertTrue("the row carries the channel it came through", first.channel.isNotBlank())
        assertTrue("the row carries the time it was posted", first.time.isNotBlank())
        assertTrue("every row lands on a page of the statement", table.rows.all { it.page in 1..63 })
    }

    @Test
    fun `money in and money out are told apart by the sign the statement prints`() {
        val table = realStatement()
        // The fixture's movements run both ways. The sign the statement prints is the sign the
        // table has to keep: money out stays negative.
        assertTrue("the statement has money going out", table.rows.count { it.amount < 0 } > 100)
        assertTrue("and money coming in", table.rows.count { it.amount > 0 } > 100)
    }

    private fun page(text: String, number: Int = 1): ExtractionResult = ExtractionResult(
        type = DocumentType.PDF,
        status = ExtractionStatus.OK,
        text = text,
        blocks = listOf(Block.Page(number, text)),
        pageCount = 1
    )

    @Test
    fun `a row that prints a debit and a credit is settled by the running balance`() {
        // Two amount cells on a row: which is the debit and which is the credit is not visible in
        // flattened text, so the balance decides. 1000.00 - (250.00 - 0.00) = 750.00 on the row below.
        val text = listOf(
            "الفرع",
            "1000.00",
            "250.00",
            "0.00",
            "REF-1",
            "حوالة صادرة",
            "10:15",
            "1448-03-19",
            "02/09/2026",
            "الفرع",
            "750.00",
            "0.00",
            "REF-2",
            "رسوم",
            "10:16",
            "1448-03-19",
            "02/09/2026"
        ).joinToString("\n")

        val table = StatementTableBuilder.build(page(text))

        assertEquals(2, table.rows.size)
        assertEquals(250.00, table.rows[0].amount, 0.005)
        assertEquals(0, table.chainBreaks)
    }

    @Test
    fun `a block that is not a row is reported with the lines it came from, not dropped`() {
        val text = listOf(
            "كشف الحساب",
            "562000010006080234961",
            "التاريخ",
            "30/09/2026",
            "الفرع",
            "1000.00",
            "حوالة صادرة",
            "02/09/2026"
        ).joinToString("\n")

        val table = StatementTableBuilder.build(page(text))

        assertEquals(0, table.rows.size)
        assertEquals(1, table.problems.size)
        assertEquals(1, table.problems[0].page)
        assertTrue("the reason has to say what was wrong", table.problems[0].reason.isNotBlank())
        assertTrue(
            "the cells it could not read stay with the problem, so nothing is lost",
            table.problems[0].lines.any { it == "1000.00" }
        )
    }

    @Test
    fun `a page footer's phone number is furniture, not a transaction`() {
        val text = listOf(
            "الفرع",
            "1000.00",
            "250.00",
            "REF-1",
            "حوالة صادرة",
            "10:15",
            "1448-03-19",
            "02/09/2026",
            "almubasher.com.sa",
            "920 004 550",
            "1"
        ).joinToString("\n")

        val table = StatementTableBuilder.build(page(text))

        assertEquals(1, table.rows.size)
        assertEquals(0, table.problems.size)
        assertNotNull(table.closingBalance)
    }
}
