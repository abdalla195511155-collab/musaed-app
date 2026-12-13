package dev.musaed.app.data.scale

import dev.musaed.app.data.McpFailureKind

import java.io.File
import java.math.BigDecimal
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** A tool declaration, in the shape the provider needs. Kept here so this package stands alone. */
data class ToolDecl(
    val name: String,
    val description: String,
    val inputSchema: String,
    val readOnly: Boolean
)

/** One file the tools can read: the name the user sees and the bytes on disk. */
data class SourceFile(val name: String, val file: File)

/** The answer of a scale tool. [isError] is true only for a refusal or a failure, never for "0 rows". */
data class Answer(
    val text: String,
    val isError: Boolean = false,
    /**
     * What kind of nothing this answer is, when it is one: a file that is not there, a limit that
     * was refused, a filter that matched no row, a file that could not be saved.
     *
     * "0 rows" is not an error - the tool did its job and the answer is the count - but it is not
     * success either, and the row that draws it has to say so. That is the difference this field
     * carries: [isError] is what the model is told, this is what the user's row is drawn from.
     */
    val failure: McpFailureKind? = null,
    /** The exception or refusal behind [failure]. For diagnostics, never for a row. */
    val detail: String = ""
)

/**
 * The tools that let the model work on a file without ever being handed the file.
 *
 * This is the correction to the failure that started it: a statement and a ledger went into a
 * request as text, 95,000 characters of it, and the answer that came back had lost a sheet. At ten
 * times the size there is no prompt that survives, so the data stops travelling: the model asks for
 * a description, a page of rows, a count, a grouping, a join, or a file written from a filter, and
 * gets back numbers and paths. Every answer here is bounded by a named limit in [Limits], and every
 * refusal names the limit and the way round it.
 */
object ScaleTools {

    const val PROFILE = "profile_file"
    const val READ_ROWS = "read_rows"
    const val QUERY_ROWS = "query_rows"
    const val AGGREGATE = "aggregate_rows"
    const val JOIN = "join_rows"
    const val WRITE_QUERY = "write_query"
    const val WRITE_ROWS = "write_rows"
    const val PDF_PAGES = "pdf_pages"

    val names: List<String> = listOf(
        PROFILE, READ_ROWS, QUERY_ROWS, AGGREGATE, JOIN, WRITE_QUERY, WRITE_ROWS, PDF_PAGES
    )

    fun handles(name: String): Boolean = name in names

    // -----------------------------------------------------------------------------------------
    // Declarations
    // -----------------------------------------------------------------------------------------

    private const val FILE_PROPERTY =
        """"file":{"type":"string","description":"name of the file, as it was attached"}"""

    private const val SHEET_PROPERTY =
        """"sheet":{"type":"string","description":"workbook sheet name or number; the first sheet is used otherwise"}"""

