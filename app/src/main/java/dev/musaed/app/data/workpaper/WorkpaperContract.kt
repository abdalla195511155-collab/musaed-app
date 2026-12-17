package dev.musaed.app.data.workpaper

import dev.musaed.app.data.extract.WorkbookWriter
import dev.musaed.app.data.reconcile.Money

/**
 * What a finance skill's workbook has to contain before the app hands it over.
 *
 * The model writes the body of a workbook, and until now nothing in the app asked for a workpaper:
 * a terse model produced a terse file and the polish pass made it tidy. Measured against Claude's
 * own workbooks for the same skills, ours came out a single sheet of seven to thirty-three rows
 * where the reference is four sheets and ninety-nine, or four sheets and a thousand and
 * twenty-seven. The difference is not tidiness, it is the work: the whole population written out,
 * the exceptions separated, the notes that say what was done.
 *
 * So each skill gets a shape, taken from the reference file rather than invented, and a body that
 * does not meet it is refused: nothing is written, and the model is told exactly what is missing so
 * it can send the same file again inside the same turn. Same principle as the error guard - the app
 * does not hand over a file that is not a workpaper.
 */
data class WorkpaperContract(
    /** The skill this contract belongs to, as the model sees it. */
    val skill: String,
    /** Other names the same skill is offered under, such as its Arabic name. */
    val aliases: List<String> = emptyList(),
    /**
     * Where this shape came from, said plainly because the two sources are not equal.
     *
     * A shape measured from Claude's own workbook for the skill is evidence. A shape read off the
     * skill's own SKILL.md is the skill's instruction, which is the next best thing and the only
     * source left for a skill with no reference file. Nothing here is invented, and the difference
     * is written down so it can be checked.
     */
    val source: String = "",
    /** The sheets the workpaper must have, in the order the reference has them. */
    val sheets: List<SheetRule>,
    /** The least number of data rows the whole workpaper must carry. */
    val minRows: Int,
    /** The workpaper must state its period, in a cell that says so. */
    val needsPeriod: Boolean = true,
    /** The workpaper must name the source it was built from. */
    val needsSource: Boolean = true,
    /** The workpaper must carry a check row: a total that proves the parts add up. */
    val needsCheckRow: Boolean = true,
    /**
     * The entry sheet must be formulas pointing at the analysis sheet, not pasted values.
     *
     * The reference's own words: change a line in the analysis and the entry updates itself. It is
     * the most visible difference between a workpaper and a table of numbers.
     */
    val needsFormulas: Boolean = false,
    /**
     * The analytical steps the workpaper must have performed.
     *
     * Shape is not the whole of the work. Claude recalculated accumulated depreciation from each
     * asset's in-service date and reported the three assets that do not agree, 87,000 in total; our
     * run posted a correct journal and never performed that test, so the finding was missing from
     * the answer. A step left to the model's judgement is a step that goes missing, so it is a
     * requirement here like the sheets are.
     */
    val analyses: List<AnalysisRule> = emptyList(),
    /**
     * The populations this workpaper has to cover, counted from the source by the app.
     *
     * Shape is not population. A workbook can have every sheet, every column and a check row that
     * adds up and still cover a tenth of the rows it claims to: one run took 115 of the 1,350
     * postings in the period because the model decided the ledger was a single account, and the
     * statement totals came out exact, so nothing in the shape could see it. Where the app holds
     * the source, it counts the rows itself and compares.
     */
    val populations: List<PopulationRule> = emptyList(),
    /**
     * Facts the workbook has to hold about itself, checked on the sheet rather than trusted.
     *
     * Population says the rows are all there. These say the rows are consistent: every statement
     * row says what happened to it, and the running balance moves by the amount beside it. A sheet
     * of plausible numbers with a broken chain is a transcription, not a statement.
     */
    val integrity: List<IntegrityRule> = emptyList()
) {

    /**
     * One such fact.
     *
     * [kind] decides what is counted: a status on every row, or a balance chain that adds up.
     */
    data class IntegrityRule(
        val id: String,
        val sheetNames: List<String>,
        val kind: Kind
    ) {
        enum class Kind {
            /** Every row carries a status: matched, or not, and never blank. */
            EVERY_ROW_TYPED,

            /** Each row's balance moves by the amount on that row, within a cent. */
            BALANCE_CHAIN
        }
    }

    /**
     * One population, and the sheets that have to carry all of it.
     *
     * [kind] says which source is counted - the ledger, the statement, the expense sheet - because
     * a reconciliation has two populations and comparing either one to the wrong count is worse
     * than not checking at all.
     */
    data class PopulationRule(
        val kind: SourcePopulation.Kind,
        /** The sheets that carry the population. */
        val sheetNames: List<String>,
        /** What one row is, in the words of the refusal: "postings", "movements". */
        val label: String
    )

    /**
     * One analytical step, and what the workpaper has to show for having done it.
     *
     * [comparedRows] is the number of rows that must carry two numbers side by side: a table of the
     * figures the step compared, not a sentence saying the step was done.
     */
    data class AnalysisRule(
        val id: String,
        val requirement: String,
        /**
         * The skill's own sentence, quoted. The app enforces what the skill says, not a paraphrase
         * of it: the refusal shows the model - and the user - the line it came from.
         */
        val quote: String,
        val sheetNames: List<String>,
        /** Any one of these says the step is in the workpaper. */
        val words: List<String>
    )

    /**
     * One sheet of the workpaper.
     *
     * [names] are the names the reference uses, in Arabic and in English, because the model may
     * answer in either language. A sheet matches when its name contains one of them.
     */
    data class SheetRule(
        val names: List<String>,
        val minRows: Int = 1,
        /** A sheet the workpaper cannot do without. An optional sheet is reported, not refused. */
        val required: Boolean = true,
        /**
         * What the sheet holds, said to the model before it writes.
         *
         * A sheet list alone gets the count right and the content wrong: five sheets of the wrong
         * five things is not the reference's workbook. This is the sentence that tells the model
         * what the reference puts in each one.
         */
        val holds: String = "",
        /**
         * The columns the sheet carries, one group per column, each group the words that name it.
         *
         * Only declared where the reference's own header row was measured: a column invented from
         * prose would refuse a correct sheet that named it differently.
         */
        val columns: List<List<String>> = emptyList(),
        /** The sheet a reader checks first: the summary the whole file is read through. */
        val summary: Boolean = false
    ) {
        fun matches(sheetName: String): Boolean {
            val name = sheetName.trim().lowercase()
            return names.any { name.contains(it.trim().lowercase()) }
        }
    }

    /**
     * The shape, in the words the model reads before it writes.
     *
     * The refusal is the backstop; this is what keeps the first attempt right, so a workpaper does
     * not cost two rounds of output tokens.
     */
    fun brief(): String = buildString {
        append("## Workpaper shape for this skill\n")
        append("This is the app's standard for the skill, not a suggestion: a workbook that does ")
        append("not match it is refused and nothing is written.\n")
        append("The workbook you hand over with write_file has ")
        append("${sheets.size} sheets, in this order:\n")
        sheets.forEachIndexed { index, rule ->
            append("${index + 1}. ${rule.names.first()}")
            if (rule.summary) append(" - the summary sheet, the figures a reader checks first")
            if (rule.minRows > 1) append(" (at least ${rule.minRows} rows)")
            append('\n')
            if (rule.holds.isNotBlank()) append("   holds: ${rule.holds}\n")
            if (rule.columns.isNotEmpty()) {
                append("   columns: ")
                append(rule.columns.joinToString(" | ") { group -> group.first() })
                append('\n')
            }
        }
        if (minRows > 0) append("In all, at least $minRows rows. ")
        append("Each sheet opens on its own line as ")
        append("\"## name\", a title block above the header as \"@ label: value\", a total row as ")
        append("\"!!label\". ")
        if (needsPeriod) append("State the period. ")
        if (needsSource) append("Name the source file. ")
        if (needsCheckRow) {
            append("Include a check row that proves the parts add up. ")
        }
        if (needsFormulas) {
            append("Every line of the entry is a formula pointing at the analysis sheet ")
            append("(='تحليل الكشف'!B6), the totals are =SUM over those lines, and the check row ")
            append("must visibly break if a figure is typed wrong. ")
        }
        if (analyses.isNotEmpty()) {
            append("The work is not only the posting: ")
            analyses.forEach { rule -> append("${rule.requirement} (${rule.quote}) ") }
        }
        append("Write the whole population out, row by row, not a summary of it.")
    }

    /**
     * What the deliverable is, in one sentence a refusal can say.
     *
     * A refusal that only names the missing sheet invites the same working files again: on the run
     * of fcceda0 the model offered one intermediate sheet per input file, «gl_sep» and then
     * «statement_sep», three times, and nothing said that the workbook owed is the deliverable
     * built from those files rather than the files themselves.
     */
    fun deliverable(declared: DeclaredShape? = null): String {
        val names = if (declared != null && !declared.isEmpty) declared.sheets.map { it.name }
        else sheets.map { it.names.first() }
        return "The sheets you sent are your working files, not the deliverable. The workbook owed " +
            "here is one workbook holding these sheets, in this order: " +
            names.joinToString("، ") { "«$it»" } +
            ". Build it from the working files - a sheet per input file is not that workbook."
    }

    /**
     * What a body got wrong, in words the model can act on. Empty when the body meets the shape.
     *
     * Internal because the sheet type it reads is: a caller outside this module has no business
     * holding one, and the compiler refuses to expose it through a public function.
     */
    /**
     * What is wrong with a workbook, in words the model can act on. Empty when it meets the shape.
     *
     * The rules themselves live in [WorkpaperGate], because the app's own writer is not the only
     * thing that produces a workbook: a script can write one straight to disk, and it has to meet
     * the same shape. Both routes measure the file into [SheetFacts] and come through the gate, so
     * a rule cannot be enforced on one route and forgotten on the other.
     */
    internal fun problems(
        sheets: List<WorkbookWriter.Sheet>,
        sources: List<SourcePopulation> = emptyList(),
        declared: DeclaredShape? = null
    ): List<String> = WorkpaperGate.problems(this, sheets.map { factsOf(it) }, sources, declared)

    /** One sheet, measured: what the rules need to know about it. */
    internal fun factsOf(sheet: WorkbookWriter.Sheet): SheetFacts {
        val rows = sheet.rows.filter { row -> row.cells.any { it.isNotBlank() } }
        val statusAt = sheet.columns.indexOfFirst { column ->
            STATUS_WORDS.any { column.header.contains(it, ignoreCase = true) }
        }
        val balanceAt = sheet.columns.indexOfFirst { column ->
            BALANCE_WORDS.any { column.header.contains(it, ignoreCase = true) }
        }
        val debitAt = sheet.columns.indexOfFirst { column ->
            DEBIT_WORDS.any { column.header.contains(it, ignoreCase = true) }
        }
        val creditAt = sheet.columns.indexOfFirst { column ->
            CREDIT_WORDS.any { column.header.contains(it, ignoreCase = true) }
        }
        // The running balance moves by the amount on the row. Which side of the sheet the amount
        // is printed on is the sheet's own convention, not a break: his bank statement prints a
        // deposit in the credit column and a withdrawal in the debit column, and its balance moves
        // by their difference the other way round from the ledger's convention, so a rule that
        // insisted on one direction called all 599 of his rows a break. What must hold is the size
        // of the move: a row that is missing, doubled or mistyped changes it.
        val netAt = sheet.columns.indexOfFirst { column ->
            NET_WORDS.any { column.header.contains(it, ignoreCase = true) }
        }
        var chainChecked = 0
        var chainBreaks = 0
        if (balanceAt >= 0 && (netAt >= 0 || debitAt >= 0 || creditAt >= 0)) {
            // The amount beside a balance belongs to the row above it in the layout the app itself
            // writes: his statement is newest first, and the balance printed on a row is the one
            // after that row's transaction, so balance(above) minus amount(above) is balance(this).
            // An ascending sheet puts the amount on the row it moves instead, so both are accepted
            // and the size of the move is what has to hold.
            fun amountOf(index: Int): Double? {
                if (index < 0) return null
                if (netAt >= 0) return number(rows[index].cells.getOrNull(netAt))
                val debit = number(rows[index].cells.getOrNull(debitAt)) ?: 0.0
                val credit = number(rows[index].cells.getOrNull(creditAt)) ?: 0.0
                return debit - credit
            }
            for (index in 1 until rows.size) {
                val previous = number(rows[index - 1].cells.getOrNull(balanceAt)) ?: break
                val current = number(rows[index].cells.getOrNull(balanceAt)) ?: break
                val beside = amountOf(index) ?: break
                val above = amountOf(index - 1)
                val moved = Math.abs(current - previous)
                chainChecked++
                val fits = Math.abs(moved - Math.abs(beside)) <= 0.011 ||
                    (above != null && Math.abs(moved - Math.abs(above)) <= 0.011)
                if (!fits) chainBreaks++
            }
        }
        return SheetFacts(
            name = sheet.name,
            rows = rows.size,
            headers = sheet.columns.map { it.header },
            title = sheet.title,
            text = sheet.columns.joinToString(" ") { it.header } + " " +
                rows.joinToString(" ") { row -> row.cells.joinToString(" ") },
            formulaFreeRows = rows.count { row -> row.cells.none { it.trimStart().startsWith("=") } },
            blankStatus = if (statusAt < 0) -1
            else rows.count { row -> row.cells.getOrNull(statusAt).isNullOrBlank() },
            chainChecked = chainChecked,
            chainBreaks = chainBreaks,
            debitSum = if (debitAt < 0) null else Money.round2(
                rows.sumOf { row -> number(row.cells.getOrNull(debitAt)) ?: 0.0 }
            ),
            creditSum = if (creditAt < 0) null else Money.round2(
                rows.sumOf { row -> number(row.cells.getOrNull(creditAt)) ?: 0.0 }
            ),
            hasCheckRow = rows.any { row ->
                row.kind == WorkbookWriter.RowKind.TOTAL ||
                    row.cells.any { cell -> CHECK_WORDS.any { cell.lowercase().contains(it) } }
            }
        )
    }

    /**
     * The rows that carry work. A band, a blank row and the header are not data; a note is.
     */
    private fun dataRows(sheet: WorkbookWriter.Sheet): Int =
        sheet.rows.count { row -> row.cells.any { it.isNotBlank() } }

    private fun number(cell: String?): Double? {
        if (cell == null) return null
        var text = cell.trim()
        if (text.isEmpty()) return null
        if (text.startsWith("=")) return null // a formula is checked when Excel evaluates it
        var negative = false
        if (text.startsWith("(") && text.endsWith(")")) {
            negative = true
            text = text.substring(1, text.length - 1)
        }
        text = text.replace(",", "").replace("٬", "").replace("\u00a0", "").trim()
        val value = text.toDoubleOrNull() ?: return null
        return if (negative) -value else value
    }

    companion object {
        private val STATUS_WORDS = listOf("الحالة", "المطابقة", "status", "match")
        private val BALANCE_WORDS = listOf("الرصيد", "رصيد", "balance")
        private val DEBIT_WORDS = listOf("مدين", "قبض", "debit")
        private val CREDIT_WORDS = listOf("دائن", "دفع", "credit")
        private val CHECK_WORDS = listOf("فحص", "الفرق", "check", "difference", "balance check", "مطابق")
        private val NET_WORDS = listOf("الصافي", "صافي", "net")
    }
}

