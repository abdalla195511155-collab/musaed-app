package dev.musaed.app.data.reconcile

/**
 * What the tool says back to the model: the numbers it computed, then the rows themselves as CSV
 * blocks in the shape `write_file` takes as content.
 *
 * The rows are passed as data rather than as prose because the model's job is only to classify
 * what the code could not match. Everything that is arithmetic (how many rows, what matched, what
 * the difference is) is decided here, once, from the two files.
 */
object ReconcileReport {

    /**
     * Long enough for a real month: 600 statement rows and 314 postings come to about 100,000
     * characters of rows, and `write_file` takes 200,000. The cap only exists so one call cannot
     * flood the conversation without saying so.
     */
    const val MAX_CHARS = 200_000

    fun text(
        bankName: String,
        statement: StatementTable,
        ledgerName: String,
        ledger: LedgerTable,
        result: Reconciliation,
        maxChars: Int = MAX_CHARS
    ): String {
        val out = StringBuilder()
        out.append("reconcile_files: statement \"").append(bankName)
            .append("\" against ledger \"").append(ledgerName)
            .append("\", window ±").append(result.windowDays).append(" day(s)\n\n")

        out.append("statement: ").append(statement.rows.size).append(" rows rebuilt from ")
            .append(statement.pageCount).append(" page(s)")
        if (statement.problems.isNotEmpty()) {
            out.append(", ").append(statement.problems.size).append(" could not be rebuilt")
        }
        if (statement.chainBreaks > 0) {
            out.append(", ").append(statement.chainBreaks)
                .append(" row(s) whose balance does not follow from the row above")
        } else if (statement.rows.isNotEmpty()) {
            out.append(", running balance closes on every row")
        }
        out.append('\n')
        statement.account?.let { out.append("  account ").append(it).append('\n') }
        if (statement.periodFrom != null && statement.periodTo != null) {
            out.append("  period ").append(Dates.printed(statement.periodFrom))
                .append(" to ").append(Dates.printed(statement.periodTo)).append('\n')
        }
        out.append("  opening ").append(show(statement.openingBalance))
            .append(", closing ").append(show(statement.closingBalance))
            .append(", in ").append(Money.format(statement.inTotal))
            .append(", out ").append(Money.format(statement.outTotal))
            .append(", net ").append(Money.format(statement.net)).append('\n')
        if (statement.headerLinesDropped > 0) {
            out.append("  ").append(statement.headerLinesDropped)
                .append(" repeated column-label line(s) dropped while reading the pages\n")
        }

        out.append("ledger: ").append(ledger.rows.size).append(" posting(s)\n")
        ledger.layout?.let { layout ->
            out.append("  columns: date ").append(layout.letter(layout.dateColumn))
            if (layout.descriptionColumn >= 0) {
                out.append(", description ").append(layout.letter(layout.descriptionColumn))
            }
            out.append(", debit ").append(layout.letter(layout.debitColumn))
                .append(", credit ").append(layout.letter(layout.creditColumn))
            layout.openingSheetRow?.let { row ->
                out.append("; opening-balance row ").append(row)
            }
            out.append('\n')
            layout.notes.forEach { out.append("  ").append(it).append('\n') }
        }
        out.append("  opening ").append(show(ledger.opening))
            .append(", closing ").append(show(ledger.closing))
            .append(", in ").append(Money.format(ledger.inTotal))
            .append(", out ").append(Money.format(ledger.outTotal))
            .append(", net ").append(Money.format(ledger.net)).append('\n')

        out.append("\nmatched: ").append(result.pairs.size).append(" pair(s)\n")
        out.append("only on the statement: ").append(result.bankOnly.size)
            .append(" row(s) (in ").append(Money.format(result.bankOnlyIn))
            .append(", out ").append(Money.format(result.bankOnlyOut)).append(")\n")
        out.append("only on the ledger: ").append(result.ledgerOnly.size)
            .append(" row(s) (in ").append(Money.format(result.ledgerOnlyIn))
            .append(", out ").append(Money.format(result.ledgerOnlyOut)).append(")\n")
        result.closingDifference?.let {
            out.append("closing difference: ").append(show(statement.closingBalance))
                .append(" - ").append(show(ledger.closing)).append(" = ").append(Money.format(it)).append('\n')
        }
        result.openingDifference?.let {
            out.append("opening difference: ").append(show(statement.openingBalance))
                .append(" - ").append(show(ledger.opening)).append(" = ").append(Money.format(it)).append('\n')
        }
        out.append("activity difference: in ").append(Money.format(ledger.inTotal - statement.inTotal))
            .append(", out ").append(Money.format(ledger.outTotal - statement.outTotal))
            .append(" (ledger minus statement)\n")

        ledger.problems.forEach { out.append("ledger note: ").append(it).append('\n') }
        if (statement.problems.isNotEmpty()) {
            out.append("\nrows the statement reader could not rebuild (").append(statement.problems.size)
                .append("):\n")
            statement.problems.take(20).forEach { problem ->
                out.append("  page ").append(problem.page).append(": ").append(problem.reason)
                    .append(" | ").append(problem.lines.joinToString(" / ").take(160)).append('\n')
            }
            if (statement.problems.size > 20) {
                out.append("  and ").append(statement.problems.size - 20).append(" more\n")
            }
        }

        out.append("\nEvery block below is CSV with its header row first, ready to pass to ")
            .append("write_file as content. Amounts are signed the way the statement prints them: ")
            .append("positive is money in, negative is money out.\n")

        val blocks = ArrayList<String>()
        blocks += "## matched pairs (" + result.pairs.size + ")" + "\n" +
            "bank_date,bank_description,bank_amount,ledger_date,ledger_description,ledger_debit," +
            "ledger_credit,days_apart\n" +
            result.pairs.joinToString("\n") { pair ->
                row(
                    pair.bank.date,
                    pair.bank.description,
                    Money.format(pair.bank.amount),
                    pair.ledger.date,
                    pair.ledger.description,
                    Money.format(pair.ledger.debit),
                    Money.format(pair.ledger.credit),
                    pair.dayGap.toString()
                )
            }

        blocks += "## only on the statement (" + result.bankOnly.size + ")" + "\n" +
            "bank_date,bank_description,bank_amount,reference,why_unmatched\n" +
            result.bankOnly.joinToString("\n") { item ->
                row(
                    item.row.date,
                    item.row.description,
                    Money.format(item.row.amount),
                    item.row.reference,
                    item.reason
                )
            }

        blocks += "## only on the ledger (" + result.ledgerOnly.size + ")" + "\n" +
            "ledger_date,ledger_description,ledger_debit,ledger_credit,why_unmatched\n" +
            result.ledgerOnly.joinToString("\n") { item ->
                row(
                    item.row.date,
                    item.row.description,
                    Money.format(item.row.debit),
                    Money.format(item.row.credit),
                    item.reason
                )
            }

        for (block in blocks) {
            if (out.length + block.length + 2 > maxChars) {
                out.append("\n[the rows below were cut at ").append(maxChars)
                    .append(" characters; run the reconciliation on a shorter period to see the rest]\n")
                break
            }
            out.append('\n').append(block).append('\n')
        }
        return out.toString()
    }

    private fun show(value: Double?): String = if (value == null) "not stated" else Money.format(value)

    /** One CSV row, quoted where a field would otherwise break the row apart. */
    private fun row(vararg fields: String): String = fields.joinToString(",") { field ->
        val text = field.replace("\r", " ").replace("\n", " ")
        if (text.contains(',') || text.contains('"')) {
            "\"" + text.replace("\"", "\"\"") + "\""
        } else {
            text
        }
    }
}
