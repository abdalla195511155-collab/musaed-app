package dev.musaed.app.data

import dev.musaed.app.data.doc.DocContent
import dev.musaed.app.data.doc.DocFonts
import dev.musaed.app.data.doc.DocxWriter
import dev.musaed.app.data.doc.PdfWriter
import dev.musaed.app.data.extract.Csv
import dev.musaed.app.data.python.WorkbookPolish
import dev.musaed.app.data.extract.WorkbookWriter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The app's own write tool: the one thing a skill like reconciliation was missing.
 *
 * Without it a skill could only answer in the chat, so an output that belongs in a file came back
 * as a markdown table the user had to retype. This writes a real file into the same artifacts
 * folder the Files screen already lists, so it can be opened and shared from the app.
 *
 * The model sends the rows as comma-separated text either way; [FORMAT_XLSX] turns those rows into
 * a workbook, [FORMAT_CSV] keeps them as they are. It is a write, so it goes through the same
 * approval gate as any other write tool and leaves the same audit row: nothing here bypasses that.
 */
object ArtifactWriter {

    /** A tool of the app's own, sharing the built-in server name with [SkillFiles]. */
    const val SERVER = "musaed"
    const val TOOL = "write_file"

    const val FORMAT_CSV = "csv"
    const val FORMAT_XLSX = "xlsx"
    const val FORMAT_DOCX = "docx"
    const val FORMAT_PDF = "pdf"

    /** One file's worth of text. Well under the 2 MB a chat attachment may carry, on purpose. */
    const val MAX_CHARS = 200_000

    /**
     * Column widths for the reconciliation workbook, in character units, read out of the workbook
     * the four sheets were compared against. Keyed by sheet name so a sheet of another shape keeps
     * measuring its own content: a width copied onto the wrong column is worse than no width.
     */
    internal val RECONCILIATION_WIDTHS: Map<String, List<Double>> = mapOf(
        "التسوية البنكية" to listOf(58.0, 20.0, 70.0),
        "دفتر الأستاذ" to
            listOf(5.0, 9.0, 12.0, 12.0, 10.0, 14.0, 60.0, 14.0, 14.0, 14.0, 30.0, 12.0, 10.0),
        "كشف البنك" to listOf(6.0, 12.0, 8.0, 14.0, 14.0, 14.0, 16.0, 12.0, 70.0),
        "المطابقة اليومية" to
            listOf(12.0, 14.0, 14.0, 14.0, 14.0, 16.0, 16.0, 16.0, 16.0, 60.0)
    )

    /**
     * The shape a workbook is written in.
     *
     * It used to be decided by matching the sheet's own Arabic name, which meant a workbook that
     * happened to use one of the reconciliation's names was laid out as if it were one, and every
     * other workbook got no layout at all. The shape is now the caller's choice: the reconciliation
     * tool asks for the reference's widths and merged notes, and anything the model writes measures
     * its own content.
     */
    data class WorkbookStyle(
        val widths: Map<String, List<Double>> = emptyMap(),
        /** The sheet whose note lines are merged across the first three columns. Empty for none. */
        val mergeNotesOn: String = "",
        /** Which rows those notes are, clamped to what the sheet really holds. */
        val noteRows: IntRange = 34..39
    ) {
        companion object {
            /** Every column measured from its own content. What a skill's own workbook gets. */
            val CONTENT = WorkbookStyle()

            /** The reconciliation workbook, held to the reference a finance person reads. */
            val RECONCILIATION = WorkbookStyle(
                widths = RECONCILIATION_WIDTHS,
                mergeNotesOn = "التسوية البنكية",
                noteRows = 34..39
            )
        }
    }