/**
 * The shape of each finance skill's workbook, as measured from Claude's own file for that skill.
 *
 * Every finance skill has one, and each says where its shape came from.
 *
 * None of the eight skills sets a sheet count: their Output sections list deliverables, not tabs.
 * So this is the app's standard for the skill, not a rule the skill handed down, and it is derived
 * in one of two ways. Three shapes were measured from Claude's own workbook for that skill -
 * journal-entry and journal-entry-prep share one file, reconciliation and variance-analysis have
 * their own. The other four have no reference file in hand, so their shape is read off the
 * content sections the skill does have: the same pieces of work, arranged as sheets. A shape
 * invented from nothing would refuse correct work, so nothing here is invented, and the floors on
 * a section-derived shape are set low - the pieces must be there, the row counts are not the claim.
 */
object WorkpaperContracts {

    /**
     * journal-entry, measured from claude-journal-entry-ea41236d.xlsx with openpyxl.
     *
     * The reference is four sheets in this order, holding 38 / 28 / 16 / 17 rows - 99 in all - and
     * the rows of work in each are 23 entry lines, 21 analysed items, 13 accounts and 14 notes.
     * The floors here are those rows of work, not the reference's total: the difference is the
     * reference's title blocks, section headers and check rows, which this app's body language
     * writes as `@` title lines and `!!` totals rather than as table rows, so a faithful body would
     * be refused by a floor set on the total. Twenty-three lines is still four times what a terse
     * model produced for the same two files, which is the failure this exists to catch.
     *
     * The first sheet is the entry itself and is matched by its own name; the other three are
     * matched by what they are, because the model may title them slightly differently and a
     * near-miss name is not a missing sheet.
     */
    val JOURNAL_ENTRY = WorkpaperContract(
        skill = "journal-entry",
        aliases = listOf("journal-entry-prep", "قيد اليومية"),
        source = "measured: claude-journal-entry-ea41236d.xlsx",
        sheets = listOf(
            WorkpaperContract.SheetRule(
                names = listOf("قيد اليومية", "journal entry"),
                minRows = 23,
                holds = "the entry itself: every line a formula into the analysis sheet, the " +
                    "totals as SUM over those lines, and the check row under them",
                summary = true
            ),
            WorkpaperContract.SheetRule(names = listOf("تحليل الكشف", "تحليل", "analysis"), minRows = 21),
            WorkpaperContract.SheetRule(names = listOf("الحسابات المستخدمة", "الحسابات", "accounts"), minRows = 13),
            WorkpaperContract.SheetRule(names = listOf("ملاحظات ومراجعة", "ملاحظ", "notes", "review"), minRows = 14)
        ),
        minRows = 75,
        needsFormulas = true
    )

