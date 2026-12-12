package dev.musaed.app.data

import dev.musaed.app.data.extract.Csv
import dev.musaed.app.data.extract.WorkbookWriter
import kotlinx.serialization.json.Json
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

    val declaration = McpTool(
        name = TOOL,
        description = "Write a file the user can open and share, such as a reconciliation " +
            "workbook. Give the rows as comma-separated text: the first row is the header. " +
            "Use format csv for plain rows, or xlsx for a workbook. In an xlsx body, a line " +
            "starting with \"## \" opens a new sheet named after the rest of the line, lines " +
            "starting with \"@ label: value\" before the header row are the sheet's title block, " +
            "and a line starting with \"==\" is a coloured section band across the sheet.",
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
    fun safeName(raw: String, format: String): String {
        val base = raw.trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()
            .trimStart('.')
            .ifBlank { "output" }
        val withoutExtension = base.substringBeforeLast('.', base).ifBlank { "output" }
        return (withoutExtension.take(50) + "." + format)
    }

    /** The rows of a CSV body, as the sheet will hold them. */
    private fun rows(content: String): List<List<String>> =
        Csv.parse(content.trim('\n'), ',').rows.filterNot { row -> row.size == 1 && row[0].isBlank() }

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
        callId: String = ""
    ): McpToolResult {
        val cleanFormat = format.trim().lowercase()
        if (cleanFormat != FORMAT_CSV && cleanFormat != FORMAT_XLSX) {
            return McpToolResult("Unknown format '$format'. Use csv or xlsx.", true)
        }
        if (content.isBlank()) {
            return McpToolResult("The content is empty, so no file was written.", true)
        }
        if (content.length > MAX_CHARS) {
            return McpToolResult(
                "The content is ${content.length} characters; the limit is $MAX_CHARS, so no file " +
                    "was written. Split it into more than one file.",
                true
            )
        }
        val fileName = safeName(name, cleanFormat)
        val rowCount = rows(content).size
        if (cleanFormat == FORMAT_CSV) {
            val body = if (content.endsWith("\n")) content else content + "\n"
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
                    "screen under the assistant's outputs, and can be opened or saved from there.",
                false,
                artifactId = artifact.id
            )
        }

        val sheets = sheetsOf(content)
        if (sheets.isEmpty()) {
            return McpToolResult("The content has no rows, so no workbook was written.", true)
        }
        val bytes = WorkbookWriter.write(sheets)
        ensureWriteNotInterrupted()
        val artifact = store.saveBytes(
            name = fileName,
            kind = ArtifactKind.DOCUMENT,
            mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            bytes = bytes,
            conversationId = conversationId,
            callId = callId.ifBlank { null }
        ) ?: return McpToolResult(
            "The workbook could not be saved on this phone, so nothing was written. Tell the user " +
                "it did not save rather than that it did.",
            true
        )
        return McpToolResult(
            "Wrote $fileName, $rowCount rows, ${artifact.sizeBytes} bytes. It is in the Files screen " +
                "under the assistant's outputs, and can be opened or saved from there.",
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
    internal fun sheetsOf(content: String): List<WorkbookWriter.Sheet> {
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
            val parsed = Csv.parse(table.joinToString("\n").trim('\n'), ',').rows
                .filterNot { row -> row.size == 1 && row[0].isBlank() }
            if (parsed.isEmpty()) return@forEachIndexed
            val header = parsed.first()
            val data = parsed.drop(1)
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
                if (first.startsWith("==")) {
                    WorkbookWriter.Row(listOf(first.removePrefix("==").trim()), WorkbookWriter.RowKind.BAND)
                } else {
                    WorkbookWriter.Row(row)
                }
            }
            val sheetTitle = name ?: "Sheet${index + 1}"
            sheets += WorkbookWriter.Sheet(
                name = WorkbookWriter.sheetName(sheetTitle, index),
                columns = columns,
                rows = rows,
                title = title,
                widths = RECONCILIATION_WIDTHS[sheetTitle.trim()].orEmpty(),
                // The summary is a page of sections, not a table: the reference leaves it unfrozen,
                // and merges each of its note rows across the three columns so the sentence reads
                // as one line rather than being cut at the column edge.
                freezeHeader = sheetTitle.trim() != "التسوية البنكية",
                merges = if (sheetTitle.trim() == "التسوية البنكية") {
                    (34..39).map { "A$it:C$it" }
                } else {
                    emptyList()
                }
            )
        }
        return sheets
    }

    /** "matched pairs (12)" is the sheet "matched pairs": the count belongs in the sheet, not its name. */
    private fun sheetTitle(raw: String): String =
        raw.replace(Regex("""\s*\(\d+\)\s*$"""), "").trim()

    /** Reads the three arguments out of a tool call and writes; anything missing is refused. */
    fun run(
        store: ArtifactStore,
        conversationId: String?,
        argumentsJson: String,
        callId: String = ""
    ): McpToolResult {
        val name = argument(argumentsJson, "name")
        val format = argument(argumentsJson, "format")
        val content = argument(argumentsJson, "content")
        if (name.isNullOrBlank() || format.isNullOrBlank() || content == null) {
            return McpToolResult("write_file needs name, format and content.", true)
        }
        return write(store, conversationId, name, format, content, callId)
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