    val declaration = McpTool(
        name = TOOL,
        description = "Write a file the user can open and share, such as a reconciliation " +
            "workbook or a report. Give the rows as comma-separated text: the first row is the header. " +
            "Use format csv for plain rows, xlsx for a workbook, docx for a Word report or pdf for a " +
            "PDF report. In a docx or pdf body, \"# \" opens a heading (\"## \" and \"### \" are " +
            "smaller ones), a line starting with \"- \" is a bullet, a run of lines starting with " +
            "\"|\" is a table with its header on the first line, and any other line is prose; a blank " +
            "line ends a paragraph. Arabic is laid out right to left with its letters joined, and a " +
            "table column is read from the right, so write the report the way it should be read. In an xlsx body, a line " +
            "starting with \"## \" opens a new sheet named after the rest of the line, lines " +
            "starting with \"@ label: value\" before the header row are the sheet's title block, " +
            "a line starting with \"==\" is a coloured section band across the sheet, and a line " +
            "starting with \"!!\" is a total row: bold, with its amounts in the money format. " +
            "Write numbers without thousands separators (1234.50, not 1,234.50) unless the field " +
            "is quoted, because a comma inside a cell splits it in two. A dash, \"-\", is read as " +
            "nothing and shown as a dash in an amount column; leave a cell empty rather than " +
            "writing a word for zero. A figure that is derived can be written as a formula, such " +
            "as =SUM(C2:C40), and the workbook stores its value as well. Amounts are money: write " +
            "each with two decimals (1234.50) so the column is formatted as money, and round " +
            "anything derived to cents. A numeric cell holds a number, never a word: when a figure " +
            "is unknown write 0 and say so in a note column. In an Arabic label a sign or a " +
            "parenthesis goes at the end, \u00abإيداعات في الطريق (+)\u00bb, never at the start: a " +
            "leading (+) joins the words of the label when the sheet is exported. When a cell's " +
            "text itself contains a comma, separate the fields with a tab instead of a comma: a " +
            "tab cannot appear inside a cell, so nothing splits. Leave an empty cell empty - two " +
            "delimiters in a row - and never write the word EMPTY or a dash in its place. Write " +
            "the number a cell should show, not the expression that produces it: 495000, never " +
            "540000-45000. When a cell itself holds a comma, a quote or more than one line, send " +
            "the content as JSON instead of rows: an array of rows, each row an array of cells, " +
            "with \\n inside a string for a line break in that cell - " +
            "[[\"المهمة\",\"المبلغ\"],[\"اعتماد القيود فوق 50,000 ريال\",50000]] - and several sheets " +
            "as {\"sheets\":[{\"name\":\"...\",\"rows\":[[...]]}]}. JSON has no delimiter to trip over.",
        inputSchema = """{"type":"object","properties":{""" +
            """"name":{"type":"string","description":"file name, for example reconciliation-nov.xlsx"},""" +
            """"format":{"type":"string","enum":["csv","xlsx"],"description":"csv or xlsx"},""" +
            """"content":{"type":"string","description":"the rows as comma-separated text, header first"}},""" +
            """"required":["name","format","content"]}""",
        readOnly = false
    )

    /**
     * A bare file name: no folder, no traversal, no leading dot, and the format's extension on the
     * end. The store sanitises again, so this only has to be right about intent, not safety.
     */
    fun safeName(raw: String, format: String, fallback: String = ""): String {
        val base = raw.trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()
            .trimStart('.')
        val withoutExtension = base.substringBeforeLast('.', base).ifBlank { fallback }
        // A name the model built out of ids - `cuid-masaref-1-2026-11-pro`, or anything carrying a
        // UUID - is not a name a person can read in a list. The sheet's own title is.
        val machine = UUID_IN_NAME.containsMatchIn(withoutExtension) ||
            CUID_IN_NAME.containsMatchIn(withoutExtension)
        val stem = (if (machine) fallback.ifBlank { "ملف" } else withoutExtension)
            .replace(DOUBLED_EXTENSION, "")
            .replace(WHITESPACE_RUN, " ")
            .trim()
            .trim('-', '_', '.')
            .ifBlank { fallback.ifBlank { "ملف" } }
        // The date is what tells two runs of the same skill apart in the list.
        val dated = if (YEAR_IN_NAME.containsMatchIn(stem)) stem else "$stem-${today()}"
        return (dated.take(60) + "." + format)
    }

    /** Today, as the file list prints it. */
    private fun today(): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        .format(java.util.Date())

    private val UUID_IN_NAME = Regex("""\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4,8}(-[0-9a-fA-F]{4,8})*\b""")
    private val CUID_IN_NAME = Regex("""\bcuid[-_][a-z0-9_-]+""", RegexOption.IGNORE_CASE)
    private val DOUBLED_EXTENSION = Regex("""\.(xlsx|csv|docx|pdf|txt)$""", RegexOption.IGNORE_CASE)
    private val YEAR_IN_NAME = Regex("""\b(19|20)\d{2}\b""")
    private val WHITESPACE_RUN = Regex("""\s+""")

