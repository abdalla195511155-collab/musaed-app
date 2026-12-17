package dev.musaed.app.data.workpaper

import dev.musaed.app.data.extract.WorkbookWriter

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
    val analyses: List<AnalysisRule> = emptyList()
) {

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
        val required: Boolean = true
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
        append("## Workpaper shape for this skill (measured from the reference file)\n")
        append("The workbook you hand over with write_file has ")
        append("${sheets.size} sheets, in this order:\n")
        sheets.forEachIndexed { index, rule ->
            append("${index + 1}. ${rule.names.first()}")
            if (rule.minRows > 1) append(" (at least ${rule.minRows} rows)")
            append('\n')
        }
        append("In all, at least $minRows rows. Each sheet opens on its own line as ")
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
     * What a body got wrong, in words the model can act on. Empty when the body meets the shape.
     *
     * Internal because the sheet type it reads is: a caller outside this module has no business
     * holding one, and the compiler refuses to expose it through a public function.
     */
    internal fun problems(sheets: List<WorkbookWriter.Sheet>): List<String> {
        val problems = ArrayList<String>()
        if (sheets.isEmpty()) return listOf("the workbook has no sheets")
        for (rule in this.sheets) {
            val matched = sheets.firstOrNull { rule.matches(it.name) }
            if (matched == null) {
                if (rule.required) {
                    problems += "the sheet «${rule.names.first()}» is missing: this skill's " +
                        "workpaper has ${this.sheets.size} sheets, and this one has " +
                        sheets.joinToString("، ") { it.name }
                }
                continue
            }
            val rows = dataRows(matched)
            if (rows < rule.minRows) {
                problems += "«${matched.name}» has $rows data rows and needs at least ${rule.minRows}"
            }
        }
        val total = sheets.sumOf { dataRows(it) }
        if (total < minRows) {
            problems += "the workpaper has $total data rows in all and needs at least $minRows: " +
                "write the whole population out, not a summary of it"
        }
        if (needsPeriod && !mentions(sheets, PERIOD_WORDS)) {
            problems += "the period is not stated: a workpaper says which month or range it covers"
        }
        if (needsSource && !mentions(sheets, SOURCE_WORDS)) {
            problems += "the source is not named: a workpaper says which file it was built from"
        }
        if (needsFormulas) {
            // Every line of the entry is a formula into the analysis sheet, and the totals are
            // SUM formulas over those lines: change a figure in the analysis and the entry and its
            // totals follow. A workpaper whose numbers are typed values is a different artefact -
            // it looks the same and cannot be checked.
            val entry = sheets.first()
            val lines = entry.rows.drop(1)
            val typed = lines.count { row -> row.cells.none { it.trimStart().startsWith("=") } }
            if (typed > 0) {
                problems += "the entry is pasted values: $typed of ${lines.size} lines carry no " +
                    "formula, and every line must point at the analysis sheet (='تحليل الكشف'!B6) " +
                    "with the totals as SUM formulas over those lines"
            }
        }
        for (rule in analyses) {
            val sheet = sheets.firstOrNull { candidate ->
                rule.sheetNames.any { candidate.name.contains(it) }
            }
            if (sheet == null) {
                problems += "the ${rule.id} step is missing. The skill says: ${rule.quote}"
                continue
            }
            // The column headers count as what the sheet shows: the words that say a figure is
            // the book one, the recalculated one or the difference live in the header row, which is
            // not among the rows.
            val body = sheet.columns.joinToString(" ") { it.header } + " " +
                sheet.rows.joinToString(" ") { row -> row.cells.joinToString(" ") }
            if (rule.words.isNotEmpty() && rule.words.none { body.contains(it) }) {
                problems += "the ${rule.id} step is not shown anywhere in «${sheet.name}». " +
                    "The skill says: ${rule.quote}"
            }
        }
        if (needsCheckRow && !hasCheckRow(sheets)) {
            problems += "there is no check row: a total row that proves the parts add up to the " +
                "summary figure"
        }
        return problems
    }

    /**
     * The rows that carry work. A band, a blank row and the header are not data; a note is.
     */
    private fun dataRows(sheet: WorkbookWriter.Sheet): Int =
        sheet.rows.count { row -> row.cells.any { it.isNotBlank() } }

    private fun mentions(sheets: List<WorkbookWriter.Sheet>, words: List<String>): Boolean =
        sheets.any { sheet ->
            // The title block is where a workpaper says its period and its source - "@ المصدر: ..."
            // above the header row - so a check that only read table rows would miss the very line
            // it is looking for.
            sheet.title.any { (label, value) -> holds(label, words) || holds(value, words) } ||
                sheet.rows.any { row -> row.cells.any { holds(it, words) } }
        }

    private fun holds(text: String, words: List<String>): Boolean {
        val lower = text.lowercase()
        return words.any { lower.contains(it) }
    }

    private fun hasCheckRow(sheets: List<WorkbookWriter.Sheet>): Boolean =
        sheets.any { sheet ->
            sheet.rows.any { row ->
                row.kind == WorkbookWriter.RowKind.TOTAL ||
                    row.cells.any { cell ->
                        val text = cell.lowercase()
                        CHECK_WORDS.any { text.contains(it) }
                    }
            }
        }

    companion object {
        private val PERIOD_WORDS = listOf("الفترة", "فترة", "period", "month", "شهر", "لعام", "yyyy", "2026")
        private val SOURCE_WORDS =
            listOf("المصدر", "مصدر", "source", "من ملف", "من كشف", "based on")
        private val CHECK_WORDS = listOf("فحص", "الفرق", "check", "difference", "balance check", "مطابق")
    }
}