    val declarations: List<ToolDecl> = listOf(
        ToolDecl(
            name = PROFILE,
            description = "Describe a file instead of reading it: byte size, sheet or page count, " +
                "row count, every column with its inferred type, blank count, distinct count, range, " +
                "and a five-row sample. A few hundred tokens whatever the file weighs. Call this " +
                "first, on any file, before anything else: it tells you which columns exist and " +
                "what is in them without carrying the data. Then use read_rows, query_rows, " +
                "aggregate_rows, join_rows and write_query, which read the file themselves.",
            inputSchema = """{"type":"object","properties":{$FILE_PROPERTY,$SHEET_PROPERTY},""" +
                """"required":["file"]}""",
            readOnly = true
        ),
        ToolDecl(
            name = READ_ROWS,
            description = "Read one page of rows from a file: at most ${Limits.PAGE_ROWS} rows, " +
                "starting at offset (1 is the first row). This is how a preview is asked for: a " +
                "range, never the whole file. The answer says which rows of how many you are looking " +
                "at and what offset comes next.",
            inputSchema = """{"type":"object","properties":{$FILE_PROPERTY,$SHEET_PROPERTY,""" +
                """"offset":{"type":"integer","description":"1-based first row to return, default 1"},""" +
                """"limit":{"type":"integer","description":"how many rows, at most ${Limits.PAGE_ROWS}"},""" +
                """"columns":{"type":"string","description":"comma-separated column names to return, default all"}},""" +
                """"required":["file"]}""",
            readOnly = true
        ),
        ToolDecl(
            name = QUERY_ROWS,
            description = "Filter a file and answer with the count and a page of the rows that " +
                "matched. The filter is written as conditions joined by `and`, for example " +
                "\"amount < 0 and date >= 2026-03-01 and description contains ATM\". Comparisons " +
                "are numeric for numbers, calendar for dates and case-insensitive for text. Use " +
                "this instead of reading rows and counting them yourself: the count is exact.",
            inputSchema = """{"type":"object","properties":{$FILE_PROPERTY,$SHEET_PROPERTY,""" +
                """"where":{"type":"string","description":"conditions joined by `and`, for example amount < 0 and account = 1001"},""" +
                """"order_by":{"type":"string","description":"a column, optionally followed by asc or desc"},""" +
                """"offset":{"type":"integer","description":"1-based first matching row, default 1"},""" +
                """"limit":{"type":"integer","description":"how many rows to return, at most ${Limits.PAGE_ROWS}"}},""" +
                """"required":["file"]}""",
            readOnly = true
        ),
        ToolDecl(
            name = AGGREGATE,
            description = "Group a file by one or more columns and answer with the groups and their " +
                "measures: count, sum, avg, min, max or countdistinct of a column. This is how a " +
                "total is computed: never add numbers up yourself from rows you read.",
            inputSchema = """{"type":"object","properties":{$FILE_PROPERTY,$SHEET_PROPERTY,""" +
                """"group_by":{"type":"string","description":"one or more column names, comma-separated"},""" +
                """"measure":{"type":"string","description":"count, or a function and a column such as `sum amount` or `countdistinct description`, comma-separated for more than one"},""" +
                """"where":{"type":"string","description":"conditions joined by `and`"},""" +
                """"limit":{"type":"integer","description":"how many groups to return, default ${Limits.GROUP_ROWS}"}},""" +
                """"required":["file"]}""",
            readOnly = true
        ),
        ToolDecl(
            name = JOIN,
            description = "Match two files on a key column and answer with how many rows matched on " +
                "each side, how many did not, and a few example pairs. Use this to prove two records " +
                "refer to the same thing; do not match keys yourself.",
            inputSchema = """{"type":"object","properties":{"left":{"type":"string","description":"name of the left file"},""" +
                """"right":{"type":"string","description":"name of the right file"},""" +
                """"on_left":{"type":"string","description":"key column in the left file"},""" +
                """"on_right":{"type":"string","description":"key column in the right file"},""" +
                """"sheet_left":{"type":"string","description":"sheet of the left workbook"},""" +
                """"sheet_right":{"type":"string","description":"sheet of the right workbook"},""" +
                """"how":{"type":"string","enum":["inner","left"],"description":"left keeps unmatched left rows in the sample"}},""" +
                """"required":["left","right","on_left","on_right"]}""",
            readOnly = true
        ),
        ToolDecl(
            name = WRITE_QUERY,
            description = "Write a file from a filter over another file, streaming, and answer with " +
                "the row count and the file name. This is how an output is produced: the rows never " +
                "pass through you. A workbook keeps numbers as numbers and dates as dates, with a " +
                "frozen header, an autofilter and column widths.",
            inputSchema = """{"type":"object","properties":{$FILE_PROPERTY,$SHEET_PROPERTY,""" +
                """"name":{"type":"string","description":"file name to write, without extension"},""" +
                """"format":{"type":"string","enum":["csv","xlsx"],"description":"csv or xlsx, default xlsx"},""" +
                """"where":{"type":"string","description":"conditions joined by `and`; empty writes every row"},""" +
                """"order_by":{"type":"string","description":"a column, optionally followed by asc or desc"},""" +
                """"columns":{"type":"string","description":"comma-separated column names to write, default all"},""" +
                """"sheet_name":{"type":"string","description":"name of the sheet in the written workbook"}},""" +
                """"required":["file","name"]}""",
            readOnly = false
        ),
        ToolDecl(
            name = WRITE_ROWS,
            description = "Write a workbook from rows you have already worked out. Give it a sheet " +
                "name, a header row, and the rows themselves; it writes an .xlsx with one sheet per " +
                "block and puts it in the user's Files. Use it when the table is the answer: figures " +
                "you computed, a reconciliation, a list the user will open in a spreadsheet. Do not " +
                "use it to copy a file's contents unchanged - read the file instead. A cell is " +
                "written as the kind of value it is: a number as a number so it can be summed, a date " +
                "as a date, a formula as a formula. It draws a fixed set of styles - header, totals, " +
                "title, subtitle, label, note, flag, link - with column widths, a freeze cell and a " +
                "right-to-left sheet. It does not set row heights, borders, merged cells or a number " +
                "format of your choosing, and it has no colour outside its palette; when the user " +
                "needs those, run_python with openpyxl does it.",
            inputSchema = """{"type":"object","properties":""" +
                """{"name":{"type":"string","description":"file name to write, without extension"},""" +
                """"sheets":{"type":"array","description":"one entry per sheet, written in this order",""" +
                """"items":{"type":"object","properties":{""" +
                """"name":{"type":"string","description":"sheet name, up to 31 characters"},""" +
                """"title":{"type":"string","description":"optional title line above the header"},""" +
                """"subtitle":{"type":"string","description":"optional line under the title"},""" +
                """"rtl":{"type":"boolean","description":"right-to-left sheet, true by default"},""" +
                """"columns":{"type":"array","items":{"type":"string"},"description":"the header row"},""" +
                // The cell shapes are JSON examples inside a JSON string, so their quotes are
                // escaped. Left unescaped, the schema stops being JSON: the request body is built by
                // re-parsing this string, the parse throws before anything is sent, and the turn
                // ends having made no request at all. ToolSchemaTest parses every declaration.
                """"rows":{"type":"array","description":"the data rows. A row is an array of cells in """ +
                """column order. A cell is a number, a string, null, or one of """ +
                """{\"text\":\"...\"}, {\"number\":1234.5}, {\"money\":1234.5}, """ +
                """{\"date\":\"2026-11-30\"}, {\"formula\":\"='Sheet2'!D5\"}; any of them may """ +
                """add \"style\": one of header, total, title, subtitle, label, note, flag, link, text.",""" +
                """"items":{}},""" +
                """"total_row":{"type":"array","description":"optional last row, drawn bold on the totals fill","items":{}},""" +
                """"freeze_at":{"type":"string","description":"cell to freeze above and to the left of, e.g. A13"},""" +
                """"widths":{"type":"array","items":{"type":"number"},"description":"column widths in characters, one per column"}},""" +
                """"required":["rows"]}}},""" +
                """"required":["name","sheets"]}""",
            readOnly = false
        ),
        ToolDecl(
            name = PDF_PAGES,
            description = "Read a page range of a PDF: page numbers, the page count, and the text of " +
                "the pages asked for, at most ${Limits.PAGE_ROWS} pages at a time. A PDF is read by " +
                "page, never whole.",
            inputSchema = """{"type":"object","properties":{$FILE_PROPERTY,""" +
                """"from":{"type":"integer","description":"first page, 1-based"},""" +
                """"to":{"type":"integer","description":"last page, inclusive"},""" +
                """"chars":{"type":"integer","description":"characters of text per page, default 2000"}},""" +
                """"required":["file"]}""",
            readOnly = true
        )
    )