    /**
     * The rows of a CSV body, as the sheet will hold them.
     *
     * A tab is the delimiter when the body has one. Arabic prose is full of commas - a cell that
     * reads «اعتماد القيود فوق 50,000 ريال» is one cell, not two - and a model that writes that
     * without quoting splits the row into fragments that land in the wrong columns. A tab cannot
     * appear inside a cell, so a body written with tabs can never split where it should not.
     */
    private fun rows(content: String): List<List<String>> =
        Csv.parse(content.trim('\n'), delimiterOf(content))
            .rows.filterNot { row -> row.size == 1 && row[0].isBlank() }

    private fun delimiterOf(content: String): Char = if (content.contains('\t')) '\t' else ','

    /**
     * Writes one file and answers the model in words it can repeat to the user: the name, the
     * size and how many rows landed. A refusal says what was wrong so the model can fix it.
     */
    fun write(
        store: ArtifactStore,
        conversationId: String?,
        name: String,
        format: String,
        content: String,
        /**
         * The tool call that is writing this file. The store stamps it on the record, so the turn
         * that ran the call can show the exact file it produced, not one of the same name.
         */
        callId: String = "",
        /** The shape the workbook is written in; the content measures itself by default. */
        style: WorkbookStyle = WorkbookStyle.CONTENT,
        /**
         * What this skill's workpaper has to contain. Null for a file that is not a skill's
         * workpaper, and for a skill whose reference has not been measured.
         */
        contract: dev.musaed.app.data.workpaper.WorkpaperContract? = null,
        /**
         * What the source documents hold, counted by the app. Empty when the skill has no
         * population to cover, or when the source is not in hand - in which case the population
         * check cannot run and the shape check stands alone.
         */
        sources: List<dev.musaed.app.data.workpaper.SourcePopulation> = emptyList(),
        /**
         * The shape the request itself asked for, when it named one. The request wins over the
         * skill's default; the figures are checked either way.
         */
        declared: dev.musaed.app.data.workpaper.DeclaredShape? = null,
        /**
         * Whether the request itself allows a format other than the workbook.
         *
         * A skill's deliverable is an xlsx. A refused workbook that comes back as a CSV, or as a
         * document, is the same walk-around in a different costume, and it was open on this route
         * while the other three already asked: the permission is checked here, where the file is
         * actually written, so no caller can forget to pass it on.
         */
        allowCsv: Boolean = false,
        /**
         * How many characters of content one file may carry.
         *
         * MAX_CHARS is the limit for a body the model typed: it is prose, and a model that pastes
         * half a million characters into a tool call is doing the work in the wrong place. It is
         * not a limit on rows the app itself produced. The reconciliation workbook is built from
         * the parsers, and a real one is 464,229 characters - 3,000 ledger postings, 1,500 statement
         * rows and a daily sheet - so holding it to the prose limit refused the app's own correct
         * workpaper with "split it into more than one file". It sits last so every positional
         * caller keeps its argument order.
         */
        maxChars: Int = MAX_CHARS
    ): McpToolResult {
        val cleanFormat = format.trim().lowercase()
        if (cleanFormat != FORMAT_CSV && cleanFormat != FORMAT_XLSX &&
            cleanFormat != FORMAT_DOCX && cleanFormat != FORMAT_PDF
        ) {
            return McpToolResult("Unknown format '$format'. Use csv, xlsx, docx or pdf.", true)
        }
        if (content.isBlank()) {
            return McpToolResult("The content is empty, so no file was written.", true)
        }
        if (content.length > maxChars) {
            return McpToolResult(
                "The content is ${content.length} characters; the limit is $maxChars, so no file " +
                    "was written. Split it into more than one file.",
                true
            )
        }
        if (contract != null && !allowCsv) {
            // The skill owes a workbook. A CSV is not it, and neither is a document: a deliverable
            // in another format is the refusal walked around, and the model is told what the
            // deliverable is rather than being left to guess why a flat file was not accepted.
            if (cleanFormat != FORMAT_XLSX) {
                return McpToolResult(
                    "No file was written: this skill's deliverable is an Excel workbook, and a " +
                        "$cleanFormat is not it. Write the workbook, or ask the user whether a " +
                        "different format is what he wants.\n" + contract.deliverable(declared),
                    true
                )
            }
        }
        if (cleanFormat == FORMAT_DOCX || cleanFormat == FORMAT_PDF) {
            return writeDocument(store, conversationId, name, cleanFormat, content, callId)
        }
        val rowCount = rows(content).size
        if (cleanFormat == FORMAT_CSV) {
            // A CSV has no sheet title to fall back on, so the name is cleaned on its own.
            val fileName = safeName(name, cleanFormat)
            val body = if (content.endsWith("\n")) content else content + "\n"
            // A permitted CSV is measured as the table it is, not waved through because the
            // request allowed the format: the population and the totals are checked here the way
            // write_query and run_python already check them, and a refusal names the figures.
            if (contract != null) {
                val problems = dev.musaed.app.data.workpaper.WorkpaperFileGate.problemsCsvText(
                    contract = contract,
                    text = body,
                    fileName = fileName,
                    sources = sources,
                    declared = declared,
                    allowCsv = true
                )
                if (problems.isNotEmpty()) {
                    return McpToolResult(
                        "No file was written: the table is not the workpaper yet.\n" +
                            problems.joinToString("\n") { "- $it" } +
                            "\n" + contract.deliverable(declared),
                        true
                    )
                }
            }
            ensureWriteNotInterrupted()
            val artifact = store.save(
                name = fileName,
                kind = ArtifactKind.DOCUMENT,
                content = body,
                mime = "text/csv",
                conversationId = conversationId,
                callId = callId.ifBlank { null }
            ) ?: return McpToolResult(
                "The file could not be saved on this phone, so nothing was written. Tell the user " +
                    "it did not save rather than that it did.",
                true
            )
            return McpToolResult(
                "Wrote $fileName, $rowCount rows, ${artifact.sizeBytes} bytes. It is in the Files " +
                    "screen under the assistant's outputs, and can be opened or saved from there." +
                    uncheckedNote(contract, sources),
                false,
                artifactId = artifact.id
            )
        }

        // A body that is JSON but does not parse is not a table. Comma-splitting it writes the
        // whole document into one row of a hundred and fifty columns, which is worse than no file;
        // the model gets the position and can send the body again inside the same turn.
        jsonProblem(content)?.let { return McpToolResult(it, true) }
        val sheets = sheetsOf(content, style)
        if (sheets.isEmpty()) {
            return McpToolResult("The content has no rows, so no workbook was written.", true)
        }
        // A skill's workbook has a shape, measured from the reference file for that skill. A body
        // that falls short is refused rather than tidied: nothing is written, and the model is told
        // what is missing so it can send the same workbook again in this turn. A terse model used
        // to hand over one sheet of thirteen rows where the reference has four sheets and
        // ninety-nine, and the polish pass made the thirteen rows look finished.
        if (contract != null) {
            val problems = contract.problems(sheets, sources, declared)
            if (problems.isNotEmpty()) {
                return McpToolResult(
                    "No file was written: this is not the ${contract.skill} workpaper yet.\n" +
                        problems.joinToString("\n") { "- $it" } +
                        "\n" + contract.deliverable(declared) +
                        "\nSend the whole workpaper again in this turn, with every sheet named " +
                        "on its own \"## \" line, the whole population written out row by row, " +
                        "and the notes that say what was done. Keep the written answer you have " +
                    "already given - only the workbook is being sent again.",
                    true
                )
            }
        }
        // The sheet's own title is a name a person can read, and it is what stands in when the
        // model's name is a row of ids.
        val fileName = safeName(name, cleanFormat, fallback = sheets.first().name)
        val bytes = WorkbookWriter.write(sheets)
        // The workbook the user is about to open gets the last hand here: cents, money formats and
        // cached formula values. It is best-effort and never blocks the write.
        val polished = WorkbookPolish.polish(bytes, fileName)
        ensureWriteNotInterrupted()
        val artifact = store.saveBytes(
            name = fileName,
            kind = ArtifactKind.DOCUMENT,
            mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            bytes = polished ?: bytes,
            conversationId = conversationId,
            callId = callId.ifBlank { null }
        ) ?: return McpToolResult(
            "The workbook could not be saved on this phone, so nothing was written. Tell the user " +
                "it did not save rather than that it did.",
            true
        )
        return McpToolResult(
            "Wrote $fileName, $rowCount rows, ${artifact.sizeBytes} bytes. It is in the Files screen " +
                "under the assistant's outputs, and can be opened or saved from there." +
                uncheckedNote(contract, sources),
            false,
            artifactId = artifact.id
        )
    }