/**
 * The shape of each finance skill's workbook, as measured from Claude's own file for that skill.
 *
 * Only a skill with a measured reference has a contract. A shape invented from the skill's prose
 * would refuse correct work, which is worse than no contract at all, so a skill without one is
 * written as before until its reference is in hand.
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
        sheets = listOf(
            WorkpaperContract.SheetRule(names = listOf("قيد اليومية", "journal entry"), minRows = 23),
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
     * variance-analysis, where the analytical step is the whole of the value.
     *
     * Claude split the variance into volume, mix and price. Ours merged volume and mix, the total
     * still reconciled, and the mix drag - the line that says which products moved the margin -
     * disappeared from the answer. No sheets are required here because this app's reference for the
     * skill's layout has not been measured; the decomposition is, and it is what goes missing.
     */
    val VARIANCE_ANALYSIS = WorkpaperContract(
        skill = "variance-analysis",
        aliases = listOf("تحليل التباين"),
        sheets = emptyList(),
        minRows = 0,
        needsPeriod = false,
        needsSource = false,
        needsCheckRow = false,
        analyses = listOf(
            WorkpaperContract.AnalysisRule(
                id = "three-way decomposition",
                requirement = "decompose the variance into volume, mix and price as three separate " +
                    "lines with their contributions, and show that the three add up to the total",
                quote = "«Three-way decomposition (separating mix)» - Volume Effect, Price Effect, " +
                    "Mix Effect - and «Verification: Volume Effect + Price Effect = Total Variance»",
                sheetNames = listOf("تباين", "variance", "تحليل"),
                // The mix line is the one that goes missing: a two-way split reconciles and still
                // loses it. The arithmetic is checked by check-variance.py, which reads any layout.
                words = listOf("المزيج", "mix")
            )
        )
    )

    /**
     * reconciliation, where an unmatched item is only useful once it is classified.
     *
     * A count of unmatched items says how many; the type says what to do about them - a cheque in
     * flight is timing, a bank charge is a missing entry, an unrecorded deposit is a customer
     * problem. The reference's own workbook carries that classification.
     */
    val RECONCILIATION = WorkpaperContract(
        skill = "reconciliation",
        aliases = listOf("التسوية البنكية", "المطابقة"),
        sheets = emptyList(),
        minRows = 0,
        needsPeriod = false,
        needsSource = false,
        needsCheckRow = false,
        analyses = listOf(
            WorkpaperContract.AnalysisRule(
                id = "unmatched classification",
                requirement = "classify every unmatched item by type - a cheque in flight, a bank " +
                    "charge, a deposit in transit - rather than only counting them",
                quote = "«Reconciling Item Categorization» - outstanding checks, deposits in " +
                    "transit, in-transit transactions - each with its expected resolution",
                sheetNames = listOf("المطابقة", "التسوية", "reconciliation", "unmatched"),
                words = listOf("غير مطابق", "unmatched", "معلقة", "in transit")
            )
        )
    )

    private val ALL = listOf(JOURNAL_ENTRY_PREP, JOURNAL_ENTRY, VARIANCE_ANALYSIS, RECONCILIATION)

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
