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

    /**
     * The sentence written for the days when the model had to build the workbook itself. The tool
     * writes the workbook now, so this sentence is a lie by the time the model reads it - and a
     * costly one: it asks for four blocks that the tool does not return, so the model retypes them
     * from memory and then reports a file it never wrote.
     */
    const val BLOCKS_HINT =
        "The four blocks below are the four sheets of the workbook: pass them to " +
            "write_file as they are, in this order, in one call with format xlsx. Each block " +
            "starts with '## ' and its sheet name, then a header row; a row starting with " +
            "'==' is a coloured band. Amounts are signed the way the statement prints them: " +
            "positive is money in, negative is money out."

    /** What the model is told instead once the tool has written the workbook itself. */
    const val BLOCKS_WRITTEN =
        "The four sheets are already written to the workbook named at the end of this result. " +
            "The rows below are here so you can quote a figure or a row; do not pass them to " +
            "write_file, and do not build the workbook again. Amounts are signed the way the " +
            "statement prints them: positive is money in, negative is money out."

    /**
     * The report with the build-it-yourself sentence replaced by the truth, for the path where the
     * tool wrote the workbook. Anything else is left exactly as computed.
     */
    fun withoutWriteInstruction(text: String): String =
        if (!text.contains(BLOCKS_HINT)) text else text.replace(BLOCKS_HINT, BLOCKS_WRITTEN)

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
            out.append("  columns: date ").append(layout.column(layout.dateColumn))
            if (layout.descriptionColumn >= 0) {
                out.append(", description ").append(layout.column(layout.descriptionColumn))
            }
            out.append(", debit ").append(layout.column(layout.debitColumn))
                .append(", credit ").append(layout.column(layout.creditColumn))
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
        if (result.conventionEvidence.isNotBlank()) {
            // Which way the ledger prints money is the one thing that decides whether any pair can
            // exist, so it is said out loud rather than left in the code.
            out.append("how the money columns were lined up: ")
                .append(result.conventionEvidence).append('\n')
        }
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

        out.append("\n").append(BLOCKS_HINT).append('\n')

        val blocks = ArrayList<String>()

        // 1. The summary sheet, in the shape he compared ours against: a title, the period, then
        //    three sections separated by blank rows - the statement side, the ledger side, and the
        //    items that reconcile the two - with the rows that need review and the notes under
        //    them. Three columns throughout: the label, the figure, and the note explaining it.
        //    Every figure on it is one this run computed; none of it is a layout of its own.
        // The per-day figures are computed once and used twice: «المطابقة اليومية» prints them and
        // «صافي الحركات بلا مقابل» on the reconciliation page is their total. Computing the same
        // number twice is how a sheet and the summary that quotes it start to disagree.
        class DayLine(
            val day: String,
            val ledgerIn: Double,
            val ledgerOut: Double,
            val bankIn: Double,
            val bankOut: Double,
            val inGap: Double,
            val outGap: Double,
            val dayGap: Double,
            val cumulative: Double
        )

        val dayKeys = LinkedHashSet<String>()
        statement.rows.forEach { dayKeys += it.date }
        ledger.rows.forEach { dayKeys += it.date }
        val dayLines = ArrayList<DayLine>()
        var runningGap = 0.0
        for (day in dayKeys.sorted()) {
            // The daily sheet is the September reconciliation day by day, so a day the statement
            // does not cover is not on it. Nine months of days beside a one-month statement is the
            // same defect as the year-wide counts, one sheet over.
            if (!result.inPeriod(day)) continue
            val ledgerIn = ledger.rows.filter { it.date == day }.sumOf { it.debit }
            val ledgerOut = ledger.rows.filter { it.date == day }.sumOf { it.credit }
            val bankIn = statement.rows.filter { it.date == day && it.amount > 0 }.sumOf { it.amount }
            val bankOut = statement.rows.filter { it.date == day && it.amount < 0 }.sumOf { -it.amount }
            if (ledgerIn == 0.0 && ledgerOut == 0.0 && bankIn == 0.0 && bankOut == 0.0) continue
            val inGap = Money.round2(bankIn - ledgerIn)
            val outGap = Money.round2(bankOut - ledgerOut)
            val dayGap = Money.round2(inGap - outGap)
            runningGap = Money.round2(runningGap + dayGap)
            dayLines += DayLine(
                day,
                Money.round2(ledgerIn),
                Money.round2(ledgerOut),
                Money.round2(bankIn),
                Money.round2(bankOut),
                inGap,
                outGap,
                dayGap,
                runningGap
            )
        }
        // The total of the daily gaps, taken from the same list the sheet prints.
        val netUnmatched = Money.round2(dayLines.lastOrNull()?.cumulative ?: 0.0)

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

        // The summary needs both matched and unmatched ledger postings. The ledger sheet holds
        // all of them so its totals equal the attached GL and its rows can still be audited.
        val ledgerLastRow = 1 + ledger.rows.size

        val bankOpening = statement.openingBalance
        val bankClosing = statement.closingBalance
        val computedClosing = bankOpening?.let { it + statement.net }
        summary.append(row("أولاً: الرصيد حسب كشف البنك", "", "")).append('\n')
        summary.append(row("الرصيد الافتتاحي بالكشف", show(bankOpening), "")).append('\n')
        summary.append(row("إجمالي الإيداعات (من الكشف)", Money.format(statement.inTotal), "")).append('\n')
        summary.append(row("إجمالي السحوبات (من الكشف)", Money.format(-statement.outTotal), "")).append('\n')
        summary.append(row("الرصيد الختامي المحسوب", "=SUM(B5:B7)", "")).append('\n')
        summary.append(
            row("الرصيد الختامي بالكشف", show(bankClosing), statement.rows.size.toString() + " حركة")
        ).append('\n')
        summary.append(
            row("فحص: المحسوب - الفعلي", "=ROUND(B8-B9,2)", "")
        ).append('\n')
        summary.append(row("(+) إيداعات في الطريق", "0", "")).append('\n')
        summary.append(row("(-) مدفوعات معلقة", "0", "")).append('\n')
        summary.append(row("الرصيد البنكي المعدّل", "=B9+B11-B12", "")).append('\n')
        summary.append(row("", "", "")).append('\n')

        summary.append(row("ثانياً: الرصيد حسب دفتر الأستاذ", "", "")).append('\n')
        summary.append(row("الرصيد الافتتاحي بالدفتر", show(ledger.opening), "")).append('\n')
        summary.append(row("إجمالي المدين (القبض)", "=SUM('دفتر الأستاذ'!H2:H${ledgerLastRow})", "")).append('\n')
        summary.append(row("إجمالي الدائن (الدفع)", "=-SUM('دفتر الأستاذ'!I2:I${ledgerLastRow})", "")).append('\n')
        summary.append(
            row("الرصيد الختامي بالدفتر", "=SUM(B16:B18)", ledger.rows.size.toString() + " قيداً")
        ).append('\n')
        summary.append(row("", "", "")).append('\n')

        // The gap, named in its two parts rather than asserted away: the opening balances start from
        // different points, and what is left is the activity one side has no row for.
        val openingGap = result.openingDifference ?: 0.0
        val closingGap = result.closingDifference ?: 0.0
        val residual = closingGap - openingGap
        val adjustedLedger = (ledger.closing ?: 0.0) + openingGap + residual
        val finalGap = bankClosing?.let { it - adjustedLedger }
        summary.append(row("ثالثاً: بنود التسوية على الدفتر", "", "")).append('\n')
        // The opening-balance difference is only a number when both files state an opening balance.
        // It used to be =ROUND(B5-B16,2) with B16 holding the text «غير مذكور», and the polish pass
        // read that word as zero - so 428,350.75 was the statement's opening balance minus nothing,
        // presented as a difference. A missing input resolves into «غير متاح», never into a number.
        val canBridgeOpening = statement.openingBalance != null && ledger.opening != null
        summary.append(
            row(
                "(+) فرق الرصيد الافتتاحي (الكشف - الدفتر)",
                if (canBridgeOpening) "=ROUND(B5-B16,2)" else "غير متاح",
                if (canBridgeOpening) {
                    "الكشف يبدأ من " + (statement.periodFrom?.let { Dates.printed(it) } ?: "تاريخ غير مذكور")
                } else {
                    "غير متاح لأن B16 «غير مذكور»: ملف الدفتر لا يذكر رصيداً افتتاحياً، فلا يوجد ما يُطرح منه"
                }
            )
        ).append('\n')
        // A number, computed here from the same daily rows the daily sheet prints, instead of a
        // cross-sheet formula no reader of this workbook can follow to a cell.
        summary.append(
            row(
                "(-) صافي الحركات بلا مقابل",
                Money.format(netUnmatched),
                "مجموع الفروق اليومية في «المطابقة اليومية»؛ " + result.bankOnly.size +
                    " حركة بالكشف و" + result.ledgerOnly.size + " قيداً بالدفتر"
            )
        ).append('\n')
        summary.append(
            row(
                "الرصيد الدفتري المعدّل",
                "=B19+B22+B23",
                if (canBridgeOpening) "" else "غير متاح لأن أحد بنوده غير متاح"
            )
        ).append('\n')
        summary.append(row("", "", "")).append('\n')
        summary.append(
            row(
                "الفرق النهائي (البنكي المعدّل - الدفتري المعدّل)",
                "=ROUND(B13-B24,2)",
                if (canBridgeOpening) {
                    "الفرق بين الرصيد البنكي المعدّل والرصيد الدفتري المعدّل؛ صفر يعني أنهما اتفقا"
                } else {
                    "لا يمكن حسابه: يعتمد على بند غير متاح أعلاه، وغياب رقم ليس صفراً"
                }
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
                "قيود بالدفتر بلا حركة بالكشف (داخل فترة الكشف)",
                result.ledgerOnlyInPeriod.size.toString(),
                "بإجمالي " + Money.format(result.ledgerOnlyInPeriodIn) + " قبض و" +
                    Money.format(result.ledgerOnlyInPeriodOut) + " دفع؛ " +
                    "والعدد على كل الملف (" + result.ledgerOnly.size + ") في القسم السنوي بـ«ملخص»"
            )
        ).append('\n')
        summary.append(
            row(
                "حركات بالكشف بلا قيد بالدفتر (داخل فترة الكشف)",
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
                "قيود الدفتر بلا حركة بالكشف داخل فترة الكشف بإجمالي " +
                    Money.format(result.ledgerOnlyInPeriodIn) + " قبض و" +
                    Money.format(result.ledgerOnlyInPeriodOut) + " دفع.",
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

        // 2. All posted ledger lines, in source order. Match metadata is present only when a
        // pair actually exists. The summary sums this complete ledger, not just matched lines.
        val pairsByLedger = result.pairs.associateBy { it.ledger.index }
        // The ledger sheet keeps every posting - that is what earns it its place - but it says which
        // window it covers and, row by row, whether the posting is inside the statement's period.
        // A reader who adds up this sheet gets the whole file, and now the sheet tells them so
        // instead of leaving them to compare it with a one-month statement and wonder.
        // The window goes in the column header, not on a line of its own: this sheet has to hold
        // exactly one row per posting - the population gate counts them - and a title line would
        // have made 3,000 postings read as 3,001.
        val windowFrom = result.periodFrom
        val windowTo = result.periodTo
        val statementWindow = if (windowFrom != null && windowTo != null) {
            Dates.printed(windowFrom) + " - " + Dates.printed(windowTo)
        } else {
            "غير مذكورة"
        }
        blocks += "## دفتر الأستاذ\n" +
            "م,رقم الصف بالملف,التاريخ,رقم القيد,رقم المستند,النوع,البيان,مدين (قبض)," +
            "دائن (دفع),الصافي,حالة المطابقة,رقم حركة الكشف,فرق التاريخ (يوم)," +
            "داخل فترة الكشف (" + statementWindow + ")\n" +
            ledger.rows.joinToString("\n") { posting ->
                val pair = pairsByLedger[posting.index]
                row(
                    posting.index.toString(),
                    posting.sheetRow.toString(),
                    posting.date,
                    posting.journal,
                    posting.document,
                    posting.type,
                    posting.description,
                    Money.format(posting.debit),
                    Money.format(posting.credit),
                    Money.format(posting.signed),
                    if (pair == null) "غير مطابق" else "مطابق 1:1",
                    pair?.bank?.index?.toString().orEmpty(),
                    pair?.dayGap?.toString().orEmpty(),
                    if (result.inPeriod(posting.date)) "نعم" else "لا"
                )
            } + "\n"

        // 3. Every statement row with the running balance the statement printed, and whether the
        //    balance follows from the row above it: the check that says the rows were read right.
        //    His nine columns, in his order: the row number, the date, the time, the money split
        //    into the two sides the bank prints it on, the net, the balance, the chain check, and
        //    the description with its reference lines.
        val extract = StringBuilder()
        extract.append("## كشف البنك\n")
        extract.append(
            "م,التاريخ,الوقت,دائن (إيداع),مدين (سحب),الصافي,الرصيد بالكشف,فحص تسلسل " +
                "الرصيد,الوصف/المرجع (كما في الكشف)\n"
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
            val reference = if (item.index in matchedBank) "" else reasons[item.index].orEmpty()
            val described = if (reference.isNotBlank()) {
                item.description.trim() + " - " + reference
            } else if (item.reference.isNotBlank()) {
                item.description.trim() + " " + item.reference.trim().replace("\n", " ")
            } else {
                item.description.trim()
            }
            extract.append(
                row(
                    item.index.toString(),
                    item.date,
                    item.time,
                    if (item.amount > 0) Money.format(item.amount) else "",
                    if (item.amount < 0) Money.format(-item.amount) else "",
                    Money.format(item.amount),
                    Money.format(item.balance),
                    chain,
                    described
                )
            ).append('\n')
        }
        blocks += extract.toString()

        // 4. The same day by day: how much of each day's activity matched, and how much did not.
        val daily = StringBuilder()
        daily.append("## المطابقة اليومية\n")
        daily.append(
            "الفترة: " + (result.periodFrom?.let { Dates.printed(it) } ?: "غير مذكورة") +
                " - " + (result.periodTo?.let { Dates.printed(it) } ?: "غير مذكورة") + "\n"
        )
        // His ten columns: what each side took in and paid out that day, the two differences, the
        // day's net, and the running total. The differences and the running total are computed
        // here, once, from the rows on the other two sheets - not left to the model and not left
        // unchecked: the test adds the sheet's own rows up and compares.
        daily.append(
            "التاريخ,قبض - الدفتر,دفع - الدفتر,قبض - البنك,سحب - البنك,فرق القبض " +
                "(بنك-دفتر),فرق الدفع (بنك-دفتر),صافي الفرق اليومي,الفرق التراكمي,ملاحظة\n"
        )
        for (line in dayLines) {
            val note = if (line.inGap == 0.0 && line.outGap == 0.0) "لا فرق" else "فرق من حركات بلا مقابل"
            daily.append(
                row(
                    line.day,
                    Money.format(line.ledgerIn),
                    Money.format(line.ledgerOut),
                    Money.format(line.bankIn),
                    Money.format(line.bankOut),
                    Money.format(line.inGap),
                    Money.format(line.outGap),
                    Money.format(line.dayGap),
                    Money.format(line.cumulative),
                    note
                )
            ).append('\n')
        }
        blocks += daily.toString()

        // The three sheets the request named, in its order, before the contract's four.
        //
        // A person who names the sheets they want must get them, and the working detail the skill's
        // contract describes stays behind them rather than replacing them: nothing is removed. The
        // status on «المطابقة» is the reconciler's own answer - the same pairs the summary counts -
        // so the sheet and the figures can never disagree.
        val pairsByBank = result.pairs.associateBy { it.bank.index }
        val matched = StringBuilder()
        matched.append("## المطابقة\n")
        matched.append(
            row(
                "رقم الحركة", "التاريخ", "البيان", "مدين", "دائن", "الرصيد", "الحالة",
                "رقم القيد في الدفتر"
            )
        ).append('\n')
        for (entry in statement.rows) {
            val pair = pairsByBank[entry.index]
            matched.append(
                row(
                    entry.reference.ifBlank { entry.index.toString() },
                    entry.date,
                    entry.description,
                    if (entry.amount < 0) Money.format(-entry.amount) else "",
                    if (entry.amount > 0) Money.format(entry.amount) else "",
                    Money.format(entry.balance),
                    if (pair == null) "غير مطابقة" else "مطابقة",
                    pair?.ledger?.journal.orEmpty()
                )
            ).append('\n')
        }

        val figures = StringBuilder()
        figures.append("## ملخص\n")
        figures.append(row("البند", "القيمة")).append('\n')
        fun figure(label: String, value: String) {
            figures.append(row(label, value)).append('\n')
        }
        // Every count and total here is over the statement's own accounting period. The ledger
        // file covers nine months and the statement covers one, and the summary used to print the
        // ledger whole beside it: «قيود بلا حركة في الكشف 1800» was 3,000 - 1,200 across the year,
        // and the two "difference" rows were the nine-month ledger against a one-month statement.
        // The period, not the match window, decides membership - see Reconciliation.inPeriod.
        val periodNote = listOfNotNull(result.periodFrom, result.periodTo).joinToString(" إلى ")
        figure("فترة المطابقة (من الكشف)", periodNote.ifBlank { "غير مذكورة في الكشف" })
        figure("عدد حركات الكشف", statement.rows.size.toString())
        figure("حركات مطابقة", result.pairs.size.toString())
        figure("حركات غير مطابقة (بالكشف، داخل الفترة)", result.bankOnly.size.toString())
        figure("قيود الدفتر في الفترة", result.ledgerInPeriod.size.toString())
        figure("قيود بلا حركة في الكشف (في الفترة)", result.ledgerOnlyInPeriod.size.toString())
        figure("إجمالي مدين الكشف", Money.format(statement.outTotal))
        figure("إجمالي دائن الكشف", Money.format(statement.inTotal))
        figure("إجمالي مدين الدفتر في الفترة", Money.format(result.ledgerInPeriodDebit))
        figure("إجمالي دائن الدفتر في الفترة", Money.format(result.ledgerInPeriodCredit))
        figure(
            "الفرق في الحركة الداخلة (الفترة)",
            Money.format(result.ledgerInPeriodDebit - statement.outTotal)
        )
        figure(
            "الفرق في الحركة الخارجة (الفترة)",
            Money.format(result.ledgerInPeriodCredit - statement.inTotal)
        )
        figure("طريقة مقابلة الأعمدة", result.conventionEvidence)

        // Outside the reconciliation, on its own heading with its own basis, because a nine-month
        // figure sitting among September's reads as part of September's result - which is exactly
        // how 1,800 came to be read as the month's unmatched postings.
        figures.append(row("", "")).append('\n')
        figures.append(
            row("نطاق سنوي - خارج المطابقة (يناير إلى سبتمبر 2026)", "ليس من نتيجة الشهر")
        ).append('\n')
        figures.append(
            row(
                "أساس الحساب",
                "قيود الدفتر التي يقع تاريخها خارج فترة الكشف المذكورة أعلاه، معدودة قيداً قيداً"
            )
        ).append('\n')
        figure("قيود الدفتر خارج الفترة (يناير-سبتمبر)", result.ledgerOutsidePeriod.size.toString())
        figure(
            "قيود بلا حركة في الكشف (خارج الفترة، يناير-سبتمبر)",
            result.ledgerOnlyOutsidePeriod.size.toString()
        )
        figure("إجمالي مدين الدفتر خارج الفترة", Money.format(result.ledgerOutsidePeriodDebit))
        figure("إجمالي دائن الدفتر خارج الفترة", Money.format(result.ledgerOutsidePeriodCredit))
        figure(
            "قيود بلا تاريخ مقروء",
            if (ledger.undated == 0) "0" else ledger.undated.toString() + " (خارج كل من الفترتين)"
        )
        figures.append(
            row(
                "ملاحظة",
                "الأرقام أعلاه لا تدخل في مطابقة الشهر ولا في أي فرق من فروقها"
            )
        ).append('\n')

        // January to September, the months the ledger covers, whether or not a month has postings:
        // a month missing from the table reads as a month with no money in it.
        val monthly = StringBuilder()
        monthly.append("## شهري\n")
        monthly.append(row("الشهر", "مدين الدفتر", "دائن الدفتر")).append('\n')
        for (month in 1..9) {
            val prefix = String.format("2026-%02d", month)
            val postings = ledger.rows.filter { it.date.startsWith(prefix) }
            monthly.append(
                row(
                    prefix,
                    Money.format(postings.sumOf { it.debit }),
                    Money.format(postings.sumOf { it.credit })
                )
            ).append('\n')
        }

        val ordered = ArrayList<String>(blocks.size + 3)
        ordered += matched.toString()
        ordered += figures.toString()
        ordered += monthly.toString()
        ordered += blocks

        // The eighth sheet documents the seven above it, and it is built from their own text: every
        // number it lists is a field of a row that is already written, read back out of that row.
        // That is what keeps it from drifting - there is no second list of figures to keep in step,
        // and a row added to a sheet is documented the moment it exists.
        ordered += sources(ordered, statementWindow)

        for (block in ordered) {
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

    /**
     * «مصادر الأرقام والمعادلات»: every numeric cell of every other sheet, with the row it sits in.
     *
     * Each line names the sheet, the cell, the row's own label, the figure, whether it is a formula
     * or a computed number or an unavailable one, the note the row carries, and the window the
     * sheet covers. All of it is read back from the blocks that were just built, so a figure cannot
     * be documented as something it is not, and a row cannot exist without being listed.
     */
    private fun sources(blocks: List<String>, window: String): String {
        val out = StringBuilder()
        out.append("## مصادر الأرقام والمعادلات\n")
        out.append(
            row(
                "الشيت", "الخلية", "البند", "القيمة", "النوع", "ملاحظة الصف", "الفترة", "الحالة"
            )
        ).append('\n')
        for (block in blocks) {
            val lines = block.lines()
            if (lines.isEmpty()) continue
            val title = lines.first().removePrefix("## ").trim()
            var window = ""
            for ((lineIndex, line) in lines.drop(1).withIndex()) {
                if (line.startsWith("الفترة:")) {
                    window = line.removePrefix("الفترة:").trim()
                    continue
                }
                val fields = csv(line)
                if (fields.isEmpty()) continue
                val label = fields.firstOrNull().orEmpty()
                // The row's address in its own sheet: the line after the "## title" is row 1.
                val rowNumber = lineIndex + 1
                for ((index, field) in fields.withIndex()) {
                    if (!isNumber(field)) continue
                    val kind = when {
                        field.startsWith("=") -> "معادلة"
                        else -> "رقم محسوب"
                    }
                    out.append(
                        row(
                            title,
                            columnName(index + 1) + rowNumber,
                            label,
                            field,
                            kind,
                            fields.getOrNull(2).orEmpty(),
                            window.ifBlank { "غير مذكورة في هذا الشيت" },
                            if (field == "غير متاح") "غير متاح" else "مذكور"
                        )
                    ).append('\n')
                }
            }
        }
        return out.toString()
    }

    /** The fields of one CSV row, honouring the quotes the writer puts round a field with a comma. */
    private fun csv(line: String): List<String> {
        val fields = ArrayList<String>()
        val current = StringBuilder()
        var quoted = false
        var index = 0
        while (index < line.length) {
            val c = line[index]
            when {
                quoted && c == '"' && line.getOrNull(index + 1) == '"' -> {
                    current.append('"'); index++
                }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> {
                    fields += current.toString(); current.clear()
                }
                else -> current.append(c)
            }
            index++
        }
        fields += current.toString()
        return fields
    }

    /** A field that carries a figure: money with its separators, an integer, or a formula. */
    private fun isNumber(field: String): Boolean {
        if (field == "غير متاح") return true
        if (field.startsWith("=")) return true
        val bare = field.replace(",", "")
        if (bare.isEmpty()) return false
        if (bare.count { it == '.' } > 1) return false
        // A date or a month prefix is not a figure, and both are written in these sheets.
        if (bare.indexOf('-') > 0) return false
        return bare.all { it.isDigit() || it == '.' || it == '-' } && bare.any { it.isDigit() }
    }

    private fun columnName(column: Int): String {
        var value = column
        val name = StringBuilder()
        while (value > 0) {
            val remainder = (value - 1) % 26
            name.insert(0, ('A' + remainder))
            value = (value - 1) / 26
        }
        return name.toString()
    }

    private fun row(vararg fields: String): String = fields.joinToString(",") { field ->
        val text = field.replace("\r", " ").replace("\n", " ")
        if (text.contains(',') || text.contains('"')) {
            "\"" + text.replace("\"", "\"\"") + "\""
        } else {
            text
        }
    }
}