    /**
     * The sentences for what the gate could not check, each on its own line, or nothing when it
     * checked everything. Kept next to the success message because that message is the verdict the
     * model reads: a workbook whose population was never counted must not look like one that was.
     */
    private fun uncheckedNote(
        contract: dev.musaed.app.data.workpaper.WorkpaperContract?,
        sources: List<dev.musaed.app.data.workpaper.SourcePopulation>
    ): String {
        val notes = dev.musaed.app.data.workpaper.WorkpaperGate.unchecked(contract, sources)
        return if (notes.isEmpty()) "" else "\n" + notes.joinToString("\n")
    }

    /**
     * A report: Word or PDF, from the same body a workbook comes from.
     *
     * The blocks are read once by [DocContent], so the two formats cannot disagree about what the
     * model asked for. The fonts are the app's own, carried inside it ([DocFonts]): a PDF names the
     * font it embeds, and a substituted font without Arabic is a page of boxes.
     */
    private fun writeDocument(
        store: ArtifactStore,
        conversationId: String?,
        name: String,
        format: String,
        content: String,
        callId: String
    ): McpToolResult {
        val blocks = DocContent.parse(content)
        if (blocks.isEmpty()) {
            return McpToolResult(
                "The content has no headings, paragraphs or rows, so no report was written. " +
                    "Write the body with \"# \" for a heading, \"- \" for a bullet and \"|\" for a table.",
                true
            )
        }
        val title = DocContent.titleOf(content)
        val fileName = safeName(name, format)
        val bytes = try {
            if (format == FORMAT_DOCX) {
                DocxWriter.write(blocks, title)
            } else {
                PdfWriter.write(blocks, title, DocFonts.bundled)
            }
        } catch (failure: Throwable) {
            // A write that cannot finish says so: the model is told, and the user is told by the
            // model. A half-written file on the phone is worse than no file.
            return McpToolResult(
                "The $format could not be written: ${failure.message ?: failure.javaClass.simpleName}. " +
                    "No file was saved. Tell the user it did not save rather than that it did.",
                true
            )
        }
        ensureWriteNotInterrupted()
        val mime = if (format == FORMAT_DOCX) FileTypeDetect.DOCX else "application/pdf"
        val artifact = store.saveBytes(
            name = fileName,
            kind = ArtifactKind.DOCUMENT,
            mime = mime,
            bytes = bytes,
            conversationId = conversationId,
            callId = callId.ifBlank { null }
        ) ?: return McpToolResult(
            "The report could not be saved on this phone, so nothing was written. Tell the user " +
                "it did not save rather than that it did.",
            true
        )
        val headings = blocks.count { it is dev.musaed.app.data.doc.DocBlock.Heading }
        val tables = blocks.count { it is dev.musaed.app.data.doc.DocBlock.Table }
        return McpToolResult(
            "Wrote $fileName, ${artifact.sizeBytes} bytes: " +
                "$headings ${if (headings == 1) "heading" else "headings"} and " +
                "$tables ${if (tables == 1) "table" else "tables"}, " +
                "with the Arabic joined and laid out right to left. It is in the Files screen under " +
                "the assistant's outputs, and can be opened or saved from there.",
            false,
            artifactId = artifact.id
        )
    }

