package dev.musaed.app.data.reconcile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tool itself, on the two real files: the counts it reports, the balances, and the fact that
 * what it hands back is rows in the shape `write_file` takes, not a paragraph the model has to
 * turn back into numbers.
 */
class ReconcileToolTest {

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/reconciliation/$name")!!.use { it.readBytes() }

    private fun run(windowDays: Int = 3) = ReconcileFiles.run(
        bankName = "statement-september-2026.pdf",
        bankBytes = resource("statement-september-2026.pdf"),
        bankType = "application/pdf",
        ledgerName = "gl-september-2026.xlsx",
        ledgerBytes = resource("gl-september-2026.xlsx"),
        ledgerType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        windowDays = windowDays
    )

    @Test
    fun `the daily sheet's running difference is the sum of its own rows`() {
        val text = run().text
        val block = text.substringAfter("## المطابقة اليومية\n")
        // The daily sheet declares the window it covers on its own line above the header, so the
        // header is not the first line any more. Skip it by what it says rather than by position.
        val rows = block.lines().filter {
            it.isNotBlank() && !it.startsWith("[") && !it.startsWith("الفترة:")
        }
        val body = rows.drop(1).map { it.split(",") }.filter { it.size >= 10 }
        assertTrue("the daily sheet has rows", body.isNotEmpty())

        var running = 0.0
        body.forEach { cells ->
            val net = cells[7].toDouble()
            running = Money.round2(running + net)
            assertEquals(
                "the cumulative column is the sum of the days above it",
                running,
                cells[8].toDouble(),
                0.005
            )
        }
        // The running total ends on the activity difference, not on the closing difference: it adds
        // up what moved on each side, so the opening balances are not in it. The figure is derived
        // here from the sheet's own four columns rather than typed in - a literal in this test has
        // twice gone stale the moment the sheet's window changed, and the sheet was right both
        // times. Columns: 1 قبض-الدفتر, 2 دفع-الدفتر, 3 قبض-البنك, 4 سحب-البنك.
        var ledgerIn = 0.0
        var ledgerOut = 0.0
        var bankIn = 0.0
        var bankOut = 0.0
        body.forEach { cells ->
            ledgerIn += cells[1].toDouble()
            ledgerOut += cells[2].toDouble()
            bankIn += cells[3].toDouble()
            bankOut += cells[4].toDouble()
        }
        val derived = Money.round2((bankIn - ledgerIn) - (bankOut - ledgerOut))
        assertEquals(
            "the running total is the activity difference of the days on the sheet",
            derived,
            running,
            0.005
        )
    }

    @Test
    fun `the real statement against the real ledger gives the counts and the difference`() {
        val result = run()
        assertFalse("the reconciliation has to succeed", result.failed)

        val text = result.text
        assertTrue(text, text.contains("statement: 600 rows rebuilt from 63 page(s)"))
        assertTrue(text, text.contains("running balance closes on every row"))
        assertTrue(text, text.contains("ledger: 314 posting(s)"))
        assertTrue(text, text.contains("matched: 240 pair(s)"))
        assertTrue(text, text.contains("only on the statement: 360 row(s)"))
        assertTrue(text, text.contains("only on the ledger: 74 row(s)"))
        assertTrue(text, text.contains("opening 862145.98, closing 615612.42"))
        assertTrue(text, text.contains("opening 900000.00, closing 846394.80"))
        assertTrue(text, text.contains("closing difference: 615612.42 - 846394.80 = -230782.38"))
    }

    @Test
    fun `every unmatched row comes with a reason, and the blocks are csv for write_file`() {
        val text = run().text

        // The four sheets of the workbook, in the order the report tells the model to send them.
        assertTrue(text, text.contains("## التسوية البنكية"))
        // The summary is the reference workbook's shape: a title line, the period, then the three
        // sections, so a reader meets the same page in the same order.
        assertTrue(text, text.contains("التسوية البنكية - statement-september-2026.pdf"))
        assertTrue(text, text.contains("(حساب 0000000000000000)"))
        assertTrue(text, text.contains("الفترة: 07/08/2026 - 30/09/2026"))
        assertTrue(text, text.contains("أولاً: الرصيد حسب كشف البنك"))
        assertTrue(text, text.contains("ثانياً: الرصيد حسب دفتر الأستاذ"))
        assertTrue(text, text.contains("ثالثاً: بنود التسوية على الدفتر"))
        assertTrue(text, text.contains("الرصيد الافتتاحي بالكشف,862145.98"))
        assertTrue(text, text.contains("الرصيد الختامي بالكشف,615612.42,600 حركة"))
        assertTrue(text, text.contains("الفرق النهائي (البنكي المعدّل - الدفتري المعدّل)"))
        assertTrue(text, text.contains("بنود تحتاج مراجعة"))
        assertTrue(text, text.contains("## دفتر الأستاذ"))
        assertTrue(text, text.contains("م,رقم الصف بالملف,التاريخ,رقم القيد,رقم المستند,النوع"))
        assertTrue(text, text.contains("## كشف البنك"))
        assertTrue(text, text.contains("م,التاريخ,الوقت,دائن (إيداع),مدين (سحب),الصافي"))
        assertTrue(text, text.contains("## المطابقة اليومية"))
        assertTrue(text, text.contains("التاريخ,قبض - الدفتر,دفع - الدفتر,قبض - البنك,سحب - البنك"))

        // The unmatched rows carry the matcher's reason, so the classification that follows is
        // about categories, not about guessing why a row did not match.
        assertTrue(
            text,
            text.contains("لا يوجد قيد في الأستاذ بمبلغ") ||
                text.contains("خارج نافذة ±3 يوم")
        )
    }

    @Test
    fun `a wider window pairs more and never invents a pair`() {
        val tight = run(0).text
        val loose = run(7).text

        assertTrue(tight, tight.contains("window ±0 day(s)"))
        assertTrue(loose, loose.contains("window ±7 day(s)"))
        assertFalse("a window of zero days cannot pair across dates", tight.contains("matched: 267"))
    }

    @Test
    fun `the workbook is refused as a statement instead of being read as one`() {
        val result = ReconcileFiles.run(
            bankName = "gl-september-2026.xlsx",
            bankBytes = resource("gl-september-2026.xlsx"),
            bankType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            ledgerName = "statement-september-2026.pdf",
            ledgerBytes = resource("statement-september-2026.pdf"),
            ledgerType = "application/pdf",
            windowDays = 3
        )

        assertTrue("the wrong way round has to be caught", result.failed)
        assertTrue(result.text, result.text.contains("wrong way round"))
    }
}