    /**
     * journal-entry-prep, the skill Claude actually ran for this work, and the same four sheets.
     *
     * Its extra requirement is the one that separates a posting from an audit: the accumulated
     * depreciation recalculated from each asset's months in service, the assets that do not agree,
     * and the total. Claude found three and 87,000 understated; a run that posts a correct journal
     * and skips the test answers a smaller question than the one asked.
     */
    val JOURNAL_ENTRY_PREP = WorkpaperContract(
        skill = "journal-entry-prep",
        aliases = listOf("قيد اليومية"),
        source = "measured: claude-journal-entry-ea41236d.xlsx (the same file: this is the skill " +
            "Claude ran for the work)",
        sheets = JOURNAL_ENTRY.sheets,
        minRows = JOURNAL_ENTRY.minRows,
        needsFormulas = true,
        analyses = listOf(
            WorkpaperContract.AnalysisRule(
                id = "accumulated depreciation",
                requirement = "run depreciation from the fixed asset register and verify each " +
                    "asset's useful life and method, naming the assets whose book figure does " +
                    "not agree with the months in service",
                quote = "«Run depreciation from the fixed asset register or schedule» and " +
                    "«Verify new additions are set up with correct useful life and method»",
                sheetNames = listOf("استهلاك", "الإهلاك", "depreciation"),
                words = listOf("متراكم", "accumulated", "الأصول الثابتة", "fixed asset")
            )
        )
    )