    // -----------------------------------------------------------------------------------------
    // Dispatch
    // -----------------------------------------------------------------------------------------

    /**
     * Runs one call. [lookup] finds a file by the name the model used; [artifacts] says where a
     * written file goes and returns the name the user will see.
     */
    fun run(
        tool: String,
        argumentsJson: String,
        lookup: (String) -> SourceFile?,
        /** Where a written file goes. Null when it could not be saved: a file that is not there is
         *  not a file the answer may claim, so the refusal comes back from the tool. */
        artifacts: (name: String, bytes: File, mime: String) -> String?,
        /**
         * The names the app can actually find. A refusal says them, so a name that came out one
         * dash or one extension short corrects itself instead of ending the run.
         */
        available: () -> List<String> = { emptyList() }
    ): Answer = try {
        when (tool) {
            PROFILE -> profile(argumentsJson, lookup)
            READ_ROWS -> readRows(argumentsJson, lookup)
            QUERY_ROWS -> query(argumentsJson, lookup)
            AGGREGATE -> aggregate(argumentsJson, lookup)
            JOIN -> join(argumentsJson, lookup)
            WRITE_QUERY -> writeQuery(argumentsJson, lookup, artifacts)
            WRITE_ROWS -> writeRows(argumentsJson, artifacts)
            PDF_PAGES -> pdfPages(argumentsJson, lookup)
            else -> Answer("Unknown tool $tool.", true, McpFailureKind.BAD_ARGUMENT)
        }
    } catch (missingFile: MissingFile) {
        notFound(missingFile.name, available()).copy(failure = McpFailureKind.NO_SUCH_FILE)
    } catch (refused: Refused) {
        // Every Refused here is about the shape of the request - a column that is not there, a
        // cell that is not a value - so the row says the arguments were the problem, not the file.
        Answer(refused.sentence, true, McpFailureKind.BAD_ARGUMENT)
    } catch (failure: OutOfMemoryError) {
        Answer(
            "Refused, and nothing was cut: the phone ran out of memory reading that file. " +
                "Send a smaller extract, or ask for a page of rows instead of the whole file.",
            true,
            McpFailureKind.LIMIT
        )
    } catch (failure: Exception) {
        // A failure here is the app's own, and saying which file it was reading is how a bug in
        // the reader gets blamed on the user's file. The exception goes to the diagnostics view,
        // where it can be read, and not into the sentence.
        Answer(
            "The file could not be read, and nothing was changed: the app failed while reading it, " +
                "which is a fault here and not something wrong with the file.",
            true,
            McpFailureKind.INTERNAL,
            "${failure.javaClass.simpleName}: ${failure.message ?: "no message"}"
        )
    }

    // -----------------------------------------------------------------------------------------
    // Tools
    // -----------------------------------------------------------------------------------------

    private fun profile(arguments: String, lookup: (String) -> SourceFile?): Answer {
        val name = Args.string(arguments, "file") ?: return missing("file")
        val sheet = Args.string(arguments, "sheet")
        val found = lookup(name) ?: throw MissingFile(name)
        val started = System.currentTimeMillis()
        // A PDF is pages, not rows, and this is the call the model is told to make first, on any
        // attached file - so it is asked about a PDF before it is asked about anything else. It
        // used to be refused here, and the refusal was right and the run never came back from it:
        // on 2026-12-13 the finance turn lost its first step, fell back to one page of rows, and
        // wrote no workbook. A PDF now gets the same shape of answer as a table - what it weighs,
        // how many pages, and the first page as the sample - which is what a description of a PDF
        // is, and it leaves pdf_pages as the way to read a page.
        if (Sources.kindOf(found.file, found.name) == "pdf") return pdfProfile(found, started)
        val profile = Sources.open(found.file, found.name, sheet).use { source ->
            FileProfile.of(source, found.name, found.file.length(), started)
        }
        return Answer(profile.text())
    }

    /**
     * The description of a PDF: what a table's profile says, counted in pages instead of rows.
     *
     * A description, not the document: the answer stays a few hundred tokens whatever the file
     * weighs, and the page text that is shown is one page, labelled as a sample.
     */
    private fun pdfProfile(found: SourceFile, started: Long): Answer {
        val first = PdfPages.read(found.file, 1, 1, PDF_PROFILE_CHARS)
        if (first.error != null) return Answer(first.error, true)
        val out = StringBuilder()
        out.append("file: ").append(found.name)
        out.append(" · ").append(grouped(found.file.length())).append(" bytes · pdf")
        out.append(" · pages ").append(grouped(first.pageCount.toLong()))
        out.append(" · profiled in ").append(System.currentTimeMillis() - started).append(" ms\n")
        val body = first.text.substringAfter("--- page 1 ---", "").trim()
        if (body.isEmpty()) {
            out.append("\npage 1 has no text layer, so there is nothing to sample.\n")
        } else {
            out.append("\nsample (page 1, cut at ").append(PDF_PROFILE_CHARS).append(" characters):\n")
            out.append(cut(body, PDF_PROFILE_CHARS)).append('\n')
        }
        out.append("\nThis is a description, not the document. Read it by page with pdf_pages: ")
        out.append("from 1 to ").append(minOf(PDF_PAGES_FIRST, first.pageCount))
        out.append(" is the first range.\n")
        return Answer(out.toString())
    }

