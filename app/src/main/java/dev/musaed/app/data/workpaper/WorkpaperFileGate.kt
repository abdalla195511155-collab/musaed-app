package dev.musaed.app.data.workpaper

import dev.musaed.app.data.extract.TextExtraction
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
        sources: List<SourcePopulation> = emptyList()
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
        return WorkpaperGate.problems(contract, sheets.map { contract.factsOf(it) }, sources)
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