    /**
     * variance-analysis, measured from claude-8aaedaee.xlsx and completed from the skill itself.
     *
     * The reference is five sheets in this order: الملخص 17x7, التحليل الشهري 15x13, أعلى 10 13x5,
     * المصروفات 244x7, الميزانية 8x2. Every figure on the first three is a formula off the last two
     * - COUNTIF, SUMIF, SUMIFS, LARGE - so the workbook recalculates instead of carrying a pasted
     * summary, which is the difference between a workpaper and a tidy report.
     *
     * The sixth sheet, تفكيك التباين, is not in the reference: an expense workbook has no volume and
     * mix to decompose. It is the house standard for the step the skill describes, and it is where
     * the rule that already enforced the three-way decomposition now lands.
     */
    val VARIANCE_ANALYSIS = WorkpaperContract(
        skill = "variance-analysis",
        aliases = listOf("تحليل التباين", "تحليل الانحرافات"),
        source = "measured: claude-8aaedaee.xlsx (الملخص، التحليل الشهري، أعلى 10، المصروفات، " +
            "الميزانية), plus one sheet for the decomposition step the skill describes",
        sheets = listOf(
            WorkpaperContract.SheetRule(
                names = listOf("الملخص", "summary"),
                minRows = 3,
                holds = "one line per category: the count of movements, the total spent, the " +
                    "average movement, the annual budget, the variance against it and the share " +
                    "of the budget consumed",
                columns = listOf(
                    listOf("التصنيف", "category"),
                    listOf("إجمالي المصروف", "المصروف", "total"),
                    listOf("الميزانية", "budget"),
                    listOf("الفرق", "الانحراف", "variance")
                ),
                summary = true
            ),
            WorkpaperContract.SheetRule(
                names = listOf("تفكيك التباين", "تفكيك", "decomposition"),
                minRows = 4,
                holds = "one line per driver - volume, mix, price - each with its contribution, " +
                    "and the total they add up to"
            ),
            WorkpaperContract.SheetRule(
                names = listOf("التحليل الشهري", "شهري", "monthly"),
                minRows = 3,
                holds = "every category by month, twelve months across and the category total at " +
                    "the end, each cell a SUMIFS over the population"
            ),
            WorkpaperContract.SheetRule(
                names = listOf("أعلى 10", "أعلى", "top 10", "top"),
                minRows = 5,
                holds = "the ten largest movements with date, vendor, category, branch and amount"
            ),
            WorkpaperContract.SheetRule(
                names = listOf("المصروفات", "expenses"),
                minRows = 10,
                holds = "the whole expense population, one row per movement, nothing summarised " +
                    "away - every other sheet is built from this one",
                columns = listOf(
                    listOf("التاريخ", "date"),
                    listOf("المورد", "vendor"),
                    listOf("التصنيف", "category"),
                    listOf("المبلغ", "amount")
                )
            ),
            WorkpaperContract.SheetRule(
                names = listOf("الميزانية", "budget"),
                minRows = 3,
                holds = "the budget by category, the figure every variance is measured against",
                columns = listOf(
                    listOf("التصنيف", "category"),
                    listOf("الميزانية", "budget")
                )
            )
        ),
        minRows = 0,
        needsPeriod = false,
        needsSource = false,
        needsCheckRow = false,
        populations = listOf(
            WorkpaperContract.PopulationRule(
                kind = SourcePopulation.Kind.EXPENSE,
                sheetNames = listOf("المصروفات", "expenses"),
                label = "expense"
            )
        ),
        analyses = listOf(
            WorkpaperContract.AnalysisRule(
                id = "three-way decomposition",
                requirement = "decompose the variance into volume, mix and price as three separate " +
                    "lines with their contributions, and show that the three add up to the total",
                quote = "«Three-way decomposition (separating mix)» - Volume Effect, Price Effect, " +
                    "Mix Effect - and «Verification: Volume Effect + Price Effect = Total Variance»",
                sheetNames = listOf("تفكيك", "تباين", "decomposition", "variance"),
                // The mix line is the one that goes missing: a two-way split reconciles and still
                // loses it. The arithmetic is checked by check-variance.py, which reads any layout.
                words = listOf("المزيج", "mix")
            )
        )
    )