    /**
     * The workbook's sheets, read out of the content: a line starting with "## " opens a sheet,
     * a line starting with "==" is a section band, and the first row of each sheet is its header.
     *
     * A body with no "## " marker is one sheet, which is what every older call produces.
     */
    /**
     * One sheet out of the rows of its body: the header row names the columns, the rest are data.
     *
     * Shared by the delimited reader and the JSON reader, so a workbook means the same thing
     * whichever way the model sent it.
     */
    private fun sheetOf(
        name: String?,
        title: List<Pair<String, String>>,
        parsed: List<List<String>>,
        index: Int,
        style: WorkbookStyle
    ): WorkbookWriter.Sheet? {
        if (parsed.isEmpty()) return null
        val header = parsed.first()
        val data = joinSplitNumbers(
            parsed.drop(1),
            header.size,
            // A workbook built by code has columns the code chose, so its rows are already the
            // width of its header and nothing is glued together. A workbook a model wrote as a
            // delimited body can lose a cell to a comma inside prose, and that row is put back
            // together: the header is the only list of columns there is.
            mergeOverflow = style === WorkbookStyle.CONTENT
        )
        val columns = header.mapIndexed { column, label ->
            WorkbookWriter.Column(
                header = label.trim(),
                kind = WorkbookWriter.inferKind(
                    data.map { it.getOrNull(column).orEmpty() },
                    header = label
                )
            )
        }
        val rows = data.map { row ->
            val first = row.firstOrNull()?.trim().orEmpty()
            when {
                first.startsWith("==") ->
                    WorkbookWriter.Row(listOf(first.removePrefix("==").trim()), WorkbookWriter.RowKind.BAND)

                // A total row: the label in the first cell, the amounts where they belong, and
                // the writer's own total style. Without a marker a total is an ordinary row,
                // and a total is the one row of a table that must not look like the others.
                first.startsWith("!!") -> WorkbookWriter.Row(
                    listOf(first.removePrefix("!!").trim()) + row.drop(1),
                    WorkbookWriter.RowKind.TOTAL
                )

                else -> WorkbookWriter.Row(row)
            }
        }
        val sheetTitle = name ?: "Sheet${index + 1}"
        val sheet = WorkbookWriter.Sheet(
            name = WorkbookWriter.sheetName(sheetTitle, index),
            columns = columns,
            rows = rows,
            title = title,
            widths = style.widths[sheetTitle.trim()].orEmpty(),
            // The reference's summary is a page of sections, not a table: it is left unfrozen,
            // and each of its note rows is merged across the three columns so the sentence
            // reads as one line rather than being cut at the column edge. The rows are clamped
            // to what the sheet holds, so a shorter summary does not merge empty space.
            freezeHeader = style.mergeNotesOn.trim() != sheetTitle.trim(),
            merges = if (style.mergeNotesOn.trim() == sheetTitle.trim()) {
                val lastRow = title.size + 1 + 1 + rows.size
                style.noteRows.filter { it <= lastRow }.map { "A$it:C$it" }
            } else {
                emptyList()
            }
        )
        return sheet
    }

