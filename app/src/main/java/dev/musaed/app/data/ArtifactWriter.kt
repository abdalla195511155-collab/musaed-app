package dev.musaed.app.data

import dev.musaed.app.data.extract.Csv
import dev.musaed.app.data.extract.XlsxWriter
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

    val declaration = McpTool(
        name = TOOL,
        description = "Write a file the user can open and share, such as a reconciliation " +
            "workbook. Give the rows as comma-separated text: the first row is the header. " +
            "Use format csv for plain rows, or xlsx for a spreadsheet with one sheet.",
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
        content: String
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
            val artifact = store.save(
                name = fileName,
                kind = ArtifactKind.DOCUMENT,
                content = body,
                mime = "text/csv",
                conversationId = conversationId
            )
            return McpToolResult(
                "Wrote $fileName, $rowCount rows, ${artifact.sizeBytes} bytes, into the files for " +
                    "this conversation. It can be opened from the Files screen.",
                false
            )
        }

        val parsed = rows(content)
        if (parsed.isEmpty()) {
            return McpToolResult("The content has no rows, so no workbook was written.", true)
        }
        val bytes = XlsxWriter.write(parsed, sheetName = "Sheet1")
        val artifact = store.saveBytes(
            name = fileName,
            kind = ArtifactKind.DOCUMENT,
            mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            bytes = bytes,
            conversationId = conversationId
        )
        return McpToolResult(
            "Wrote $fileName, $rowCount rows, ${artifact.sizeBytes} bytes, into the files for this " +
                "conversation. It can be opened from the Files screen.",
            false
        )
    }

    /** Reads the three arguments out of a tool call and writes; anything missing is refused. */
    fun run(store: ArtifactStore, conversationId: String?, argumentsJson: String): McpToolResult {
        val name = argument(argumentsJson, "name")
        val format = argument(argumentsJson, "format")
        val content = argument(argumentsJson, "content")
        if (name.isNullOrBlank() || format.isNullOrBlank() || content == null) {
            return McpToolResult("write_file needs name, format and content.", true)
        }
        return write(store, conversationId, name, format, content)
    }

    private fun argument(argumentsJson: String, key: String): String? = runCatching {
        val element = Json.parseToJsonElement(argumentsJson)
        val value = (element as? JsonObject)?.get(key) as? JsonPrimitive
        value?.contentOrNull
    }.getOrNull()
}
