package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.DocumentType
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
    data class Outcome(
        val text: String,
        val failed: Boolean,
        /**
         * How many rows each side came to, counted here from the files.
         *
         * The workbook this tool writes is held to the same population gate as a workbook the
         * model writes, and that gate needs the counts. Reading them out of the text would be
         * trusting a number the model could have typed; these are the numbers the parsers found.
         */
        val statementRows: Int = 0,
        val ledgerRows: Int = 0,
        /**
         * The same report with the whole population in it, for the workbook.
         *
         * [text] is capped at MAX_CHARS because it is prose the model reads. The cap silently took
         * the sheets away with it: a 3,000-posting ledger does not fit in 200,000 characters, so
         * everything after the summary block was dropped and the workbook came out as one sheet of
         * 33 rows for a reconciliation of 1,500 - and the population gate then refused it, rightly,
         * for a reason that had nothing to do with the reconciliation. A file has no such budget.
         */
        val workbook: String = ""
    )

    /** One document of the statement side: its name, its bytes, and the type the app detected. */
    data class BankFile(val name: String, val bytes: ByteArray, val type: String?)

    /** One statement against a ledger. A single-file call reads exactly as it always did. */
    fun run(
        bankName: String,
        bankBytes: ByteArray,
        bankType: String?,
        ledgerName: String,
        ledgerBytes: ByteArray,
        ledgerType: String?,
        windowDays: Int
    ): Outcome = run(
        banks = listOf(BankFile(bankName, bankBytes, bankType)),
        ledgerName = ledgerName,
        ledgerBytes = ledgerBytes,
        ledgerType = ledgerType,
        windowDays = windowDays
    )

    /**
     * The statement side may be more than one document: a busy month does not fit in one statement,
     * and the bank prints the next chunk with the movements it already printed in it. They are
     * merged on the running balance before anything is matched, and the merge is reported.
     */
    /**
     * True when a document's text is too small to be a statement of its own length.
     *
     * Forty characters a page is well under a single transaction line, so a document above this
     * line has text and one below it has headers at best. Five pages is the floor: a short letter
     * with little text is not suspicious, a sixty-page statement with 900 characters is.
     */
    internal fun implausiblyThin(pageCount: Int, characters: Int): Boolean =
        pageCount > 5 && characters < pageCount * 40

    fun run(
        banks: List<BankFile>,
        ledgerName: String,
        ledgerBytes: ByteArray,
        ledgerType: String?,
        windowDays: Int
    ): Outcome {
        val window = windowDays.coerceIn(0, MAX_WINDOW_DAYS)
        if (banks.isEmpty()) {
            return Outcome("No statement file was named, so there is nothing to match.", true)
        }

        val tables = ArrayList<StatementTable>(banks.size)
        // Why the column reader made nothing of the PDF, when it did, so the refusal can say it.
        var columnRefusal: String? = null
        for (bank in banks) {
            val extraction = TextExtraction.extract(bank.bytes, bank.type, bank.name)
            if (!extraction.isUsable) {
                return Outcome(
                    "The statement \"${bank.name}\" could not be read: " +
                        (extraction.reason ?: "nothing came out of it") + ".",
                    true
                )
            }
            if (implausiblyThin(extraction.pageCount, extraction.text.length)) {
                // A statement of this many pages that yields a handful of characters per page is a
                // reader problem, not a table problem. Saying so stops the turn here; the last time
                // it did not, the model spent 28 code runs trying to read the bytes by hand and
                // then wrote a workbook that was wrong.
                return Outcome(
                    "The statement \"${bank.name}\" could not be read: the reader got " +
                        "${extraction.text.length} characters from ${extraction.pageCount} pages, " +
                        "which is far too little for a statement of that length. Do not try to read " +
                        "the file yourself with code - say plainly that it could not be read and stop.",
                    true
                )
            }
            // A spreadsheet export is already a table: read its cells before falling back to the
            // page-text reader, which cannot rebuild rows out of a sheet. The PDF path is
            // untouched and still runs whenever the file is not a table.
            val byColumns = if (extraction.type == DocumentType.PDF) {
                PdfStatement.read(extraction)
            } else null
            byColumns?.refusal?.let { columnRefusal = it }
            tables += when (extraction.type) {
                // A PDF is read by its columns first: an ordinary tabular statement has them, and
                // the page-text reader only ever understood one bank's print. When the columns do
                // not add up the chain check refuses that reading and the page-text reader still
                // gets its turn, which is what read his own bank's shape correctly.
                DocumentType.PDF -> byColumns?.table ?: StatementTableBuilder.build(extraction)
                // Everything else that carries tables: a spreadsheet export, or a csv.
                else -> SpreadsheetStatement.build(extraction) ?: StatementTableBuilder.build(extraction)
            }
        }

        val ledgerExtraction = TextExtraction.extract(ledgerBytes, ledgerType, ledgerName)
        if (!ledgerExtraction.isUsable) {
            return Outcome(
                "The ledger \"$ledgerName\" could not be read: " +
                    (ledgerExtraction.reason ?: "nothing came out of it") + ".",
                true
            )
        }

        val merged = StatementMerge.merge(tables)
        val statement = merged.table
        val bankName = banks.joinToString(" + ") { it.name }
        val ledger = LedgerTableBuilder.build(ledgerExtraction)

        if (statement.rows.isEmpty()) {
            return Outcome(
                "No transaction rows could be rebuilt from \"$bankName\", so there is nothing to " +
                    "match. " + (statement.problems.firstOrNull()?.let {
                        "The first thing the reader hit was on page ${it.page}: ${it.reason}."
                    } ?: "Its text does not look like a statement table.") +
                    (columnRefusal?.let { " The column reader: $it." } ?: "") +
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
            ReconcileReport.text(bankName, statement, ledgerName, ledger, result, merge = merged.report),
            false,
            statementRows = statement.rows.size,
            ledgerRows = ledger.rows.size,
            workbook = ReconcileReport.text(
                bankName, statement, ledgerName, ledger, result,
                maxChars = Int.MAX_VALUE,
                merge = merged.report
            )
        )
    }
}