    private fun readRows(arguments: String, lookup: (String) -> SourceFile?): Answer {
        val name = Args.string(arguments, "file") ?: return missing("file")
        val sheet = Args.string(arguments, "sheet")
        val offset = (Args.int(arguments, "offset") ?: 1).coerceAtLeast(1)
        val limit = (Args.int(arguments, "limit") ?: Limits.PAGE_ROWS).coerceIn(1, Limits.PAGE_ROWS)
        val wanted = Args.string(arguments, "columns")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        val found = lookup(name) ?: throw MissingFile(name)
        return Sources.open(found.file, found.name, sheet).use { source ->
            val columns = source.columns
            val indexes = wanted?.map { column ->
                Pass.columnIndex(columns, column) ?: return@use Answer(
                    "There is no column \"$column\". The columns are: " + columns.joinToString(", ") + ".",
                    true
                )
            } ?: columns.indices.toList()
            val page = Pass.page(source, emptyList(), emptyList(), offset, limit)
            if (page.rows.isEmpty()) {
                return@use Answer(
                    if (page.matched == 0L) {
                        "${found.name} has no data rows."
                    } else {
                        "Offset $offset is past the last row: ${found.name} has " +
                            "${grouped(page.matched)} data rows. Use an offset between 1 and " +
                            "${grouped(page.matched)}."
                    },
                    true
                )
            }
            val out = StringBuilder()
            out.append(found.name).append(" · rows ")
            out.append(grouped(page.rows.first().number)).append('-')
            out.append(grouped(page.rows.last().number)).append(" of ")
            out.append(grouped(page.matched))
            // The way to the rest of the file goes first. A 200-row page is longer than the
            // transcript ceiling, and a continuation line at the end was the first thing the cap
            // ate: the live run in 48973220397 failed on exactly that, after the model had
            // correctly asked for rows 2401 onward.
            val next = offset + page.rows.size
            if (next <= page.matched) out.append(" · next page: offset ").append(next)
            out.append('\n')
            out.append(indexes.joinToString(" | ") { cut(columns[it], 24) }).append('\n')
            page.rows.forEach { row ->
                out.append(row.number).append(" | ")
                out.append(indexes.joinToString(" | ") { cut(row.cell(it), Limits.CELL_CHARS) })
                out.append('\n')
            }
            Answer(capped(out.toString()))
        }
    }

    private fun query(arguments: String, lookup: (String) -> SourceFile?): Answer {
        val name = Args.string(arguments, "file") ?: return missing("file")
        val sheet = Args.string(arguments, "sheet")
        val where = Args.string(arguments, "where")
        val orderBy = Args.string(arguments, "order_by")
        val offset = (Args.int(arguments, "offset") ?: 1).coerceAtLeast(1)
        val limit = (Args.int(arguments, "limit") ?: Limits.PAGE_ROWS).coerceIn(1, Limits.PAGE_ROWS)
        val found = lookup(name) ?: throw MissingFile(name)
        return Sources.open(found.file, found.name, sheet).use { source ->
            val columns = source.columns
            val conditions = Pass.parseWhere(where, columns)
            val order = Pass.parseOrder(orderBy, columns)
            val page = Pass.page(source, conditions, order, offset, limit)
            val out = StringBuilder()
            out.append(grouped(page.scanned)).append(" rows read from ").append(found.name)
            out.append(" · ").append(grouped(page.matched)).append(" matched")
            if (!where.isNullOrBlank()) out.append(" `").append(where.trim()).append('`')
            val nextPage = offset + page.rows.size
            if (page.rows.isNotEmpty() && nextPage <= page.matched) {
                out.append(" · next page: offset ").append(nextPage)
            }
            out.append('\n')
            if (page.rows.isEmpty()) {
                out.append("No row matched, so there is nothing to show.")
                return@use Answer(out.toString(), failure = McpFailureKind.EMPTY)
            }
            out.append(columns.joinToString(" | ") { cut(it, 24) }).append('\n')
            page.rows.forEach { row ->
                out.append(row.number).append(" | ")
                out.append(row.cells.joinToString(" | ") { cut(it, Limits.CELL_CHARS) })
                out.append('\n')
            }
            out.append("showing ").append(page.rows.size).append(" of ")
            out.append(grouped(page.matched)).append(" matched rows\n")
            Answer(capped(out.toString()))
        }
    }

    private fun aggregate(arguments: String, lookup: (String) -> SourceFile?): Answer {
        val name = Args.string(arguments, "file") ?: return missing("file")
        val sheet = Args.string(arguments, "sheet")
        val groupBy = Args.string(arguments, "group_by")
        val measure = Args.string(arguments, "measure")
        val where = Args.string(arguments, "where")
        val limit = (Args.int(arguments, "limit") ?: Limits.GROUP_ROWS).coerceIn(1, Limits.GROUP_ROWS)
        val found = lookup(name) ?: throw MissingFile(name)
        return Sources.open(found.file, found.name, sheet).use { source ->
            val columns = source.columns
            val conditions = Pass.parseWhere(where, columns)
            val groupColumns = if (groupBy.isNullOrBlank()) emptyList() else groupBy.split(',')
                .map { it.trim() }.filter { it.isNotEmpty() }
                .map { column ->
                    Pass.columnIndex(columns, column) ?: throw Refused(
                        "Refused, and nothing was cut: group_by names \"$column\", which is not a " +
                            "column. The columns are: " + columns.joinToString(", ") + "."
                    )
                }
            val measures = Pass.parseMeasures(measure, columns)
            val result = Pass.aggregate(source, conditions, groupColumns, measures, Limits.GROUP_ROWS, limit)
            val out = StringBuilder()
            out.append(grouped(result.scanned)).append(" rows read from ").append(found.name)
            if (!where.isNullOrBlank()) out.append(" where ").append(where.trim())
            out.append(" · ").append(grouped(result.totalGroups)).append(" groups\n")
            if (result.groups.isEmpty()) {
                return@use Answer(out.append("No row matched.").toString(), failure = McpFailureKind.EMPTY)
            }
            val header = ArrayList<String>()
            groupColumns.forEach { header.add(columns[it]) }
            measures.forEach { header.add(if (it.column >= 0) "${it.function} ${it.name}" else it.function) }
            out.append(header.joinToString(" | ")).append('\n')
            result.groups.take(limit).forEach { group ->
                out.append((group.key + group.values).joinToString(" | ") { cut(it, 28) }).append('\n')
            }
            if (result.groups.size > limit) {
                out.append("showing the top $limit of ${grouped(result.totalGroups.toLong())} groups\n")
            }
            Answer(capped(out.toString()))
        }
    }

