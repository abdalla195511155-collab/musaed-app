package dev.musaed.app.data.workpaper

/**
 * What a produced workbook actually contains, measured from the file rather than trusted from the
 * body that was meant to produce it.
 *
 * This exists because a workbook reached the user through `run_python`: a script wrote the xlsx,
 * so `write_file` never saw the body and the shape contract was never asked. Not a pass - no
 * contact at all. The strongest file of that run came from the one route that went around the
 * check, which means the check was in the wrong place: it hung off a tool instead of off the file.
 *
 * So the facts are gathered wherever the file is written - in Kotlin for the app's own writer, in
 * the sandbox for a script's workbook - and every rule is applied to these facts, once, in
 * [WorkpaperGate]. A workbook that does not meet its skill's shape or its population is not listed
 * as a result, whoever wrote it.
 */
data class SheetFacts(
    val name: String,
    /** Rows that carry something. The header row is not one of them. */
    val rows: Int,
    /** The header row, one entry per column. */
    val headers: List<String>,
    /** The block above the table: period, source, method, and any note the writer put there. */
    val title: List<Pair<String, String>> = emptyList(),
    /** Every cell of the sheet, joined, for the checks that read words. */
    val text: String = "",
    /** Data rows with no formula at all, for the sheets that must be formulas into another. */
    val formulaFreeRows: Int = 0,
    /** Rows whose status cell is blank. -1 when the sheet has no status column. */
    val blankStatus: Int = -1,
    /** Consecutive balance pairs the file allowed to be checked. */
    val chainChecked: Int = 0,
    /** Of those, the ones whose balance does not move by the amount beside them. */
    val chainBreaks: Int = 0,
    /** Whether the sheet carries a total row or a check row. */
    val hasCheckRow: Boolean = false,
    /** The sum of the debit column and of the credit column, when the sheet has them. */
    val debitSum: Double? = null,
    val creditSum: Double? = null
) {
    fun mentions(words: List<String>): Boolean {
        val lower = text.lowercase()
        if (words.any { lower.contains(it) }) return true
        return title.any { (label, value) ->
            val pair = "$label $value".lowercase()
            words.any { pair.contains(it) }
        }
    }
}

/**
 * The rules, applied to facts.
 *
 * One implementation for every route: the app's writer gathers facts from the sheets it holds,
 * the sandbox gathers them from the workbook it wrote, and both come through here. [problems] on
 * the contract converts and calls this, so a rule cannot be enforced on one route and forgotten on
 * the other.
 */
object WorkpaperGate {

    /**
     * What the gate could not check, in words the model can act on.
     *
     * A reconciliation typed by hand with nothing attached is legitimate work, so an absent source
     * population must not refuse the workbook. It must not read as a pass either: the population
     * rules do not run when nothing was counted, and a result that says only "wrote it" is
     * indistinguishable from one where 3,000 postings were checked and found right. This is the
     * sentence that keeps those two apart, and it says what would make it checkable.
     */
    fun unchecked(contract: WorkpaperContract?, sources: List<SourcePopulation>): List<String> {
        if (contract == null) return emptyList()
        if (contract.populations.isEmpty()) return emptyList()
        if (sources.isNotEmpty()) return emptyList()
        val owed = contract.populations.joinToString(", ") { it.label }
        return listOf(
            "NOT CHECKED: no source population was available, so this workbook's population " +
                "($owed rows) was not compared with the files it is built from - only its shape " +
                "was. If the user attached the statement or the ledger, read it and write the " +
                "workbook from it, so the population can be counted."
        )
    }


