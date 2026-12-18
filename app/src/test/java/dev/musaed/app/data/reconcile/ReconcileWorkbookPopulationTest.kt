package dev.musaed.app.data.reconcile

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The workbook the reconciliation tool writes has to carry the population, not only its summary.
 *
 * The chat copy of the report is capped at 200,000 characters because it is prose the model reads.
 * The workbook was built from that same capped text, and a 3,000-posting ledger does not fit in the
 * cap: everything after the summary block was dropped, so the file came out as one sheet of 33 rows
 * for a reconciliation of 1,500 and the population gate refused it - correctly, and for a reason
 * that had nothing to do with the reconciliation. This is that failure, on the two files that found
 * it: every sheet of the contract has to be there, with its rows.
 */
class ReconcileWorkbookPopulationTest {

    private fun fixture(name: String): ByteArray {
        val candidates = listOf(
            File("src/androidTest/assets/bench/$name"),
            File("app/src/androidTest/assets/bench/$name")
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("fixture $name not found from ${File(".").absolutePath}")
        return file.readBytes()
    }

    /** The rows of one sheet of the rendered workbook, header excluded. */
    private fun rowsOf(rendered: String, sheet: String): Int {
        val start = rendered.indexOf("## $sheet\n")
        if (start < 0) return -1
        val body = rendered.substring(start + sheet.length + 4)
        val end = body.indexOf("\n## ")
        val block = if (end < 0) body else body.substring(0, end)
        return block.trim().lines().count { it.isNotBlank() } - 1
    }

    @Test
    fun theWorkbookCarriesEverySheetAndEveryRow() {
        val outcome = ReconcileFiles.run(
            bankName = "bench-statement-sep-2026.xlsx",
            bankBytes = fixture("bench-statement-sep-2026.xlsx"),
            bankType = "xlsx",
            ledgerName = "bench-gl-2026.xlsx",
            ledgerBytes = fixture("bench-gl-2026.xlsx"),
            ledgerType = "xlsx",
            windowDays = 2
        )
        assertFalse("the reconciliation has to run: ${outcome.text.take(400)}", outcome.failed)
        assertTrue(
            "the workbook has to be rendered at all: ${outcome.workbook.take(200)}",
            outcome.workbook.contains("## التسوية البنكية")
        )

        assertEquals(
            "the ledger sheet has to carry all 3,000 postings, not a summary",
            3_000,
            rowsOf(outcome.workbook, "دفتر الأستاذ")
        )
        assertEquals(
            "the statement sheet has to carry all 1,500 rows",
            1_500,
            rowsOf(outcome.workbook, "كشف البنك")
        )
        assertTrue(
            "the daily sheet has to be there too",
            rowsOf(outcome.workbook, "المطابقة اليومية") > 0
        )

        // The three sheets the request names come first, and the four the skill's contract
        // describes stay behind them: nothing is removed to make room.
        assertEquals(
            "«المطابقة» carries one row per statement row",
            1_500,
            rowsOf(outcome.workbook, "المطابقة")
        )
        assertTrue(
            "«المطابقة» has a status column, so every row says whether it matched",
            outcome.workbook.contains("الحالة") && outcome.workbook.contains("غير مطابقة")
        )
        assertTrue("«ملخص» is there", rowsOf(outcome.workbook, "ملخص") > 5)
        assertEquals("«شهري» holds January to September", 9, rowsOf(outcome.workbook, "شهري"))
        assertTrue(
            "the request's three sheets come before the contract's four",
            outcome.workbook.indexOf("## المطابقة\n") < outcome.workbook.indexOf("## التسوية البنكية")
        )
        assertTrue(
            "the capped chat copy must stay capped, or the model is handed a file",
            outcome.text.length <= ReconcileReport.MAX_CHARS + 400
        )
    }
}