    /**
     * reconciliation, measured from claude-reconciliation-september-2026-26a82ce5.xlsx.
     *
     * Four sheets in this order: التسوية البنكية 39x3, دفتر الأستاذ 315x13, كشف البنك 641x9,
     * المطابقة اليومية 32x10. Until now this shape existed only in code - ReconcileReport built it -
     * so a reconciliation the model wrote itself was held to nothing. Now the same four sheets are
     * required of either route, which is also how the classification rule gets a sheet to land in.
     */
    val RECONCILIATION = WorkpaperContract(
        skill = "reconciliation",
        aliases = listOf("التسوية البنكية", "المطابقة"),
        source = "measured: claude-reconciliation-september-2026-26a82ce5.xlsx",
        sheets = listOf(
            WorkpaperContract.SheetRule(
                names = listOf("التسوية البنكية", "التسوية", "reconciliation"),
                minRows = 3,
                holds = "the balance per the bank, the balance per the ledger, the reconciling " +
                    "items between them and the check that the two sides agree",
                summary = true
            ),
            WorkpaperContract.SheetRule(
                names = listOf("دفتر الأستاذ", "ledger", "gl"),
                minRows = 5,
                holds = "the whole ledger population with debit, credit and running balance"
            ),
            WorkpaperContract.SheetRule(
                names = listOf("كشف البنك", "كشف", "bank statement", "statement"),
                minRows = 5,
                holds = "every statement line as it was extracted, with the running balance"
            ),
            WorkpaperContract.SheetRule(
                names = listOf("المطابقة اليومية", "المطابقة", "daily match", "matching"),
                minRows = 3,
                holds = "every day matched or not, and every unmatched item typed: a cheque in " +
                    "flight, a bank charge, a deposit in transit"
            )
        ),
        minRows = 0,
        needsPeriod = false,
        needsSource = false,
        needsCheckRow = false,
        integrity = listOf(
            // The status belongs to the ledger side, not the statement: a posting is matched or
            // it is not, and that is where Claude's own workbook carries it (the ledger sheet's
            // status column). Requiring it on the statement sheet refused the workbook the app
            // builds itself, which is how this was found.
            WorkpaperContract.IntegrityRule(
                id = "every posting typed",
                sheetNames = listOf("دفتر الأستاذ", "ledger", "gl"),
                kind = WorkpaperContract.IntegrityRule.Kind.EVERY_ROW_TYPED
            ),
            WorkpaperContract.IntegrityRule(
                id = "statement balance chain",
                sheetNames = listOf("كشف البنك", "statement"),
                kind = WorkpaperContract.IntegrityRule.Kind.BALANCE_CHAIN
            )
        ),
        populations = listOf(
            WorkpaperContract.PopulationRule(
                kind = SourcePopulation.Kind.LEDGER,
                sheetNames = listOf("دفتر الأستاذ", "ledger", "gl"),
                label = "posting"
            ),
            WorkpaperContract.PopulationRule(
                kind = SourcePopulation.Kind.STATEMENT,
                sheetNames = listOf("كشف البنك", "statement"),
                label = "statement"
            )
        ),
        analyses = listOf(
            WorkpaperContract.AnalysisRule(
                id = "unmatched classification",
                requirement = "classify every unmatched item by type - a cheque in flight, a bank " +
                    "charge, a deposit in transit - rather than only counting them",
                quote = "«Reconciling Item Categorization» - outstanding checks, deposits in " +
                    "transit, in-transit transactions - each with its expected resolution",
                // The classification may be shown on the summary - as the pending payments it
                // lists - or on the day-by-day sheet, and the app's own workbook puts it on the
                // summary. The rule reads every sheet named here, so either is a pass.
                sheetNames = listOf(
                    "المطابقة اليومية", "المطابقة", "daily", "unmatched",
                    "التسوية البنكية", "التسوية", "reconciliation"
                ),
                words = listOf("غير مطابق", "unmatched", "معلقة", "in transit")
            )
        )
    )