    /**
     * What is wrong with a workbook, in words the model can act on. Empty when it meets its shape.
     *
     * [sources] are the populations counted from the source documents; empty means the app does not
     * hold the source, and the population rules are skipped rather than guessed.
     */
    fun problems(
        contract: WorkpaperContract,
        sheets: List<SheetFacts>,
        sources: List<SourcePopulation> = emptyList(),
        /**
         * The shape the request itself asked for, when it asked for one.
         *
         * When this is present its rules are checked in addition to the skill's, not instead of
         * them: the sheets the request named are required, and the skill's sheets are required
         * behind them. The facts-only rules below - population, totals, statement integrity - run
         * either way, because a request that omits a sheet must not be a way to escape the
         * arithmetic either.
         */
        declared: DeclaredShape? = null
    ): List<String> {
        val problems = ArrayList<String>()
        if (sheets.isEmpty()) return listOf("the workbook has no sheets")
        if (declared != null && !declared.isEmpty) {
            for (sheet in declared.sheets) {
                val wanted = DeclaredShape.normalise(sheet.name)
                val matched = sheets.firstOrNull { candidate ->
                    DeclaredShape.normalise(candidate.name).contains(wanted) ||
                        wanted.contains(DeclaredShape.normalise(candidate.name))
                }
                if (matched == null) {
                    problems += "the sheet «${sheet.name}» that the request asked for is missing: " +
                        "this workbook has " + sheets.joinToString("، ") { it.name }
                    continue
                }
                for (column in sheet.columns) {
                    val wantedColumn = DeclaredShape.normalise(column)
                    val found = matched.headers.any { header ->
                        val normal = DeclaredShape.normalise(header)
                        normal.contains(wantedColumn) || wantedColumn.contains(normal)
                    }
                    if (!found) {
                        problems += "«${matched.name}» has no «$column» column, and the request " +
                            "asked for one: its columns are " +
                            matched.headers.filter { it.isNotBlank() }.joinToString("، ")
                    }
                }
            }
        }
        // The request's own arrangement is checked IN ADDITION to the skill's, never instead of
        // it. This branch used to return here, and a request naming three sheets therefore took
        // the skill's four off the hook: a workbook holding only those three passed, which is how
        // a model wrote its own three-sheet file beside the app's seven-sheet one and handed that
        // over as the deliverable.
        val requestShape = declared != null && !declared.isEmpty
        for (rule in contract.sheets) {
            val matched = sheets.firstOrNull { sheet ->
                rule.names.any { sheet.name.trim().lowercase().contains(it.trim().lowercase()) }
            }
            if (matched == null) {
                if (rule.required) {
                    problems += "the sheet «${rule.names.first()}» is missing: this skill's " +
                        "workpaper has ${contract.sheets.size} sheets, and this one has " +
                        sheets.joinToString("، ") { it.name }
                }
                continue
            }
            if (matched.rows < rule.minRows) {
                problems += "«${matched.name}» has ${matched.rows} data rows and needs at least " +
                    rule.minRows
            }
            for (group in rule.columns) {
                val found = matched.headers.any { header ->
                    group.any { word -> header.contains(word, ignoreCase = true) }
                }
                if (!found) {
                    problems += "«${matched.name}» has no «${group.first()}» column: that sheet " +
                        "holds ${rule.holds}"
                }
            }
        }
        // The reference has its sheets in an order, and the order is part of the shape.
        val placed = contract.sheets.mapNotNull { rule ->
            val at = indexOfSheet(sheets, rule.names)
            if (at >= 0) rule to at else null
        }
        placed.zipWithNext().forEach { (first, second) ->
            if (second.second < first.second) {
                problems += "the sheets are out of order: «${sheets[second.second].name}» comes " +
                    "after «${sheets[first.second].name}», and this skill's workpaper has them as " +
                    contract.sheets.joinToString("، ") { it.names.first() }
            }
        }
        return factsProblems(contract, sheets, sources, problems, includeAnalyses = !requestShape)
    }

    /**
     * The rules about the figures rather than the arrangement: population, totals, statement
     * integrity. They apply whether the shape came from the request or from the skill.
     */
    /**
     * The first sheet a rule names, preferring a name the file uses exactly.
     *
     * The reconciliation contract calls its daily sheet «المطابقة اليومية» and accepts the short
     * «المطابقة» as well. A request is allowed to ask for a sheet called «المطابقة» of its own -
     * one row per statement row - and when both are in the workbook the short name belongs to the
     * request's sheet, not to the contract's daily one. Matching exactly first is what tells them
     * apart; matching on "contains" alone made the workbook look like it had its sheets out of
     * order when it had every one of them in the right place.
     */
    private fun indexOfSheet(sheets: List<SheetFacts>, names: List<String>): Int {
        val wanted = names.map { it.trim().lowercase() }
        // Score every sheet by the most specific name it matches, and prefer an exact name over a
        // name it merely contains. A short alias must never win over the long name it is a prefix
        // of: «المطابقة» is one of the daily sheet's names, so an exact-match-first rule handed the
        // request's own «المطابقة» sheet to the contract's daily rule and the workbook looked out
        // of order with every sheet present.
        var best = -1
        var bestScore = 0
        sheets.forEachIndexed { index, sheet ->
            val name = sheet.name.trim().lowercase()
            var score = 0
            for (word in wanted) {
                if (name == word) score = maxOf(score, 10_000 + word.length)
                else if (name.contains(word)) score = maxOf(score, word.length)
            }
            if (score > bestScore) {
                bestScore = score
                best = index
            }
        }
        return best
    }

