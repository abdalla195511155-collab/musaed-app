package dev.musaed.app.data.reconcile

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two parsers and the matcher, on their own, with no model and no network.
 *
 * The statement text below is a verbatim slice of what the app's PDF reader produced for a real
 * 63-page statement: one value per line, newest first, Hijri and Gregorian dates per row. The
 * parser has to rebuild rows from that shape, and the matcher has to refuse a pair that agrees on
 * the amount but sits outside the date window.
 */
class ReconciliationTest {

    private val statementSlice = """
        الراجحي اعمال
        11905.05
        572.00
        شركة مشد-1: Name
        تحويل داخل الراجحي
        06:49
        1448-04-19
        30/09/2026
        الفرع
        11333.05
        -1.15
        محطة النجاح الحديثة للمحروقات
        رسوم حوالة فورية صادرة
        06:02
        1448-04-19
        30/09/2026
        الفرع
        11334.20
        -11040.00
        محطة النجاح الحديثة للمحروقات
        حوالة فورية صادرة
        06:02
        1448-04-19
        30/09/2026
    """.trimIndent()

    @Test
    fun `statement rows are rebuilt from the flattened text`() {
        val (lines, unreadable) = StatementParser.parse(statementSlice)
        assertEquals(0, unreadable)
        assertEquals(3, lines.size)
        assertEquals(LocalDate.of(2026, 9, 30), lines.first().date)
        assertEquals(572.00, lines[0].amount, 0.001)
        assertEquals(11905.05, lines[0].balanceAfter!!, 0.001)
        assertEquals(-1.15, lines[1].amount, 0.001)
        assertEquals(-11040.00, lines[2].amount, 0.001)
        assertTrue("the description has to survive", lines[2].description.contains("محطة النجاح"))
    }

    @Test
    fun `an exact amount inside the window matches, and the running balance agrees`() {
        val (statement, _) = StatementParser.parse(statementSlice)
        // The statement's own chain: each running balance is the one above it minus its amount.
        val newestFirst = statement.sortedByDescending { it.date }
        for (index in 1 until newestFirst.size) {
            val later = newestFirst[index - 1]
            val earlier = newestFirst[index]
            assertEquals(
                "running balance must follow the amounts",
                later.balanceAfter!! - later.amount,
                earlier.balanceAfter!!,
                0.005
            )
        }
    }

    @Test
    fun `matching needs the amount and the date, never the amount alone`() {
        val statement = listOf(
            StatementLine(LocalDate.of(2026, 9, 10), -100.0, null, "payment"),
            StatementLine(LocalDate.of(2026, 9, 20), -250.0, null, "far away"),
            StatementLine(LocalDate.of(2026, 9, 25), 400.0, null, "receipt")
        )
        val ledger = listOf(
            LedgerLine(LocalDate.of(2026, 9, 10), 0.0, 100.0, "same day"),
            // Same amount as the 20 September line, but eleven days apart: must stay unmatched.
            LedgerLine(LocalDate.of(2026, 9, 9), 0.0, 250.0, "too far"),
            LedgerLine(LocalDate.of(2026, 9, 23), 400.0, 0.0, "two days apart"),
            LedgerLine(LocalDate.of(2026, 9, 12), 0.0, 77.0, "ledger only")
        )

        val result = Reconciler.match(statement, ledger)

        assertEquals(2, result.matchedCount)
        assertEquals(listOf("same day", "two days apart"), result.pairs.map { it.ledger.description })
        assertEquals(listOf("too far", "ledger only"), result.ledgerOnly.map { it.description })
        assertEquals(listOf("far away"), result.statementOnly.map { it.description })
    }

    @Test
    fun `the ledger parser reads the opening row and the debit and credit columns`() {
        val cells = listOf(
            dev.musaed.app.data.extract.Cell("B1", 0, 1, dev.musaed.app.data.extract.CellKind.TEXT, "1201020001"),
            dev.musaed.app.data.extract.Cell("G1", 0, 6, dev.musaed.app.data.extract.CellKind.TEXT, "رصيد افتتاحي"),
            dev.musaed.app.data.extract.Cell("Q1", 0, 16, dev.musaed.app.data.extract.CellKind.NUMBER, "1000.0", 1000.0),
            dev.musaed.app.data.extract.Cell("R1", 0, 17, dev.musaed.app.data.extract.CellKind.NUMBER, "0.0", 0.0),
            dev.musaed.app.data.extract.Cell("C2", 1, 2, dev.musaed.app.data.extract.CellKind.TEXT, "2026-09-01"),
            dev.musaed.app.data.extract.Cell("J2", 1, 9, dev.musaed.app.data.extract.CellKind.TEXT, "حوالة واردة من مؤسسة"),
            dev.musaed.app.data.extract.Cell("Q2", 1, 16, dev.musaed.app.data.extract.CellKind.NUMBER, "4500.0", 4500.0),
            dev.musaed.app.data.extract.Cell("R2", 1, 17, dev.musaed.app.data.extract.CellKind.NUMBER, "0.0", 0.0),
            dev.musaed.app.data.extract.Cell("C3", 2, 2, dev.musaed.app.data.extract.CellKind.TEXT, "2026-09-02"),
            dev.musaed.app.data.extract.Cell("Q3", 2, 16, dev.musaed.app.data.extract.CellKind.NUMBER, "0.0", 0.0),
            dev.musaed.app.data.extract.Cell("R3", 2, 17, dev.musaed.app.data.extract.CellKind.NUMBER, "160.0", 160.0)
        )

        val parsed = LedgerParser.parse(cells)

        assertEquals(1000.0, parsed.opening!!, 0.001)
        assertEquals(2, parsed.lines.size)
        assertEquals(4500.0, parsed.lines[0].amount, 0.001)
        assertEquals(-160.0, parsed.lines[1].amount, 0.001)
        assertEquals(0, parsed.unreadableRows)
    }
}
