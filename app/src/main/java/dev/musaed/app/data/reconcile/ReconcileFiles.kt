package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.TextExtraction

/**
 * Two files in, one reconciliation out: the whole of `reconcile_files` that is arithmetic.
 *
 * It is kept free of Android types on purpose, so the code the app runs is the code the tests run
 * on a plain JVM, and so a bug in the reading or the matching cannot hide behind a screen.
 */
object ReconcileFiles {

    /** A month of a busy account is a few thousand rows; this is far above any real month. */
    const val MAX_ROWS = 20_000

    /** A window of 0 is same-day only; more than a month is not a reconciliation any more. */
    const val MAX_WINDOW_DAYS = 31

    /** What the run produced: the text to hand back, and whether it is a refusal. */
    data class Outcome(val text: String, val failed: Boolean)

    fun run(
        bankName: String,
        bankBytes: ByteArray,
        bankType: String?,
        ledgerName: String,
        ledgerBytes: ByteArray,
        ledgerType: String?,
        windowDays: Int
    ): Outcome {
        val window = windowDays.coerceIn(0, MAX_WINDOW_DAYS)

        val statementExtraction = TextExtraction.extract(bankBytes, bankType, bankName)
        if (!statementExtraction.isUsable) {
            return Outcome(
                "The statement \"$bankName\" could not be read: " +
                    (statementExtraction.reason ?: "nothing came out of it") + ".",
                true
            )
        }
        val ledgerExtraction = TextExtraction.extract(ledgerBytes, ledgerType, ledgerName)
        if (!ledgerExtraction.isUsable) {
            return Outcome(
                "The ledger \"$ledgerName\" could not be read: " +
                    (ledgerExtraction.reason ?: "nothing came out of it") + ".",
                true
            )
        }

        val statement = StatementTableBuilder.build(statementExtraction)
        val ledger = LedgerTableBuilder.build(ledgerExtraction)

        if (statement.rows.isEmpty()) {
            return Outcome(
                "No transaction rows could be rebuilt from \"$bankName\", so there is nothing to " +
                    "match. " + (statement.problems.firstOrNull()?.let {
                        "The first thing the reader hit was on page ${it.page}: ${it.reason}."
                    } ?: "Its text does not look like a statement table.") +
                    " If the two files are the wrong way round, call again with them swapped.",
                true
            )
        }
        if (ledger.rows.isEmpty()) {
            return Outcome(
                "No postings could be read from \"$ledgerName\", so there is nothing to match. " +
                    (ledger.problems.firstOrNull() ?: "It does not look like a ledger with a date " +
                        "column and a debit and a credit column.") +
                    " If the two files are the wrong way round, call again with them swapped.",
                true
            )
        }
        if (statement.rows.size > MAX_ROWS || ledger.rows.size > MAX_ROWS) {
            return Outcome(
                "That is more than $MAX_ROWS rows on one side, which is more than one month of a " +
                    "single account. Reconcile a shorter period.",
                true
            )
        }

        val result = Reconciler.match(statement, ledger, window)
        return Outcome(
            ReconcileReport.text(bankName, statement, ledgerName, ledger, result),
            false
        )
    }
}