    private fun factsProblems(
        contract: WorkpaperContract,
        sheets: List<SheetFacts>,
        sources: List<SourcePopulation>,
        problems: MutableList<String>,
        /**
         * The skill's analytical steps are skipped when the request stated its own shape: they name
         * the skill's sheets, and holding a request-shaped workbook to them would refuse the file
         * he asked for. The figures are still checked by population, totals and integrity.
         */
        includeAnalyses: Boolean
    ): List<String> {
        val total = sheets.sumOf { it.rows }
        if (total < contract.minRows) {
            problems += "the workpaper has $total data rows in all and needs at least " +
                "${contract.minRows}: write the whole population out, not a summary of it"
        }
        if (contract.needsPeriod && sheets.none { it.mentions(PERIOD_WORDS) }) {
            problems += "the period is not stated: a workpaper says which month or range it covers"
        }
        if (contract.needsSource && sheets.none { it.mentions(SOURCE_WORDS) }) {
            problems += "the source is not named: a workpaper says which file it was built from"
        }
        if (contract.needsFormulas) {
            val entry = sheets.first()
            if (entry.formulaFreeRows > 0) {
                problems += "the entry is pasted values: ${entry.formulaFreeRows} of ${entry.rows} " +
                    "lines carry no formula, and every line must point at the analysis sheet " +
                    "(='تحليل الكشف'!B6) with the totals as SUM formulas over those lines"
            }
        }
        for (rule in contract.integrity) {
            val sheet = sheets.firstOrNull { candidate ->
                rule.sheetNames.any { candidate.name.contains(it) }
            } ?: continue
            when (rule.kind) {
                WorkpaperContract.IntegrityRule.Kind.EVERY_ROW_TYPED -> {
                    if (sheet.blankStatus < 0) {
                        problems += "«${sheet.name}» has no status column: every row has to say " +
                            "whether it matched or not, and the header has to name that column"
                    } else if (sheet.blankStatus > 0) {
                        problems += "«${sheet.name}» has ${sheet.blankStatus} of ${sheet.rows} rows " +
                            "with no status: every row says whether it matched, and a blank one is " +
                            "a row nobody examined"
                    }
                }
                WorkpaperContract.IntegrityRule.Kind.BALANCE_CHAIN -> {
                    if (sheet.chainChecked > 0 && sheet.chainBreaks > 0) {
                        problems += "«${sheet.name}»'s balance does not run: ${sheet.chainBreaks} " +
                            "of ${sheet.chainChecked} rows move by something other than the amount " +
                            "beside them, so a row is missing, doubled or mistyped and the totals " +
                            "below it cannot be trusted"
                    }
                }
            }
        }
        for (rule in contract.populations) {
            val source = sources.firstOrNull { it.kind == rule.kind } ?: continue
            // The rule is about the source, not about a sheet name. A workbook that names its own
            // sheets - which a request is allowed to ask for - still has to carry every row of the
            // source somewhere, so when no sheet carries the skill's name, the sheet that holds the
            // most rows is the one claiming to be the population, and it is measured. Without this
            // the request's shape was a way to escape the population rule entirely.
            // A population rule is about the sheet that carries the population, never about a
            // summary, a monthly breakdown or a notes sheet: ten figures on a summary can never
            // cover three thousand postings, and holding one to the other refused a correct
            // workbook by construction. When the request named its own sheets, the sheet that
            // carries the amount columns is the one that claims the population, and it is the one
            // measured.
            val named = sheets.firstOrNull { candidate ->
                rule.sheetNames.any { candidate.name.contains(it) }
            }
            val carrying = sheets
                .filter { candidate -> !isDigest(candidate.name) && carriesAmounts(candidate) }
                .maxByOrNull { it.rows }
            // A request that named its own sheets still has to carry the population somewhere: if
            // no sheet carries the amounts, the largest sheet that is not a digest is the one that
            // claims to hold the work, and it is measured. Without this, declaring a shape was a
            // way to escape the population rule again.
            val sheet = named
                ?: carrying
                ?: sheets.filter { !isDigest(it.name) }.maxByOrNull { it.rows }
                ?: continue
            if (isDigest(sheet.name)) continue
            // Population and totals catch different failures, and the data showed it: a workbook
            // that is short by exactly one movement has the right sheet, the right columns and a
            // row count one off, and the figure that says so is the column total.
            // A column may print its side as negative - a credit column often does - so the
            // magnitude is what is compared. A missing movement changes the magnitude, which is
            // the failure this is for; a sign convention is not a wrong figure.
            source.debitTotal?.let { expected ->
                val got = sheet.debitSum
                if (got != null && !sameTotal(got, expected)) {
                    problems += "«${sheet.name}»'s debit total is ${money(got)} and the source " +
                        "«${source.name}» adds up to ${money(expected)}, a difference of " +
                        "${money(Math.abs(got - expected))}: the workbook does not carry the " +
                        "figures it claims to"
                }
            }
            source.creditTotal?.let { expected ->
                val got = sheet.creditSum
                if (got != null && !sameTotal(got, expected)) {
                    problems += "«${sheet.name}»'s credit total is ${money(got)} and the source " +
                        "«${source.name}» adds up to ${money(expected)}, a difference of " +
                        "${money(Math.abs(got - expected))}: the workbook does not carry the " +
                        "figures it claims to"
                }
            }
            // One row either way is the header: a header is not a posting. Anything further apart
            // is a population that was cut.
            if (sheet.rows >= source.rows - 1 && sheet.rows <= source.rows + 1) continue
            if (declaresNarrowing(sheet)) continue
            // The ledger is counted whole because the source is the whole file, not because the
            // period is unknown: the sentence used to say "no statement period could be read to
            // narrow it" in the same result that printed `period 01/09/2026 to 30/09/2026`, which
            // sent a reader looking for a parsing failure that had not happened.
            val counted = source.period?.let { " over $it" }
                ?: if (rule.kind == SourcePopulation.Kind.LEDGER) {
                    ", counted whole because the ledger file is the whole source"
                } else ""
            problems += "«${sheet.name}» has ${sheet.rows} ${rule.label} rows and the source " +
                "«${source.name}» holds ${source.rows}$counted: this workbook covers part of the " +
                "population. Build that sheet from the file itself rather than retyping it - " +
                "write_query, or reconcile_files for a reconciliation, writes the whole " +
                "population without you passing the rows through your own output. If the user " +
                "asked for a narrower population, say on the sheet which filter was used and how " +
                "many rows it left (${sheet.rows})"
        }
        for (rule in if (includeAnalyses) contract.analyses else emptyList()) {
            val candidates = sheets.filter { candidate ->
                rule.sheetNames.any { candidate.name.contains(it) }
            }
            if (candidates.isEmpty()) {
                problems += "the ${rule.id} step is missing. The skill says: ${rule.quote}"
                continue
            }
            if (rule.words.isNotEmpty() && candidates.none { it.mentions(rule.words) }) {
                problems += "the ${rule.id} step is not shown on " +
                    candidates.joinToString("، ") { "«${it.name}»" } +
                    ". The skill says: ${rule.quote}"
            }
        }
        if (contract.needsCheckRow && sheets.none { it.hasCheckRow }) {
            problems += "there is no check row: a total row that proves the parts add up to the " +
                "summary figure"
        }
        return problems
    }

