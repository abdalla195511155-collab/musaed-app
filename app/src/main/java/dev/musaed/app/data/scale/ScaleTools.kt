package dev.musaed.app.data.scale

import java.io.File
import java.util.Locale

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
data class Answer(val text: String, val isError: Boolean = false)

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
    const val PDF_PAGES = "pdf_pages"

    val names: List<String> = listOf(PROFILE, READ_ROWS, QUERY_ROWS, AGGREGATE, JOIN, WRITE_QUERY, PDF_PAGES)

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
                "at and what offset comes next. Use it to see what a row looks like and what the " +
                "columns really hold; when the question is how many rows match a condition, or what " +
                "they add up to, use query_rows or aggregate_rows instead - their counts are exact " +
                "and they cost one call, where paging rows and counting them yourself costs one " +
                "call per page and is where a total goes wrong.",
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
                "total is computed: never add numbers up yourself from rows you read, and never ask " +
                "read_rows for the rows to add. A file of 300,000 rows is one call, and the answer " +
                "says how many groups there were when it returns only some of them.",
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
                "refer to the same thing, before you aggregate or write anything from them: do not " +
                "match keys yourself by reading rows, because a wrong join looks exactly like a " +
                "right one in the answer that follows it, and the unmatched counts here are what " +
                "expose it.",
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
            name = PDF_PAGES,
            description = "Read a page range of a PDF: page numbers, the page count, and the text of " +
                "the pages asked for, at most ${Limits.PAGE_ROWS} pages at a time. A PDF is read by " +
                "page, never whole: a sixty-page statement is asked about, not carried. Use this " +
                "when the question is what a page says, and use profile_file first when you do not " +
                "know how many pages there are. When the same page has to be read as a table whose " +
                "columns line up, run_python with pdfplumber keeps the columns and this does not.",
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
        artifacts: (name: String, bytes: File, mime: String) -> String,
        /**
         * What is wrong with a file this tool wrote, measured from the file itself.
         *
         * write_query is the route for large results, which is exactly where a wrong workbook is
         * hardest to spot, so it is measured like every other route rather than exempted for being
         * convenient. Empty means nothing to answer for; a list means the file is not handed over.
         */
        gate: (File, String) -> List<String> = { _, _ -> emptyList() }
    ): Answer = try {
        when (tool) {
            PROFILE -> profile(argumentsJson, lookup)
            READ_ROWS -> readRows(argumentsJson, lookup)
            QUERY_ROWS -> query(argumentsJson, lookup)
            AGGREGATE -> aggregate(argumentsJson, lookup)
            JOIN -> join(argumentsJson, lookup)
            WRITE_QUERY -> writeQuery(argumentsJson, lookup, artifacts, gate)
            PDF_PAGES -> pdfPages(argumentsJson, lookup)
            else -> Answer("Unknown tool $tool.", true)
        }
    } catch (refused: Refused) {
        Answer(refused.sentence, true)
    } catch (failure: OutOfMemoryError) {
        Answer(
            "Refused, and nothing was cut: the phone ran out of memory reading that file. " +
                "Send a smaller extract, or ask for a page of rows instead of the whole file.",
            true
        )
    } catch (failure: Exception) {
        Answer("The file could not be read: ${failure.message ?: failure.javaClass.simpleName}.", true)
    }

    // -----------------------------------------------------------------------------------------
    // Tools
    // -----------------------------------------------------------------------------------------

    private fun profile(arguments: String, lookup: (String) -> SourceFile?): Answer {
        val name = Args.string(arguments, "file") ?: return missing("file")
        val sheet = Args.string(arguments, "sheet")
        val found = lookup(name) ?: return notFound(name, lookup)
        val started = System.currentTimeMillis()
        val profile = Sources.open(found.file, found.name, sheet).use { source ->
            FileProfile.of(source, found.name, found.file.length(), started)
        }
        return Answer(profile.text())
    }

    private fun readRows(arguments: String, lookup: (String) -> SourceFile?): Answer {
        val name = Args.string(arguments, "file") ?: return missing("file")
        val sheet = Args.string(arguments, "sheet")
        val offset = (Args.int(arguments, "offset") ?: 1).coerceAtLeast(1)
        val limit = (Args.int(arguments, "limit") ?: Limits.PAGE_ROWS).coerceIn(1, Limits.PAGE_ROWS)
        val wanted = Args.string(arguments, "columns")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        val found = lookup(name) ?: return notFound(name, lookup)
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
        val found = lookup(name) ?: return notFound(name, lookup)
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
                return@use Answer(out.toString())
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
        val found = lookup(name) ?: return notFound(name, lookup)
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
            if (result.groups.isEmpty()) return@use Answer(out.append("No row matched.").toString())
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
        val left = lookup(leftName) ?: return notFound(leftName, lookup)
        val right = lookup(rightName) ?: return notFound(rightName, lookup)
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
                Answer(capped(out.toString()))
            }
        }
    }

    private fun writeQuery(
        arguments: String,
        lookup: (String) -> SourceFile?,
        artifacts: (name: String, bytes: File, mime: String) -> String,
        gate: (File, String) -> List<String>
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
        val found = lookup(name) ?: return notFound(name, lookup)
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
                    return Answer(
                        "Nothing was written: no row of ${found.name} matched " +
                            (where?.takeIf { it.isNotBlank() }?.let { "`$it`" } ?: "the filter") + ".",
                        true
                    )
                }
                val mime = if (format == "csv") "text/csv"
                else "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                // Measured before it is stored, so a file that does not meet the skill's shape or
                // population never reaches the Files screen and the model is told what is wrong.
                val problems = gate(temp, format)
                if (problems.isNotEmpty()) {
                    return Answer(
                        "No file was written: this is not the workpaper the skill asks for yet.\n" +
                            problems.joinToString("\n") { "- $it" },
                        true
                    )
                }
                val stored = artifacts(outName, temp, mime)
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
        val found = lookup(name) ?: return notFound(name, lookup)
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

    private fun notFound(name: String, lookup: (String) -> SourceFile?): Answer =
        Answer(
            "There is no file called \"$name\" in the app yet. Attach it to this conversation " +
                "first; then call this tool with its name.",
            true
        )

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