    /**
     * A workbook sent as JSON, or null when the body is not JSON.
     *
     * Two shapes are accepted, both of which a model writes naturally:
     * `[["header","header"],["a","b"]]` for one sheet, and
     * `{"sheets":[{"name":"...","rows":[["header"],["a"]]}]}` for several. Cells are strings or
     * numbers; `\n` inside a string is a line break inside the cell, which is the one thing a
     * delimited body can never carry. An empty string is an empty cell, and nothing invents a word
     * for it.
     */
    /**
     * A body that starts as workbook JSON and does not parse, in words the model can act on.
     *
     * The audit-support control matrix arrived with one quote missing, and the delimited reader
     * wrote all of it into a single row: the file opened as raw JSON smeared across 155 columns.
     * A body that begins like a workbook is never read as a table.
     */
    private fun jsonProblem(content: String): String? {
        val text = content.trim()
        val looksJson = (text.startsWith("{") && text.take(200).contains("\"sheets\"")) ||
            text.startsWith("[[") ||
            text.startsWith("[\"")
        if (!looksJson) return null
        val error = runCatching { Json.parseToJsonElement(text) }.exceptionOrNull() ?: return null
        val detail = error.message?.take(160)?.replace(Regex("""\s+"""), " ") ?: "it is not valid JSON"
        return "The content looks like a JSON workbook but does not parse: $detail. No workbook " +
            "was written. Send the same rows again as valid JSON (every value in double quotes), " +
            "or write them as tab-separated lines."
    }

    private fun jsonSheets(content: String, style: WorkbookStyle): List<WorkbookWriter.Sheet>? {
        val text = content.trim()
        if (!text.startsWith("[") && !text.startsWith("{")) return null
        val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() ?: return null
        fun cell(element: JsonElement): String = when (element) {
            is JsonNull -> ""
            is JsonPrimitive -> element.content
            else -> element.toString()
        }
        fun rows(array: JsonArray): List<List<String>> = array.map { row ->
            (row as? JsonArray)?.map { cell(it) } ?: listOf(cell(row))
        }.filterNot { row -> row.all { it.isBlank() } }
        val sheets = ArrayList<WorkbookWriter.Sheet>()
        when (root) {
            is JsonArray -> sheetOf("Sheet1", emptyList(), rows(root), 0, style)?.let { sheets.add(it) }
            is JsonObject -> {
                val declared = root["sheets"] as? JsonArray ?: JsonArray(emptyList())
                declared.forEachIndexed { index, element ->
                    val sheet = element as? JsonObject ?: return@forEachIndexed
                    val name = (sheet["name"] as? JsonPrimitive)?.contentOrNull ?: "Sheet${index + 1}"
                    val body = (sheet["rows"] as? JsonArray)?.let { rows(it) } ?: emptyList()
                    val title = (sheet["title"] as? JsonArray)?.mapNotNull { line ->
                        val pair = line as? JsonArray ?: return@mapNotNull null
                        if (pair.size < 2) null else cell(pair[0]) to cell(pair[1])
                    }.orEmpty()
                    sheetOf(name, title, body, index, style)?.let { sheets.add(it) }
                }
            }
            else -> return null
        }
        return sheets.ifEmpty { null }
    }