    private fun join(arguments: String, lookup: (String) -> SourceFile?): Answer {
        val leftName = Args.string(arguments, "left") ?: return missing("left")
        val rightName = Args.string(arguments, "right") ?: return missing("right")
        val onLeft = Args.string(arguments, "on_left") ?: return missing("on_left")
        val onRight = Args.string(arguments, "on_right") ?: return missing("on_right")
        val keepUnmatched = !Args.string(arguments, "how").equals("inner", ignoreCase = true)
        val left = lookup(leftName) ?: throw MissingFile(leftName)
        val right = lookup(rightName) ?: throw MissingFile(rightName)
        val leftSource = Sources.open(left.file, left.name, Args.string(arguments, "sheet_left"))
        val rightSource = Sources.open(right.file, right.name, Args.string(arguments, "sheet_right"))
        return leftSource.use { leftRows ->
            rightSource.use { rightRows ->
                val leftIndex = Pass.columnIndex(leftRows.columns, onLeft)
                    ?: return Answer(
                        "The left file has no column \"$onLeft\". Its columns are: " +
                            leftRows.columns.joinToString(", ") + ".",
                        true
                    )
                val rightIndex = Pass.columnIndex(rightRows.columns, onRight)
                    ?: return Answer(
                        "The right file has no column \"$onRight\". Its columns are: " +
                            rightRows.columns.joinToString(", ") + ".",
                        true
                    )
                val result = Pass.join(leftRows, rightRows, leftIndex, rightIndex, keepUnmatched)
                val out = StringBuilder()
                out.append("left ").append(grouped(result.leftRows)).append(" rows · right ")
                    .append(grouped(result.rightRows)).append(" rows\n")
                out.append("matched ").append(grouped(result.matchedLeft)).append(" · left without a match ")
                    .append(grouped(result.unmatchedLeft)).append(" · right without a match ")
                    .append(grouped(result.rightOnly)).append('\n')
                if (result.sample.isNotEmpty()) {
                    out.append("example pairs (up to ${Limits.JOIN_SAMPLE}):\n")
                    result.sample.forEach { (leftRow, rightRow) ->
                        out.append("  ").append(leftRow.joinToString(" | ") { cut(it, 20) })
                        out.append("  <->  ")
                        out.append(if (rightRow.isEmpty()) "(no match)" else rightRow.joinToString(" | ") { cut(it, 20) })
                        out.append('\n')
                    }
                }
                Answer(
                    capped(out.toString()),
                    failure = if (result.matchedLeft == 0L) McpFailureKind.EMPTY else null
                )
            }
        }
    }