    /**
     * financial-statements: the formatted statement with its comparisons, the key metrics summary,
     * the material variances with investigation flags, and the follow-up questions for what is not
     * explained - the four deliverables §6 Output lists, arranged as sheets.
     *
     * No reference workbook for this skill is in hand, so this shape is read off the skill's own
     * content rather than measured, and the floors are set low on purpose: what is enforced is that
     * the four pieces are there, not how many rows each one takes.
     */
    val FINANCIAL_STATEMENTS = WorkpaperContract(
        skill = "financial-statements",
        aliases = listOf("قائمة الدخل", "القوائم المالية"),
        source = "house standard read off SKILL.md §6 Output, which lists four deliverables and sets "
            + "no sheet count",
        sheets = listOf(
            WorkpaperContract.SheetRule(
                names = listOf("قائمة الدخل", "الدخل", "income statement", "p&l"),
                minRows = 4,
                holds = "the statement itself, period by period, with the comparison column and " +
                    "the variance beside each line",
                summary = true
            ),
            WorkpaperContract.SheetRule(
                names = listOf("ملخص المؤشرات", "المؤشرات", "metrics"),
                minRows = 3,
                holds = "the key metrics: gross, operating and net margin, and the ratios the " +
                    "statement implies"
            ),
            WorkpaperContract.SheetRule(
                names = listOf("الانحرافات", "الانحراف", "variances"),
                minRows = 3,
                holds = "the material variances only, each flagged for investigation or not, " +
                    "with the reason where one is known"
            ),
            WorkpaperContract.SheetRule(
                names = listOf("أسئلة المتابعة", "المتابعة", "follow-up", "questions"),
                minRows = 2,
                holds = "the questions a reviewer would ask about the variances that are not " +
                    "explained"
            )
        ),
        minRows = 0
    )