    internal fun sheetsOf(
        content: String,
        style: WorkbookStyle = WorkbookStyle.CONTENT
    ): List<WorkbookWriter.Sheet> {
        // A body sent as JSON has no delimiter at all, so a comma, a quote or a line break inside a
        // cell cannot be mistaken for the end of one. It is tried first because it is unambiguous.
        jsonSheets(content, style)?.let { return it }
        val blocks = ArrayList<Pair<String?, MutableList<String>>>()
        for (line in content.trim('\n').lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("## ")) {
                blocks += (sheetTitle(trimmed.removePrefix("## ")) to ArrayList())
            } else if (blocks.isEmpty()) {
                if (trimmed.isNotEmpty()) blocks += (null to arrayListOf(line))
            } else {
                blocks.last().second += line
            }
        }
        val sheets = ArrayList<WorkbookWriter.Sheet>()
        blocks.forEachIndexed { index, (name, body) ->
            // The title block, if the sheet has one: "@ label: value" lines before the header row.
            val title = ArrayList<Pair<String, String>>()
            val table = ArrayList<String>()
            var inTable = false
            for (line in body) {
                val trimmed = line.trim()
                if (!inTable && trimmed.startsWith("@")) {
                    val rest = trimmed.removePrefix("@").trim()
                    title += rest.substringBefore(':').trim() to rest.substringAfter(':', "").trim()
                } else if (trimmed.isNotEmpty() || inTable) {
                    inTable = true
                    table += line
                }
            }
            // A body written as a markdown table is a table, not one column of pipes: the model
            // writes `| a | b |` when it has just written a table in the answer, and read as CSV
            // that is a single cell per row - the sheet a person cannot read in the screenshot.
            val pipeTable = table.firstOrNull { it.isNotBlank() }?.trim()?.let { line ->
                line.startsWith("|") && line.count { it == '|' } >= 2
            } ?: false
            val parsed = (if (pipeTable) markdownRows(table) else {
                val body = table.joinToString("\n").trim('\n')
                Csv.parse(body, delimiterOf(body)).rows
            })
                // Ids and file names are not data: a cell carrying a UUID is noise the model
                // copied from a file list, and it is stripped before it lands in a sheet. The
                // reconciliation workbook is built by code and is left exactly as computed.
                .let { rows ->
                    if (style === WorkbookStyle.CONTENT) rows.map { row -> row.map { cleanCell(it) } }
                    else rows
                }
                .filterNot { row -> row.size == 1 && row[0].isBlank() }
            sheetOf(name, title, parsed, index, style)?.let { sheets += it }
        }
        return sheets
    }

    /**
     * Joins a number the model wrote with thousands separators back into one cell.
     *
     * `1,234.50` in a comma-separated body is two cells, not one: the row arrives a column longer
     * than its header and every value after it shifts, which is a table a person cannot read. A
     * cell of one to three digits followed by a cell of exactly three digits (with or without a
     * decimal part) is the one shape that can only be a split number, so it is joined and the money
     * parser then reads it. It is applied only to rows that are already longer than the header.
     *
     * A row that is still too long after that lost a cell to a comma inside prose - "a receipt, and
     * invoice match" splits with no number in sight - and the overflow is put back into the last
     * column, because the header is the only list of columns the sheet has.
     */
    internal fun joinSplitNumbers(
        rows: List<List<String>>,
        width: Int,
        mergeOverflow: Boolean = true
    ): List<List<String>> {
        if (width <= 0) return rows
        return rows.map { row ->
            if (row.size <= width) return@map row
            val cells = row.toMutableList()
            var index = 0
            while (index < cells.size - 1) {
                val left = cells[index].trim()
                val right = cells[index + 1].trim()
                // A bare number pair is a split number wherever it appears in an over-long row.
                val barePair = SPLIT_HEAD.matches(left) && SPLIT_TAIL.matches(right)
                // A description that ends in the first half of the number is joined too: a number
                // split inside a sentence is never two columns, however many cells the row lost.
                val tailPair = cells.size > width &&
                    SPLIT_HEAD_TAIL.containsMatchIn(left) &&
                    SPLIT_TAIL.matches(right)
                if (barePair || tailPair) {
                    cells[index] = "$left,$right"
                    cells.removeAt(index + 1)
                }
                index++
            }
            // A row that is still longer than its header lost a cell to a comma inside prose -
            // "a receipt, and invoice match" splits even when no number is involved. The header
            // is the contract for what the columns are, so the overflow belongs to the last
            // column as the sentence it was, rather than to columns the header does not name.
            if (mergeOverflow && cells.size > width) {
                val kept = cells.take(width - 1).toMutableList()
                kept += cells.drop(width - 1).joinToString(", ")
                return@map kept
            }
            cells
        }
    }

    /** A markdown table's rows: the pipes are delimiters and the dash row is not data. */
    private fun markdownRows(lines: List<String>): List<List<String>> =
        lines.filter { it.isNotBlank() }
            .map { line -> line.trim().trim('|').split('|').map { it.trim() } }
            .filterNot { cells -> cells.isNotEmpty() && cells.all { SEPARATOR_CELL.matches(it) } }

    /**
     * A cell without the machine noise: a UUID, a `cuid-` handle, or a doubled extension copied
     * out of a file list. The words around them are left exactly as they were.
     */
    internal fun cleanCell(value: String): String {
        if (value.isBlank()) return value
        val cleaned = value
            .replace(UUID_IN_NAME, " ")
            .replace(CUID_IN_NAME, " ")
            .replace(DOUBLED_EXTENSION, "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
        return cleaned.ifBlank { value }
    }

    private val SEPARATOR_CELL = Regex("""^:?-{2,}:?$""")

    private val SPLIT_HEAD = Regex("""^-?\d{1,3}$""")
    /** A description that ends in the first half of the number: «...فوق 50» from «...فوق 50,000». */
    private val SPLIT_HEAD_TAIL = Regex("""(?<!\d)\d{1,3}$""")
    /**
     * The second half of a split number. It starts at three digits and it may carry the rest of the
     * sentence that followed the number in the original cell: «فوق 50,000 ريال من مدير مالي مستقل»
     * arrives as `50` and `000 ريال من مدير مالي مستقل`, and joining those two back is the only
     * reading in which the sentence makes sense.
     */
    private val SPLIT_TAIL = Regex("""^\d{3}(\.\d{1,3})?(\s+[^\d].*)?$""")

    /** "matched pairs (12)" is the sheet "matched pairs": the count belongs in the sheet, not its name. */
    private fun sheetTitle(raw: String): String =
        raw.replace(Regex("""\s*\(\d+\)\s*$"""), "").trim()

    /** Reads the three arguments out of a tool call and writes; anything missing is refused. */
    fun run(
        store: ArtifactStore,
        conversationId: String?,
        argumentsJson: String,
        callId: String = "",
        contract: dev.musaed.app.data.workpaper.WorkpaperContract? = null,
        /**
         * What the source documents hold, counted by the app. Empty when the skill has no
         * population to cover, or when the source is not in hand - in which case the population
         * check cannot run and the shape check stands alone.
         */
        sources: List<dev.musaed.app.data.workpaper.SourcePopulation> = emptyList(),
        /**
         * The shape the request itself asked for, when it named one. The request wins over the
         * skill's default; the figures are checked either way.
         */
        declared: dev.musaed.app.data.workpaper.DeclaredShape? = null,
        /** Whether the request itself allows a format other than the workbook. */
        allowCsv: Boolean = false
    ): McpToolResult {
        val name = argument(argumentsJson, "name")
        val format = argument(argumentsJson, "format")
        val content = argument(argumentsJson, "content")
        if (name.isNullOrBlank() || format.isNullOrBlank() || content == null) {
            return McpToolResult("write_file needs name, format and content.", true)
        }
        return write(
            store, conversationId, name, format, content, callId,
            contract = contract, sources = sources, declared = declared, allowCsv = allowCsv
        )
    }

    // A cancelled generation may finish computing, but should not start saving a new file.
    private fun ensureWriteNotInterrupted() {
        if (Thread.currentThread().isInterrupted) {
            throw kotlinx.coroutines.CancellationException("Workbook generation stopped")
        }
    }

    private fun argument(argumentsJson: String, key: String): String? = runCatching {
        val element = Json.parseToJsonElement(argumentsJson)
        val value = (element as? JsonObject)?.get(key) as? JsonPrimitive
        value?.contentOrNull
    }.getOrNull()
}