    /**
     * A workbook from rows the model composed: typed cells, formulas, several sheets.
     *
     * The value the model hands over decides the cell. A JSON number is a number cell, a date
     * object is a real date, a formula object is a formula. A string is always text, even when it
     * reads like a number: it is never converted, and the answer says how many cells that happened
     * to and where, because a figure stored as text cannot be summed and nobody reading the sheet
     * can tell it apart from one that can.
     */
    private fun writeRows(
        arguments: String,
        artifacts: (name: String, bytes: File, mime: String) -> String?
    ): Answer {
        val root = runCatching { Json.parseToJsonElement(arguments).jsonObject }.getOrNull()
            ?: return Answer("write_rows needs a JSON object with a name and a sheets array.", true)
        val outName = Args.string(arguments, "name") ?: return missing("name")
        val nodes = root["sheets"] as? JsonArray
            ?: return Answer("write_rows needs \"sheets\": an array with one entry per sheet.", true)
        if (nodes.isEmpty()) return Answer("write_rows needs at least one sheet.", true)
        if (nodes.size > MAX_SHEETS) return Answer(
            Limits.refusal(
                "one write_rows call writes at most $MAX_SHEETS sheets, and ${nodes.size} were asked for",
                "write the rest in a second call"
            ),
            true
        )

        val sheets = ArrayList<XlsxOut.SheetSpec>(nodes.size)
        val textFigures = ArrayList<String>()
        var cells = 0L
        var rows = 0L
        try {
            nodes.forEachIndexed { index, node ->
                val sheet = node as? JsonObject ?: throw Refused(
                    "Refused, and nothing was written: sheet ${index + 1} is not an object. " +
                        "Send each sheet as {\"name\": ..., \"columns\": [...], \"rows\": [...]}."
                )
                val name = (sheet["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    .ifBlank { "Sheet${index + 1}" }
                val columns = (sheet["columns"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
                if (columns.size > MAX_COLUMNS) throw Refused(
                    "Refused, and nothing was written: sheet \"$name\" has ${columns.size} columns " +
                        "and write_rows writes at most $MAX_COLUMNS."
                )
                // Row 1 is the header when the sheet has one, so a data row's number is one
                // higher than its index there. The answer names cells by that number, and naming
                // the row above the one that holds the figure sends the model to the wrong cell.
                val firstRow = if (columns.isEmpty()) 1 else 2
                val dataRows = (sheet["rows"] as? JsonArray)?.mapIndexed { rowIndex, rowNode ->
                    val rowCells = rowNode as? JsonArray ?: throw Refused(
                        "Refused, and nothing was written: row ${rowIndex + 1} of \"$name\" is not an " +
                            "array of cells."
                    )
                    rows++
                    cells += rowCells.size
                    rowCells.mapIndexed { column, cellNode ->
                        cellOf(cellNode, "$name!${XlsxOut.reference(column, rowIndex + firstRow)}", textFigures)
                    }
                } ?: emptyList()
                val total = (sheet["total_row"] as? JsonArray)?.mapIndexed { column, cellNode ->
                    cellOf(cellNode, "$name!total:${XlsxOut.reference(column, 1)}", textFigures)
                }
                sheets += XlsxOut.SheetSpec(
                    name = name,
                    title = (sheet["title"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    subtitle = (sheet["subtitle"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    columns = columns,
                    rows = dataRows,
                    totalRow = total,
                    rtl = (sheet["rtl"] as? JsonPrimitive)?.booleanOrNull ?: true,
                    freezeAt = (sheet["freeze_at"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    widths = (sheet["widths"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() }
                        ?: emptyList()
                )
            }
        } catch (refused: Refused) {
            return Answer(refused.sentence, true)
        }
        if (rows > Limits.WRITE_ROWS) return Answer(
            Limits.refusal(
                "one write_rows call writes at most ${grouped(Limits.WRITE_ROWS)} rows, and $rows were sent",
                "split the workbook, or write the part that is needed"
            ),
            true
        )

        val temp = File.createTempFile("musaed-rows-", ".xlsx")
        return try {
            val written = XlsxOut.writeBook(temp, sheets)
            val stored = artifacts(outName, temp, XLSX_MIME) ?: return Answer(
                "The workbook was built and could not be saved on this phone, so there is no file " +
                    "in Files. Tell the user it did not save rather than that it did.",
                true,
                McpFailureKind.SAVE_FAILED
            )
            val parts = mutableListOf<String>()
            parts += "Wrote $stored: ${sheets.size} sheet(s), ${grouped(written)} rows, " +
                "${grouped(cells)} cells. Numbers are stored as numbers, dates as dates and " +
                "formulas as formulas."
            if (textFigures.isNotEmpty()) {
                parts += "${textFigures.size} cell(s) arrived as text that reads like a number and " +
                    "were written as text (" + textFigures.take(3).joinToString(", ") +
                    (if (textFigures.size > 3) ", and more" else "") +
                    "). Send those as {\"number\": 1234.5} to have them stored as numbers."
            }
            parts += "It is in the Files screen under the assistant's outputs."
            Answer(parts.joinToString(" "))
        } catch (failure: Exception) {
            Answer(
                "The workbook could not be written: ${failure.message ?: failure.javaClass.simpleName}.",
                true
            )
        } finally {
            runCatching { temp.delete() }
        }
    }

    /**
     * One cell, from the value the model gave it.
     *
     * A shape that is not a cell is refused with the sentence that says what a cell is, rather than
     * turned into a string: a cell that arrives as a list, a boolean or a number written as text is
     * a value the app cannot stand behind.
     */
    private fun cellOf(
        node: JsonElement?,
        at: String,
        textFigures: MutableList<String>
    ): XlsxOut.StyledCell {
        if (node == null || node is JsonNull) return XlsxOut.StyledCell(XlsxOut.Cell.Blank)
        if (node is JsonPrimitive) {
            if (node.isString) {
                val text = node.content
                if (Values.number(text) != null) textFigures += at
                return XlsxOut.StyledCell(XlsxOut.Cell.Text(text))
            }
            if (node.booleanOrNull != null) throw Refused(
                "Refused, and nothing was written: $at is a true/false value. A cell is text, a " +
                    "number, a money amount, a date or a formula; send it as {\"text\": \"true\"} " +
                    "if it is meant to read that way."
            )
            val number = node.content.toBigDecimalOrNull() ?: throw Refused(
                "Refused, and nothing was written: $at is \"${node.content}\", which is not a number."
            )
            return XlsxOut.StyledCell(XlsxOut.Cell.Number(number))
        }
        if (node is JsonArray) throw Refused(
            "Refused, and nothing was written: $at is a list. A cell holds one value."
        )
        val obj = node as? JsonObject ?: throw Refused(
            "Refused, and nothing was written: $at is not a cell."
        )
        val style = (obj["style"] as? JsonPrimitive)?.contentOrNull?.let { token ->
            when (token.trim().lowercase(Locale.ROOT)) {
                "header" -> XlsxOut.CellStyle.HEADER
                "total" -> XlsxOut.CellStyle.TOTAL
                "title" -> XlsxOut.CellStyle.TITLE
                "subtitle" -> XlsxOut.CellStyle.SUBTITLE
                "label" -> XlsxOut.CellStyle.LABEL
                "note" -> XlsxOut.CellStyle.NOTE
                "flag" -> XlsxOut.CellStyle.FLAG
                "link" -> XlsxOut.CellStyle.LINK
                "text" -> XlsxOut.CellStyle.TEXT
                else -> throw Refused(
                    "Refused, and nothing was written: \"$token\" at $at is not a style this app " +
                        "draws. The styles are: header, total, title, subtitle, label, note, flag, " +
                        "link, text."
                )
            }
        } ?: XlsxOut.CellStyle.PLAIN

        val keys = obj.keys.filter { it != "style" }
        if (keys.size != 1) throw Refused(
            "Refused, and nothing was written: $at holds ${keys.size} values. A cell holds exactly " +
                "one of text, number, money, date, formula or blank."
        )
        val key = keys.single()
        val cell = when (key) {
            "text" -> XlsxOut.Cell.Text((obj[key] as? JsonPrimitive)?.contentOrNull.orEmpty())
            "number" -> XlsxOut.Cell.Number(numberOf(obj[key], at, "number"))
            "money" -> XlsxOut.Cell.Money(numberOf(obj[key], at, "money"))
            "date" -> {
                val raw = (obj[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
                XlsxOut.Cell.Date(
                    Values.date(raw) ?: throw Refused(
                        "Refused, and nothing was written: \"$raw\" at $at is not a date this app " +
                            "reads. Send an ISO date such as 2026-11-30."
                    )
                )
            }

            "formula" -> {
                val raw = (obj[key] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
                if (raw.isEmpty()) throw Refused(
                    "Refused, and nothing was written: $at is an empty formula."
                )
                if (raw.length > MAX_FORMULA_CHARS) throw Refused(
                    "Refused, and nothing was written: the formula at $at is ${raw.length} " +
                        "characters and write_rows takes up to $MAX_FORMULA_CHARS."
                )
                XlsxOut.Cell.Formula(raw)
            }

            "blank" -> XlsxOut.Cell.Blank
            else -> throw Refused(
                "Refused, and nothing was written: \"$key\" at $at is not a cell. A cell is text, " +
                    "number, money, date, formula or blank."
            )
        }
        return XlsxOut.StyledCell(cell, style)
    }

    /** A number that has to arrive as a number. A string here is refused, never converted. */
    private fun numberOf(node: JsonElement?, at: String, key: String): BigDecimal {
        val primitive = node as? JsonPrimitive
            ?: throw Refused("Refused, and nothing was written: $at needs a number under \"$key\".")
        if (primitive.isString) throw Refused(
            "Refused, and nothing was written: $at was sent as \"$key\": \"${primitive.content}\", " +
                "which is a string. A figure typed as a string is stored as text and cannot be " +
                "summed; send it as {\"$key\": ${primitive.content.toBigDecimalOrNull() ?: "0"}} " +
                "with no quotes."
        )
        return primitive.content.toBigDecimalOrNull() ?: throw Refused(
            "Refused, and nothing was written: \"${primitive.content}\" at $at is not a number."
        )
    }

    private fun writeQuery(
        arguments: String,
        lookup: (String) -> SourceFile?,
        artifacts: (name: String, bytes: File, mime: String) -> String?
    ): Answer {
        val name = Args.string(arguments, "file") ?: return missing("file")
        val outName = Args.string(arguments, "name") ?: return missing("name")
        val sheet = Args.string(arguments, "sheet")
        val sheetName = Args.string(arguments, "sheet_name") ?: outName
        val format = (Args.string(arguments, "format") ?: "xlsx").lowercase(Locale.ROOT)
        if (format != "csv" && format != "xlsx") {
            return Answer("Unknown format \"$format\". Use csv or xlsx.", true)
        }
        val where = Args.string(arguments, "where")
        val orderBy = Args.string(arguments, "order_by")
        val wanted = Args.string(arguments, "columns")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        val found = lookup(name) ?: throw MissingFile(name)
        val started = System.currentTimeMillis()

        val source = Sources.open(found.file, found.name, sheet)
        return source.use { rows ->
            val columns = rows.columns
            val keep = wanted ?: columns
            val indexes = keep.map { column ->
                Pass.columnIndex(columns, column) ?: return Answer(
                    "There is no column \"$column\". The columns are: " + columns.joinToString(", ") + ".",
                    true
                )
            }
            val conditions = Pass.parseWhere(where, columns)
            val order = Pass.parseOrder(orderBy, columns)
            val types = indexes.map { ColumnType.TEXT }

            // The written columns are the ones asked for, in the order asked for.
            val projected = object : RowSource {
                override val kind: String get() = rows.kind
                override val detail: Map<String, String> get() = rows.detail
                override val columns: List<String> get() = indexes.map { columns[it] }
                override fun rows(): Sequence<Row> = rows.rows().map { row ->
                    Row(row.number, indexes.map { row.cell(it) })
                }

                override fun close() = Unit
            }
            val temp = File.createTempFile("musaed-write-", "." + format)
            try {
                val written = Pass.write(
                    source = projected,
                    conditions = conditions,
                    order = order,
                    out = temp,
                    sheetName = sheetName,
                    format = format,
                    columnTypes = types
                )
                if (written.rows == 0L) {
                    // A filter that matched nothing is the empty result, not a failure of the
                    // tool. isError stays true because the model has to change the filter; the
                    // kind is what the row is drawn from, and TurnSteps.finish reads the kind
                    // before the flag, so the row says "لا نتائج" and not "فشلت".
                    return Answer(
                        "Nothing was written: no row of ${found.name} matched " +
                            (where?.takeIf { it.isNotBlank() }?.let { "`$it`" } ?: "the filter") + ".",
                        true,
                        McpFailureKind.EMPTY
                    )
                }
                val mime = if (format == "csv") "text/csv"
                else "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                val stored = artifacts(outName, temp, mime) ?: return Answer(
                    "The rows were filtered and the file could not be saved on this phone, so there " +
                        "is no file in Files. Tell the user it did not save rather than that it did.",
                    true,
                    McpFailureKind.SAVE_FAILED
                )
                val millis = System.currentTimeMillis() - started
                Answer(
                    "Wrote $stored: ${grouped(written.rows)} rows, ${grouped(written.bytes)} bytes, " +
                        "in ${millis} ms. It is in the Files screen under the assistant's outputs. " +
                        "The rows were written from ${found.name} without passing through you."
                )
            } finally {
                runCatching { temp.delete() }
            }
        }
    }

    private fun pdfPages(arguments: String, lookup: (String) -> SourceFile?): Answer {
        val name = Args.string(arguments, "file") ?: return missing("file")
        val from = (Args.int(arguments, "from") ?: 1).coerceAtLeast(1)
        val to = (Args.int(arguments, "to") ?: (from + 4)).coerceAtLeast(from)
        val chars = (Args.int(arguments, "chars") ?: 2_000).coerceIn(200, 8_000)
        if (to - from + 1 > Limits.PAGE_ROWS) {
            return Answer(
                Limits.refusal(
                    "one pdf_pages call reads at most ${Limits.PAGE_ROWS} pages, and ${to - from + 1} were asked for",
                    "pages $from to $to",
                    "Ask for a smaller range, or for one page at a time."
                ),
                true
            )
        }
        val found = lookup(name) ?: throw MissingFile(name)
        if (found.file.length() > Limits.INTAKE_BYTES) {
            return Answer(
                Limits.refusal(
                    "a PDF larger than ${found.file.length() / (1024 * 1024)} MB is not opened here",
                    "the intake limit of ${Limits.INTAKE_BYTES / (1024 * 1024)} MB",
                    "Split it, or export the pages you need."
                ),
                true
            )
        }
        val pages = PdfPages.read(found.file, from, to, chars)
        return if (pages.error != null) Answer(pages.error, true) else Answer(capped(pages.text))
    }

    // -----------------------------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------------------------

    /** A tool result never enters the transcript above [Limits.RESULT_CHARS]; the cut is stated. */
    fun capped(text: String): String {
        if (text.length <= Limits.RESULT_CHARS) return text
        val keep = Limits.RESULT_CHARS - 220
        return text.take(keep) +
            "\n[cut at ${Limits.RESULT_CHARS} characters: this answer was longer. " +
            "Ask for a smaller range with read_rows offset/limit, or a narrower filter, " +
            "instead of a longer answer.]"
    }

    private fun missing(key: String) = Answer("This tool needs \"$key\".", true)

    /** A name that did not resolve. Thrown, so the answer can carry the names that do. */
    private class MissingFile(val name: String) : Exception()

    /** The most sheets one write_rows call writes. */
    private const val MAX_SHEETS = 20

    /** The most columns one sheet may carry. */
    private const val MAX_COLUMNS = 64

    /** The longest formula one cell may carry, which is Excel's own ceiling. */
    private const val MAX_FORMULA_CHARS = 8_192

    /** The type a written workbook is stored as. */
    private const val XLSX_MIME =
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    /** How much of page 1 a PDF's profile shows as its sample. */
    private const val PDF_PROFILE_CHARS = 1_200

    /** The last page of the first range a PDF profile suggests. */
    private const val PDF_PAGES_FIRST = 5

    /**
     * The sentence for a name that did not resolve.
     *
     * It names the files that do resolve, when there are any, because the usual cause is a name
     * that came out one dash or one extension short: "no such file" alone sends the model looking
     * for a reason instead of at the list in front of it.
     */
    private fun notFound(name: String, available: List<String>): Answer {
        val known = available.filter { it.isNotBlank() }.distinct().sorted()
        val sentence = if (known.isEmpty()) {
            "There is no file called \"$name\" in the app yet. Attach it to this conversation " +
                "first; then call this tool with its name."
        } else {
            "There is no file called \"$name\" in the app yet. The files this app can read are: " +
                known.joinToString(", ") + ". Call this tool again with one of those names, " +
                "exactly as it is written there."
        }
        return Answer(sentence, true)
    }

    private fun grouped(value: Long): String = String.format(Locale.ROOT, "%,d", value)
}

/** Arguments out of a tool call's JSON, without a serialization dependency. */
internal object Args {

    fun string(json: String, key: String): String? {
        val value = raw(json, key) ?: return null
        return unescapeJson(value).trim().takeIf { it.isNotEmpty() }
    }

    fun int(json: String, key: String): Int? = raw(json, key)?.let { unescapeJson(it).trim().toIntOrNull() }

    private fun raw(json: String, key: String): String? {
        val regex = Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*(?:\"((?:[^\"\\\\]|\\\\.)*)\"|(-?[0-9]+))")
        val match = regex.find(json) ?: return null
        return if (match.groupValues[2].isNotEmpty()) match.groupValues[2] else match.groupValues[1]
    }

    private fun unescapeJson(value: String): String {
        if (!value.contains('\\')) return value
        val out = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val ch = value[index]
            if (ch != '\\' || index + 1 >= value.length) {
                out.append(ch)
                index++
                continue
            }
            when (val next = value[index + 1]) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'r' -> out.append('\r')
                '"' -> out.append('"')
                '\\' -> out.append('\\')
                'u' -> {
                    val hex = value.substring(index + 2, minOf(index + 6, value.length))
                    val code = hex.toIntOrNull(16)
                    if (code != null) {
                        out.append(code.toChar())
                        index += 6
                        continue
                    }
                    out.append(next)
                }

                else -> out.append(next)
            }
            index += 2
        }
        return out.toString()
    }
}
