package dev.musaed.app.data.workpaper

import dev.musaed.app.data.extract.TextExtraction
import dev.musaed.app.data.reconcile.Money
import dev.musaed.app.data.extract.WorkbookWriter
import java.io.File

/**
 * The gate on the file itself.
 *
 * The shape contract used to hang off `write_file`, which meant it held exactly one route. A run
 * wrote its workbook with a Python script instead - 181 lines, straight to disk - and the contract
 * was never handed the body: not a pass, no contact at all. The best file of that day came from the
 * route that went around the check.
 *
 * So the check moved here, to the bytes. Whatever wrote the workbook - the app's writer, a script,
 * or a tool added later - the file is opened, measured, and held to its skill's shape and its
 * population before it is listed as a result. A file that does not meet them is not delivered.
 */
object WorkpaperFileGate {

    /** The same ceiling the extractors work to. */
    private const val MAX_BYTES = 25L * 1024 * 1024

    /** The columns a table's totals are read from, the same words the workbook rules use. */
    private val DEBIT_WORDS = listOf("مدين", "debit")
    private val CREDIT_WORDS = listOf("دائن", "credit")

    /**
     * What is wrong with a produced workbook, in words the model can act on. Empty when it passes.
     *
     * [contract] is the skill's shape; null means no skill is in play and nothing is checked, which
     * is the same rule the writer follows. [sources] are the populations counted from the source
     * documents, and are empty when the app does not hold them.
     */
    fun problems(
        contract: WorkpaperContract?,
        file: File,
        sources: List<SourcePopulation> = emptyList(),
        declared: DeclaredShape? = null
    ): List<String> {
        if (contract == null) return emptyList()
        if (!file.isFile || file.length() > MAX_BYTES) return emptyList()
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return emptyList()
        val extraction = runCatching {
            TextExtraction.extract(bytes, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", file.name)
        }.getOrNull() ?: return emptyList()
        if (!extraction.isUsable || extraction.tables.isEmpty()) {
            return listOf(
                "the workbook «${file.name}» could not be read back, so it cannot be checked: " +
                    (extraction.reason ?: "nothing came out of it")
            )
        }
        val sheets = extraction.tables.map { table -> sheetOf(table) }
        return WorkpaperGate.problems(contract, sheets.map { contract.factsOf(it) }, sources, declared)
    }

    /**
     * The same rules applied to a CSV.
     *
     * A CSV is a single table: one header row and the rows under it, with no sheets and no
     * formatting. That is not an exemption - a skill whose workpaper is four sheets cannot be
     * delivered as one flat file by any route, so a CSV written for such a skill is refused here
     * for the same reason a one-sheet workbook is. What a CSV cannot be held to is formulas and
     * number formats, because it has none; those rules simply find nothing to check, which is the
     * truth rather than a pass.
     */
    fun problemsCsv(
        contract: WorkpaperContract?,
        file: File,
        sources: List<SourcePopulation> = emptyList(),
        declared: DeclaredShape? = null,
        /**
         * Whether the user's own request allowed a CSV.
         *
         * A skill's workpaper is an xlsx, and a refused workbook that comes back as a CSV is the
         * same walk-around in a different costume - it has happened twice. A different format is
         * allowed only when the request asked for one, and then it is measured as what it is.
         */
        allowCsv: Boolean = false
    ): List<String> {
        if (contract == null) return emptyList()
        if (!allowCsv) {
            return listOf(
                "the workbook was written as a CSV and the request did not ask for one: a " +
                    "skill's workpaper is an Excel file, and a flat file is not the same " +
                    "deliverable. Write it as xlsx, or ask the user whether a CSV is what he wants"
            )
        }
        if (!file.isFile || file.length() > MAX_BYTES) return emptyList()
        val text = runCatching { file.readText() }.getOrNull() ?: return emptyList()
        return problemsCsvText(contract, text, file.name, sources, declared, allowCsv = true)
    }

    /**
     * The same rules applied to a table that has not been written yet.
     *
     * A permitted CSV used to be saved the moment the format was allowed, so the permission was a
     * door with no room behind it: the rows, the population and the totals went unmeasured on the
     * route the model uses most. A CSV the request asked for is measured as the table it is - its
     * population against the source, its totals against the source, and the integrity rules that
     * mean anything for a flat table. What it cannot be held to is formulas and number formats,
     * because it has none.
     */
    fun problemsCsvText(
        contract: WorkpaperContract?,
        text: String,
        fileName: String,
        sources: List<SourcePopulation> = emptyList(),
        declared: DeclaredShape? = null,
        allowCsv: Boolean = false
    ): List<String> {
        if (contract == null) return emptyList()
        if (!allowCsv) {
            return listOf(
                "the workbook was written as a CSV and the request did not ask for one: a " +
                    "skill's workpaper is an Excel file, and a flat file is not the same " +
                    "deliverable. Write it as xlsx, or ask the user whether a CSV is what he wants"
            )
        }
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return listOf("the file «$fileName» is empty, so it holds no table")
        val header = lines.first().split(',').map { it.trim().trim('"') }
        val rows = lines.drop(1)
        val debitAt = header.indexOfFirst { column ->
            DEBIT_WORDS.any { column.contains(it, ignoreCase = true) }
        }
        val creditAt = header.indexOfFirst { column ->
            CREDIT_WORDS.any { column.contains(it, ignoreCase = true) }
        }
        fun cell(line: String, at: Int): String? =
            if (at < 0) null else line.split(',').getOrNull(at)?.trim()?.trim('"')
        fun amount(line: String, at: Int): Double =
            cell(line, at)?.replace(",", "")?.trim()?.toDoubleOrNull() ?: 0.0
        val facts = SheetFacts(
            name = fileName.substringBeforeLast('.'),
            rows = rows.size,
            headers = header,
            text = lines.joinToString(" "),
            hasCheckRow = lines.any { line ->
                listOf("فحص", "الفرق", "check", "difference").any { line.contains(it, ignoreCase = true) }
            },
            // The totals are the figures a short table is caught on, so a CSV carries them too.
            debitSum = if (debitAt < 0) null else Money.round2(rows.sumOf { amount(it, debitAt) }),
            creditSum = if (creditAt < 0) null else Money.round2(rows.sumOf { amount(it, creditAt) })
        )
        return WorkpaperGate.problems(contract, listOf(facts), sources, declared)
    }

    /**
     * One sheet of the file, in the shape the rules read.
     *
     * The first row of the table is taken as the header, because that is what a workbook written
     * by a script or by the app's writer both put there. Anything above it - a title block, a
     * period, a source - stays in the cells and is still read by the checks that look for words.
     */
    private fun sheetOf(table: dev.musaed.app.data.extract.ExtractionTable): WorkbookWriter.Sheet {
        // Cells are addressed from zero: row 0 is the header, the rows after it are the data.
        val header = (0 until table.columnCount).map { column ->
            table.cell(0, column)?.text.orEmpty()
        }
        val rows = (1 until table.rowCount).mapNotNull { row ->
            val cells = (0 until table.columnCount).map { column ->
                val cell = table.cell(row, column)
                // A formula reads as a formula, so the rules that ask "is this calculated" can
                // answer it on a workbook that was written to disk and read back.
                cell?.formula?.let { "=$it" } ?: cell?.text.orEmpty()
            }
            if (cells.all { it.isBlank() }) null else WorkbookWriter.Row(cells)
        }
        return WorkbookWriter.Sheet(
            name = table.name ?: "Sheet1",
            columns = header.map { WorkbookWriter.Column(it) },
            rows = rows
        )
    }
}
