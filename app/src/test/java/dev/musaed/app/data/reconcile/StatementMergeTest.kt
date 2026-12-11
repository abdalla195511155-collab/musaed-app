package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.ExtractionStatus
import dev.musaed.app.data.extract.TextExtraction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two real statements of the same account, merged into one month.
 *
 * The bank printed September in two documents: 63 pages covering 01-30 September and 64 pages
 * covering 30 August to 27 September. Each one stops at 600 movements, so each is missing part of
 * the month, and each repeats most of what the other printed. Neither is the month, and putting them
 * side by side double counts the overlap.
 *
 * The proof that the merge is real is the running balance: every row prints the balance after it, so
 * after the join the chain still has to close on every row. A concatenation would break it at the
 * seam. The deposit total is the second proof: it is the number the bank itself prints, and it can
 * only come out right if each movement is counted once.
 */
class StatementMergeTest {

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/reconciliation/$name")!!.use { it.readBytes() }

    private fun table(name: String): StatementTable {
        val extraction = TextExtraction.extract(resource(name), "application/pdf", name)
        assertEquals(ExtractionStatus.OK, extraction.status)
        return StatementTableBuilder.build(extraction)
    }

    @Test
    fun `the two statements of September merge into one month with the balance chain intact`() {
        val first = table("statement-september-2026.pdf")
        val second = table("statement-august-september-2026.pdf")

        // Each document on its own is short of the month: this is why a merge is needed at all.
        assertEquals(600, first.rows.size)
        assertTrue("the second document has to carry rows of its own", second.rows.size > 0)

        val merged = StatementMerge.merge(listOf(first, second))
        val report = merged.report

        assertEquals(2, report.documents)
        assertTrue("both documents print the same account", report.sameAccount)
        assertEquals("rows read from the two documents", first.rows.size + second.rows.size, report.rowsRead)
        assertEquals(
            "every row the merge kept is a movement of the month",
            report.rowsRead - report.repeatsDropped,
            report.rows
        )

        // The join is proven on the balance, not asserted: no row's balance fails to follow the row
        // above it, which is what a concatenation would break at the seam.
        assertEquals("a break here means the merge put a row in the wrong place", 0, merged.table.chainBreaks)

        // Each document stops at 600 movements, so neither is the month and the union is the only
        // complete count. These numbers are what the merge measured on the two files, not the 640
        // and 3,202,412.80 an earlier run reported: that run merged a truncated table, and its row
        // count, its deposit total and its match count all came from the short side.
        assertEquals("531 movements print in both documents, so 1200 rows read leave 669", 531, report.repeatsDropped)
        assertEquals("the month's movements, counted once each", 669, merged.table.rows.size)
        assertEquals(233_026.38, merged.table.openingBalance!!, 0.005)
        assertEquals(
            "deposits over the whole merged period, which starts on 30 August: the ledger's " +
                "September-only receipts of 3,202,412.80 are not this number and were never going to be",
            3_749_614.40,
            merged.table.inTotal,
            0.005
        )
        assertEquals(11_905.05, merged.table.closingBalance!!, 0.005)
        assertEquals("2026-08-30", merged.table.periodFrom)
        assertEquals("2026-09-30", merged.table.periodTo)
    }

    @Test
    fun `the merged month reconciles against the ledger, and the difference is the 0_38 Claude found`() {
        val outcome = ReconcileFiles.run(
            banks = listOf(
                ReconcileFiles.BankFile(
                    "statement-september-2026.pdf",
                    resource("statement-september-2026.pdf"),
                    "application/pdf"
                ),
                ReconcileFiles.BankFile(
                    "statement-august-september-2026.pdf",
                    resource("statement-august-september-2026.pdf"),
                    "application/pdf"
                )
            ),
            ledgerName = "gl-september-2026.xlsx",
            ledgerBytes = resource("gl-september-2026.xlsx"),
            ledgerType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            windowDays = 3
        )

        assertTrue(outcome.text, !outcome.failed)
        val text = outcome.text
        assertTrue(text, text.contains("joined from 2 documents"))
        assertTrue(text, text.contains("669 movements"))
        assertTrue(text, text.contains("531 repeated row(s) dropped"))
        assertTrue(text, text.contains("running balance closes on every row"))
        assertTrue(text, text.contains("closing difference: 11905.05 - 11905.43 = -0.38"))
        assertTrue(text, text.contains("ledger: 314 posting(s)"))

        // The one number Claude's run and this one are expected to agree on is how many rows pair
        // one to one. It is asserted, not printed, so a difference fails here with the whole report
        // in the message rather than being read past.
        val matched = Regex("matched: (\\d+) pair").find(text)?.groupValues?.get(1)?.toIntOrNull()
        assertEquals(text, 273, matched)
    }
}