    /**
     * sox-testing: control matrix, sample selections with the method, the testing workpaper, the
     * results, and the deficiency evaluation with remediation - the six deliverables §7 Output
     * lists, arranged as sheets.
     *
     * Section-derived, like the two below it: no reference workbook for this skill is in hand.
     */
    val SOX_TESTING = WorkpaperContract(
        skill = "sox-testing",
        aliases = listOf("اختبار الضوابط", "ضوابط sox"),
        source = "house standard read off SKILL.md §7 Output, which lists six deliverables and sets "
            + "no sheet count",
        sheets = listOf(
            WorkpaperContract.SheetRule(
                names = listOf("مصفوفة الضوابط", "الضوابط", "control matrix", "controls"),
                minRows = 4,
                holds = "one line per control: its id, the area it covers, the assertion, its " +
                    "type and frequency, the owner and the design conclusion",
                summary = true
            ),
            WorkpaperContract.SheetRule(
                names = listOf("اختيار العينة", "العينة", "sample"),
                minRows = 3,
                holds = "the population, the selection method, the sample size and the items " +
                    "picked, so the selection can be repeated"
            ),
            WorkpaperContract.SheetRule(
                names = listOf("ورقة الاختبار", "الاختبار", "testing workpaper", "test"),
                minRows = 4,
                holds = "the control, the test steps, the evidence inspected and the result for " +
                    "each sampled item"
            ),
            WorkpaperContract.SheetRule(
                names = listOf("نتائج الاختبار", "النتائج", "results"),
                minRows = 3,
                holds = "the exceptions found, the error rate and the conclusion on operating " +
                    "effectiveness"
            ),
            WorkpaperContract.SheetRule(
                names = listOf("القصور", "الإجراءات التصحيحية", "deficien", "remediation"),
                minRows = 2,
                holds = "each exception classified as a deficiency, significant deficiency or " +
                    "material weakness, with the remediation proposed"
            )
        ),
        minRows = 0
    )

