package dev.musaed.app.data.reconcile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * «المطابقة اليومية» is the September reconciliation day by day, and the review rows beside it are
 * September's too.
 *
 * The measured defect: the sheet carried 273 rows of days from January to September beside a
 * one-month statement, and its running total was the nine-month figure. The review rows on
 * «التسوية البنكية» printed the whole file's unmatched postings for the same reason - 74 where the
 * statement's own period held 37.
 */
class DailyPeriodTest {

    private fun statement(vararg rows: Pair<String, Double>) = StatementTable(
        rows = rows.mapIndexed { i, (date, amount) ->
            StatementRow(i + 1, 1, date, "", "", "حركة $i", "", amount, 0.0)
        },
        problems = emptyList(),
        pageCount = 1,
        headerLinesDropped = 0,
        account = null,
        periodFrom = rows.minOf { it.first },
        periodTo = rows.maxOf { it.first },
        chainBreaks = 0,
        openingBalance = null,
        closingBalance = null
    )

    private fun ledger(vararg rows: Pair<String, Double>) = LedgerTable(
        rows = rows.mapIndexed { i, (date, signed) ->
            LedgerRow(
                index = i + 1,
                sheetRow = i + 2,
                date = date,
                description = "قيد $i",
                debit = if (signed > 0) signed else 0.0,
                credit = if (signed < 0) -signed else 0.0
            )
        },
        layout = null,
        opening = null,
        closing = null,
        problems = emptyList()
    )

    @Test
    fun `the daily sheet holds the statement's period and nothing else`() {
        val st = statement("2026-09-10" to 100.0, "2026-09-20" to -40.0)
        val lg = ledger(
            "2026-03-01" to 500.0,    // a day outside the period, with movement of its own
            "2026-09-10" to 100.0,
            "2026-09-20" to -40.0
        )
        val result = Reconciler.match(st, lg, windowDays = 2)
        val text = ReconcileReport.text("statement.pdf", st, "gl.xlsx", lg, result)
        val daily = text.substringAfter("## المطابقة اليومية").substringBefore("\n## ")

        assertTrue("the heading names the window: $daily",
            daily.contains("2026-09-10") && daily.contains("2026-09-20"))
        assertTrue("no March day is on the sheet: $daily", !daily.contains("2026-03-01"))
        val dayRows = daily.lines().drop(3).filter { it.startsWith("2026-") }
        assertEquals("two days moved inside the period", 2, dayRows.size)
        assertTrue("and every one of them is inside it",
            dayRows.all { it.substring(0, 10) >= "2026-09-10" && it.substring(0, 10) <= "2026-09-20" })
    }

    @Test
    fun `the review rows count the period's postings, not the whole file's`() {
        // Two statement rows, so the period is a month and a posting dated later in it is inside
        // it. With a single statement row the period is that one day, and the fixture would be
        // testing the opposite of what it says.
        val st = statement("2026-09-10" to 100.0, "2026-09-30" to -40.0)
        val lg = ledger("2026-03-01" to 500.0, "2026-09-10" to 100.0, "2026-09-25" to -7.0)
        val result = Reconciler.match(st, lg, windowDays = 2)
        val text = ReconcileReport.text("statement.pdf", st, "gl.xlsx", lg, result)
        val sheet = text.substringAfter("## التسوية البنكية").substringBefore("\n## ")

        assertTrue("the row is labelled with its window: $sheet",
            sheet.contains("قيود بالدفتر بلا حركة بالكشف (داخل فترة الكشف),1"))
        assertTrue("and it says where the whole-file count lives",
            sheet.contains("القسم السنوي"))
        assertEquals("the file itself holds two unmatched postings", 2, result.ledgerOnly.size)
    }
}
