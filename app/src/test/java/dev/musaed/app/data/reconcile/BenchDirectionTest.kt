package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.TextExtraction
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two files the closing batch uses, reconciled against each other.
 *
 * This is the defect the batch found, on the files that found it. A statement prints a debit when
 * money leaves the account; a ledger's bank account is debited when money arrives. The old matcher
 * compared the two raw numbers, so every real pair sat on the opposite side and the run reported
 * `matched: 0 pair(s)` on two files that share 1,200 rows.
 *
 * The numbers here were counted outside the app, from the workbooks themselves: 1,500 statement
 * rows, 3,000 ledger postings, and 1,200 statement rows that have a posting of the same amount
 * within two days - 566 of them statement credit to ledger credit and 634 statement debit to
 * ledger debit, with no pair on the other side. So this file pair prints the money the same way on
 * both sides, and the reconciliation has to say so and match them.
 */
class BenchDirectionTest {

    private fun fixture(name: String): ByteArray {
        val candidates = listOf(
            File("src/androidTest/assets/bench/$name"),
            File("app/src/androidTest/assets/bench/$name")
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("fixture $name not found from ${File(".").absolutePath}")
        return file.readBytes()
    }

    private fun extraction(name: String) =
        TextExtraction.extract(fixture(name), "xlsx", name)

    @Test
    fun theTwoBenchFilesMatchOnEveryRowTheyShare() {
        val statement = SpreadsheetStatement.build(extraction("bench-statement-sep-2026.xlsx"))
            ?: error("the statement fixture has to read as a statement")
        val ledger = LedgerTableBuilder.build(extraction("bench-gl-2026.xlsx"))

        assertEquals("the statement fixture holds 1,500 rows", 1_500, statement.rows.size)
        assertEquals("the ledger fixture holds 3,000 postings", 3_000, ledger.rows.size)
        assertEquals(
            "the statement's own running balance closes on every row",
            0,
            statement.chainBreaks
        )

        val result = Reconciler.match(statement, ledger, 2)

        assertEquals(
            "every row the two files share has to be a pair: matched=${result.pairs.size}, " +
                "convention=${result.ledgerConvention}, evidence=${result.conventionEvidence}",
            1_200,
            result.pairs.size
        )
        val creditToCredit = result.pairs.count { it.bank.amount > 0 && it.ledger.credit > 0 }
        val debitToDebit = result.pairs.count { it.bank.amount < 0 && it.ledger.debit > 0 }
        assertEquals("566 statement credit rows pair a ledger credit", 566, creditToCredit)
        assertEquals("634 statement debit rows pair a ledger debit", 634, debitToDebit)
        assertEquals(
            "this file pair prints money in on the ledger's credit column",
            LedgerConvention.CREDITS_MONEY_IN,
            result.ledgerConvention
        )
        assertTrue(
            "the evidence is reported in words: ${result.conventionEvidence}",
            result.conventionEvidence.contains("1,200") || result.conventionEvidence.contains("1200")
        )
    }
}