    /**
     * True when the sheet says the population was narrowed, and with how many rows.
     *
     * A filter is allowed - a user may ask for one account - but it has to be on the sheet, with
     * its count, so the workbook states what it covers instead of leaving the reader to assume it
     * is everything.
     */
    /**
     * A sheet that summarises other sheets rather than carrying a population.
     *
     * A summary, a monthly breakdown or a notes sheet holds a handful of figures by design, and a
     * population rule applied to one of them refuses a correct workbook for being what it is.
     */
    private fun isDigest(name: String): Boolean {
        val lower = name.trim().lowercase()
        return DIGEST_WORDS.any { lower.contains(it) }
    }

    /** Whether a sheet carries the columns a population is counted in. */
    private fun carriesAmounts(sheet: SheetFacts): Boolean = sheet.headers.any { header ->
        AMOUNT_WORDS.any { header.contains(it, ignoreCase = true) }
    }

    private fun declaresNarrowing(sheet: SheetFacts): Boolean {
        val text = sheet.text + " " + sheet.title.joinToString(" ") { "${it.first} ${it.second}" }
        val lower = text.lowercase()
        if (NARROWING_WORDS.none { lower.contains(it) }) return false
        return listOf(sheet.rows - 1, sheet.rows, sheet.rows + 1).any { stated ->
            stated > 0 && Regex("(?<![0-9])$stated(?![0-9])").containsMatchIn(text)
        }
    }

    private fun sameTotal(got: Double, expected: Double): Boolean =
        Math.abs(got - expected) <= 0.011 || Math.abs(got + expected) <= 0.011

    private fun money(value: Double): String {
        val rounded = Math.round(value * 100.0) / 100.0
        return String.format(java.util.Locale.US, "%,.2f", rounded)
    }

    private val DIGEST_WORDS = listOf(
        "ملخص", "شهري", "ملاحظات", "تحليل", "summary", "monthly", "notes", "analysis"
    )
    private val AMOUNT_WORDS = listOf(
        "مدين", "دائن", "المبلغ", "مبلغ", "الرصيد", "رصيد", "الصافي",
        "debit", "credit", "amount", "balance", "net"
    )
    private val PERIOD_WORDS =
        listOf("الفترة", "فترة", "period", "month", "شهر", "لعام", "yyyy", "2026")
    private val SOURCE_WORDS = listOf("المصدر", "مصدر", "source", "من ملف", "من كشف", "based on")
    private val NARROWING_WORDS = listOf(
        "تصفية", "فلتر", "filter", "مقصور", "restricted to", "حساب واحد", "single account"
    )
}
