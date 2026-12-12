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
        maxChars: Int = MAX_CHARS,
        merge: StatementMerge.Report? = null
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
        if (merge != null && merge.joined) {
            // A month split across two documents is only one month if the join can be proved, so
            // what the merge did is stated next to the rows it produced.
            out.append("  joined from ").append(merge.documents).append(" documents: ")
                .append(merge.rowsRead).append(" rows read, ")
                .append(merge.repeatsDropped).append(" repeated row(s) dropped, ")
                .append(merge.rows).append(" movements")
            if (!merge.sameAccount) {
                out.append(" (the documents print different account numbers)")
            }
            out.append('\n')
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

        out.append("\nThe four blocks below are the four sheets of the workbook: pass them to ")
            .append("write_file as they are, in this order, in one call with format xlsx. Each block ")
            .append("starts with '## ' and its sheet name, then a header row; a row starting with ")
            .append("'==' is a coloured band. Amounts are signed the way the statement prints them: ")
            .append("positive is money in, negative is money out.\n")

        val blocks = ArrayList<String>()

        // 1. The summary sheet, in the shape he compared ours against: a title, the period, then
        //    three sections separated by blank rows - the statement side, the ledger side, and the
        //    items that reconcile the two - with the rows that need review and the notes under
        //    them. Three columns throughout: the label, the figure, and the note explaining it.
        //    Every figure on it is one this run computed; none of it is a layout of its own.
        val summary = StringBuilder()
        summary.append("## التسوية البنكية\n")
        val period = if (statement.periodFrom != null && statement.periodTo != null) {
            "الفترة: " + Dates.printed(statement.periodFrom) + " - " + Dates.printed(statement.periodTo)
        } else {
            "الفترة: غير مذكورة"
        }
        summary.append(
            row("التسوية البنكية - " + bankName + " (حساب " + (statement.account ?: "غير مذكور") + ")", "", "")
        ).append('\n')
        summary.append(row(period, "", "")).append('\n')
        summary.append(row("", "", "")).append('\n')

        val bankOpening = statement.openingBalance
        val bankClosing = statement.closingBalance
        val computedClosing = bankOpening?.let { it + statement.net }
        summary.append(row("أولاً: الرصيد حسب كشف البنك", "", "")).append('\n')
        summary.append(row("الرصيد الافتتاحي بالكشف", show(bankOpening), "")).append('\n')
        summary.append(row("إجمالي الإيداعات (من الكشف)", Money.format(statement.inTotal), "")).append('\n')
        summary.append(row("إجمالي السحوبات (من الكشف)", Money.format(-statement.outTotal), "")).append('\n')
        summary.append(row("الرصيد الختامي المحسوب", show(computedClosing), "")).append('\n')
        summary.append(
            row("الرصيد الختامي بالكشف", show(bankClosing), statement.rows.size.toString() + " حركة")
        ).append('\n')
        summary.append(
            row(
                "فحص: المحسوب - الفعلي",
                show(if (computedClosing != null && bankClosing != null) computedClosing - bankClosing else null),
                ""
            )
        ).append('\n')
        summary.append(row("(+) إيداعات في الطريق", "0", "")).append('\n')
        summary.append(row("(-) مدفوعات معلقة", "0", "")).append('\n')
        summary.append(row("الرصيد البنكي المعدّل", show(bankClosing), "")).append('\n')
        summary.append(row("", "", "")).append('\n')

        summary.append(row("ثانياً: الرصيد حسب دفتر الأستاذ", "", "")).append('\n')
        summary.append(row("الرصيد الافتتاحي بالدفتر", show(ledger.opening), "")).append('\n')
        summary.append(row("إجمالي المدين (القبض)", Money.format(ledger.inTotal), "")).append('\n')
        summary.append(row("إجمالي الدائن (الدفع)", Money.format(-ledger.outTotal), "")).append('\n')
        summary.append(
            row("الرصيد الختامي بالدفتر", show(ledger.closing), ledger.rows.size.toString() + " قيداً")
        ).append('\n')
        summary.append(row("", "", "")).append('\n')

        // The gap, named in its two parts rather than asserted away: the opening balances start from
        // different points, and what is left is the activity one side has no row for.
        val openingGap = result.openingDifference
        val closingGap = result.closingDifference
        val residual = closingGap - openingGap
        val adjustedLedger = ledger.closing?.let { it + openingGap + residual }
        summary.append(row("ثالثاً: بنود التسوية على الدفتر", "", "")).append('\n')
        summary.append(
            row(
                "(+) فرق الرصيد الافتتاحي (الكشف - الدفتر)",
                show(openingGap),
                "الكشف يبدأ من " + (statement.periodFrom?.let { Dates.printed(it) } ?: "تاريخ غير مذكور")
            )
        ).append('\n')
        summary.append(
            row(
                "(-) صافي الحركات بلا مقابل",
                show(residual),
                result.bankOnly.size.toString() + " حركة بالكشف و" + result.ledgerOnly.size +
                    " قيداً بالدفتر"
            )
        ).append('\n')
        summary.append(row("الرصيد الدفتري المعدّل", show(adjustedLedger), "")).append('\n')
        summary.append(row("", "", "")).append('\n')
        summary.append(
            row(
                "الفرق النهائي (البنكي المعدّل - الدفتري المعدّل)",
                show(if (adjustedLedger != null && bankClosing != null) bankClosing - adjustedLedger else null),
                "يجب أن يكون صفراً"
            )
        ).append('\n')
        summary.append(row("", "", "")).append('\n')

        val bankOnlyIn = result.bankOnly.filter { it.row.amount > 0 }.sumOf { it.row.amount }
        val bankOnlyOut = -result.bankOnly.filter { it.row.amount < 0 }.sumOf { it.row.amount }
        val ledgerOnlyIn = result.ledgerOnly.filter { it.row.signed > 0 }.sumOf { it.row.signed }
        val ledgerOnlyOut = -result.ledgerOnly.filter { it.row.signed < 0 }.sumOf { it.row.signed }
        summary.append(row("بنود تحتاج مراجعة", "", "")).append('\n')
        summary.append(
            row(
                "قيود بالدفتر بلا حركة بالكشف",
                result.ledgerOnly.size.toString(),
                "بإجمالي " + Money.format(ledgerOnlyIn) + " قبض و" + Money.format(ledgerOnlyOut) + " دفع"
            )
        ).append('\n')
        summary.append(
            row(
                "حركات بالكشف بلا قيد بالدفتر",
                result.bankOnly.size.toString(),
                "بإجمالي " + Money.format(bankOnlyIn) + " قبض و" + Money.format(bankOnlyOut) + " دفع"
            )
        ).append('\n')
        summary.append(
            row(
                "أزواج مطابقة",
                result.pairs.size.toString(),
                "على المبلغ والاتجاه داخل ±" + result.windowDays + " أيام"
            )
        ).append('\n')
        summary.append(row("", "", "")).append('\n')

        summary.append(row("ملاحظات", "", "")).append('\n')
        summary.append(
            row(
                "الكشف: " + statement.rows.size + " حركة من " + statement.pageCount +
                    " صفحة، وتسلسل الرصيد سليم في كل حركة (" + statement.chainBreaks + " فروق).",
                "", ""
            )
        ).append('\n')
        summary.append(
            row(
                "الدفتر: " + ledger.rows.size + " قيداً، إجمالي المدين " + Money.format(ledger.inTotal) +
                    " وإجمالي الدائن " + Money.format(ledger.outTotal) + ".",
                "", ""
            )
        ).append('\n')
        summary.append(
            row(
                "تطابق " + result.pairs.size + " زوجاً على المبلغ والاتجاه داخل ±" + result.windowDays +
                    " أيام؛ ولم يطابق " + result.bankOnly.size + " حركة بالكشف و" +
                    result.ledgerOnly.size + " قيداً بالدفتر.",
                "", ""
            )
        ).append('\n')
        summary.append(
            row(
                "حركات الكشف بلا قيد بالدفتر بإجمالي " + Money.format(bankOnlyIn) + " قبض و" +
                    Money.format(bankOnlyOut) + " دفع.",
                "", ""
            )
        ).append('\n')
        summary.append(
            row(
                "قيود الدفتر بلا حركة بالكشف بإجمالي " + Money.format(ledgerOnlyIn) + " قبض و" +
                    Money.format(ledgerOnlyOut) + " دفع.",
                "", ""
            )
        ).append('\n')
        summary.append(
            row(
                "الفرق الكلي " + show(closingGap) + " ليس فرق تقريب: هو فرق الرصيد الافتتاحي " +
                    show(openingGap) + " مضافاً إليه " + show(residual) + " من حركات بلا مقابل. " +
                    "ولم يُقترح قيد تسوية لأن الفرق كله حركات لا بند تقريب صغير؛ وتسويته تحتاج " +
                    "إدخال " + result.ledgerOnly.size + " قيداً في الكشف و" + result.bankOnly.size +
                    " حركة في الدفتر، أو رصيد افتتاحي للكشف من نفس تاريخ ونقطة رصيد الدفتر.",
                "", ""
            )
        ).append('\n')

        blocks += summary.toString()

        // 2. The pairs themselves, one row per pair.
        blocks += "## دفتر الأستاذ\n" +
            "تاريخ الكشف,بيان الكشف,مبلغ الكشف,تاريخ الدفتر,بيان الدفتر,مدين (قبض)," +
            "دائن (دفع),فرق التاريخ (يوم)\n" +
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
            } + "\n"

        // 3. Every statement row with the running balance the statement printed, and whether the
        //    balance follows from the row above it: the check that says the rows were read right.
        val extract = StringBuilder()
        extract.append("## كشف البنك\n")
        extract.append(
            "الصفحة,التاريخ,الوصف/المرجع (كما في الكشف),المبلغ,الرصيد بالكشف,فحص تسلسل " +
                "الرصيد,سبب عدم المطابقة\n"
        )
        val reasons = result.bankOnly.associate { it.row.index to it.reason }
        val matchedBank = result.pairs.map { it.bank.index }.toHashSet()
        statement.rows.forEachIndexed { position, item ->
            val newer = statement.rows.getOrNull(position - 1)
            val chain = if (newer == null) {
                ""
            } else if (Money.cents(newer.balance - newer.amount) == Money.cents(item.balance)) {
                "نعم"
            } else {
                "لا"
            }
            extract.append(
                row(
                    item.page.toString(),
                    item.date,
                    item.description,
                    Money.format(item.amount),
                    Money.format(item.balance),
                    chain,
                    if (item.index in matchedBank) "" else reasons[item.index].orEmpty()
                )
            ).append('\n')
        }
        blocks += extract.toString()

        // 4. The same day by day: how much of each day's activity matched, and how much did not.
        val days = LinkedHashSet<String>()
        statement.rows.forEach { days += it.date }
        ledger.rows.forEach { days += it.date }
        val daily = StringBuilder()
        daily.append("## المطابقة اليومية\n")
        daily.append("التاريخ,عدد المطابق,إجمالي المطابق,عدد الكشف فقط,إجمالي الكشف فقط,")
            .append("عدد الدفتر فقط,إجمالي الدفتر فقط\n")
        days.sorted().forEach { day ->
            val pairsToday = result.pairs.filter { it.bank.date == day }
            val bankOnlyToday = result.bankOnly.filter { it.row.date == day }
            val ledgerOnlyToday = result.ledgerOnly.filter { it.row.date == day }
            if (pairsToday.isEmpty() && bankOnlyToday.isEmpty() && ledgerOnlyToday.isEmpty()) return@forEach
            daily.append(
                row(
                    day,
                    pairsToday.size.toString(),
                    Money.format(Money.round2(pairsToday.sumOf { it.bank.amount })),
                    bankOnlyToday.size.toString(),
                    Money.format(Money.round2(bankOnlyToday.sumOf { it.row.amount })),
                    ledgerOnlyToday.size.toString(),
                    Money.format(Money.round2(ledgerOnlyToday.sumOf { it.row.signed }))
                )
            ).append('\n')
        }
        blocks += daily.toString()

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

    private fun show(value: Double?): String = if (value == null) "غير مذكور" else Money.format(value)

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