    /**
     * close-management: the close status dashboard, the task sequencing with its dependency map
     * and critical path, and the metrics the close is tracked by - the skill's own sections,
     * arranged as sheets.
     *
     * Section-derived: no reference workbook for this skill is in hand.
     */
    val CLOSE_MANAGEMENT = WorkpaperContract(
        skill = "close-management",
        aliases = listOf("إغلاق الفترة", "الإغلاق الشهري", "month-end close"),
        source = "house standard read off SKILL.md's close dashboard, task sequencing and close "
            + "metrics sections, which set no sheet count",
        sheets = listOf(
            WorkpaperContract.SheetRule(
                names = listOf("لوحة حالة الإغلاق", "لوحة الحالة", "dashboard", "status"),
                minRows = 4,
                holds = "every close task with its close day, owner, status and due date, so the " +
                    "state of the close is one sheet",
                summary = true
            ),
            WorkpaperContract.SheetRule(
                names = listOf("خريطة التبعيات", "التبعيات", "dependenc", "critical path"),
                minRows = 3,
                holds = "which task depends on which, what each one blocks, and the critical path " +
                    "through them"
            ),
            WorkpaperContract.SheetRule(
                names = listOf("مؤشرات الإغلاق", "المؤشرات", "metrics"),
                minRows = 2,
                holds = "the close metrics over time: days to close, tasks open, aging of the " +
                    "oldest item"
            )
        ),
        minRows = 0
    )

    /**
     * audit-support: the scoping of significant accounts and their assertions, the sample
     * selection, the testing documentation, and the deficiency classification - the skill's own
     * sections, arranged as sheets.
     *
     * Section-derived: no reference workbook for this skill is in hand.
     */
    val AUDIT_SUPPORT = WorkpaperContract(
        skill = "audit-support",
        aliases = listOf("دعم المراجعة", "المراجعة الداخلية"),
        source = "house standard read off SKILL.md's scoping, sample selection, testing " +
            "documentation and deficiency sections, which set no sheet count",
        sheets = listOf(
            WorkpaperContract.SheetRule(
                names = listOf("نطاق الاختبار", "النطاق", "scope", "scoping"),
                minRows = 3,
                holds = "the significant accounts in scope, each one's relevant assertions, and " +
                    "whether design or operating effectiveness is being tested",
                summary = true
            ),
            WorkpaperContract.SheetRule(
                names = listOf("اختيار العينة", "العينة", "sample"),
                minRows = 3,
                holds = "the population, the method used to pick from it and the sample size with " +
                    "its basis"
            ),
            WorkpaperContract.SheetRule(
                names = listOf("ورقة العمل", "الاختبار", "workpaper", "testing"),
                minRows = 4,
                holds = "the control tested, the steps, the evidence kept and the result for each " +
                    "sampled item"
            ),
            WorkpaperContract.SheetRule(
                names = listOf("تصنيف القصور", "القصور", "deficien", "classification"),
                minRows = 2,
                holds = "every exception classified, the aggregation of them, and the conclusion " +
                    "each classification leads to"
            )
        ),
        minRows = 0
    )

    private val ALL = listOf(
        JOURNAL_ENTRY_PREP, JOURNAL_ENTRY, VARIANCE_ANALYSIS, RECONCILIATION,
        FINANCIAL_STATEMENTS, SOX_TESTING, CLOSE_MANAGEMENT, AUDIT_SUPPORT
    )

    /** The contract for a skill, by the name the model sees, or null when it has no measured shape. */
    fun of(skill: String?): WorkpaperContract? {
        val name = skill?.trim()?.lowercase() ?: return null
        if (name.isEmpty()) return null
        return ALL.firstOrNull { contract ->
            (listOf(contract.skill) + contract.aliases).any { alias ->
                val key = alias.trim().lowercase()
                name == key || name.contains(key) ||
                    (key.contains('-') && key.split('-').all { name.contains(it) })
            }
        }
    }
}
