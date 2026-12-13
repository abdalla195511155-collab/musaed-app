package dev.musaed.app.data.reconcile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The table the chat draws under a reconciliation answer.
 *
 * The numbers here are the ones in the design frames: four statement rows, two credits and two
 * debits, with a totals row that adds up exactly what is above it. The preview is built from
 * statement rows, so it is tested without a ledger or a workbook.
 */
class ReconcilePreviewTest {

    private fun row(index: Int, date: String, description: String, amount: Double) = StatementRow(
        index = index,
        page = 1,
        date = date,
        time = "12:30",
        channel = "BRANCH",
        description = description,
        reference = "",
        amount = amount,
        balance = 0.0
    )

    private fun frames() = listOf(
        row(4, "2026-01-02", "إيداع عميل — فاتورة 118", 18_400.00),
        row(3, "2026-01-03", "سداد مورد — نور للتوريدات", -7_250.00),
        row(2, "2026-01-04", "عمولة تحويل بنكي", -96.50),
        row(1, "2026-01-05", "إيداع عميل — فاتورة 121", 12_930.00)
    )

    @Test
    fun `the table is the first rows of the month, oldest first`() {
        val preview = ReconcilePreview.of(frames())

        assertEquals("أول 4 عمليات", preview.label)
        assertEquals(4, preview.rows.size)
        assertEquals(listOf("02/01", "03/01", "04/01", "05/01"), preview.rows.map { it.date })
        assertEquals("إيداع عميل — فاتورة 118", preview.rows.first().description)
    }

    @Test
    fun `a debit prints in its own column and a dash in the other`() {
        val preview = ReconcilePreview.of(frames())

        // Money in is a credit, money out is a debit: the same side the statement prints.
        assertEquals("—", preview.rows[0].debit)
        assertEquals("18,400.00", preview.rows[0].credit)
        assertEquals("7,250.00", preview.rows[1].debit)
        assertEquals("—", preview.rows[1].credit)
        assertEquals("96.50", preview.rows[2].debit)
        assertEquals("—", preview.rows[2].credit)
    }

    @Test
    fun `the totals row adds up exactly the rows above it`() {
        val preview = ReconcilePreview.of(frames())

        assertEquals("7,346.50", preview.debitTotal)
        assertEquals("31,330.00", preview.creditTotal)
    }

    @Test
    fun `only the first four rows are shown, and the totals are of those rows`() {
        val many = (1..30).map { row(it, "2026-01-%02d".format(it % 28 + 1), "صف $it", 10.0) }

        val preview = ReconcilePreview.of(many)

        assertEquals(4, preview.rows.size)
        assertEquals("أول 4 عمليات", preview.label)
        assertEquals("40.00", preview.creditTotal)
        assertTrue("the caption says the file has the rest", preview.caption.contains("الملف الكامل"))
    }

    @Test
    fun `the preview survives being stored on the message`() {
        val preview = ReconcilePreview.of(frames())

        val restored = ReconcilePreview.decode(preview.encode())

        assertNotNull(restored)
        assertEquals(preview, restored)
    }

    @Test
    fun `a message with no preview, or a damaged one, draws nothing`() {
        assertNull(ReconcilePreview.decode(""))
        assertNull(ReconcilePreview.decode("{not json"))
    }

    @Test
    fun `a statement with no rows is not a table`() {
        val preview = ReconcilePreview.of(emptyList())

        assertTrue(preview.rows.isEmpty())
        assertEquals("", preview.label)
    }

    @Test
    fun `money and dates are printed the way the statement prints them`() {
        assertEquals("18,400.00", ReconcilePreview.money(18400.0))
        assertEquals("96.50", ReconcilePreview.money(96.5))
        assertEquals("0.00", ReconcilePreview.money(-0.001))
        assertEquals("02/01", ReconcilePreview.day("2026-01-02"))
        assertEquals("not a date", ReconcilePreview.day("not a date"))
    }
}
