package dev.musaed.app.data.doc

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What a report is made of, once its body has been read.
 *
 * A report is not a sheet: it has a title, headings, prose and a table, and the order of those
 * things is the argument. This is the shape both writers ([DocxWriter], [PdfWriter]) lay out, so
 * the two formats cannot disagree about what the model asked for.
 */
internal sealed interface DocBlock {
    data class Heading(val level: Int, val text: String) : DocBlock

    /** One paragraph. A line break inside it is a real break, not a wrap. */
    data class Paragraph(val text: String) : DocBlock

    data class Bullets(val items: List<String>) : DocBlock

    /**
     * A table. [header] is the first row and is repeated when the table runs onto another page;
     * [align] says, per column, whether the column holds a figure, which is what decides how it is
     * aligned in a right-to-left page.
     */
    data class Table(
        val header: List<String>,
        val rows: List<List<String>>,
        val align: List<Align> = emptyList()
    ) : DocBlock {
        enum class Align { TEXT, NUMBER }
    }
}

/**
 * Reads the body of a `write_file` call into [DocBlock]s.
 *
 * Two shapes are accepted, because a model writes both naturally:
 *
 *  - **Markup.** `# `, `## `, `### ` open a heading; `- ` or `• ` opens a bullet; a run of lines
 *    starting with `|` is a table with its header on the first line and the `---` separator line
 *    dropped; `@ label: value` lines above the body are the report's own title block; anything else
 *    is prose, and a blank line ends a paragraph.
 *  - **JSON.** `{"title":"…","blocks":[{"type":"heading","level":1,"text":"…"},
 *    {"type":"paragraph","text":"…"},{"type":"bullets","items":["…"]},
 *    {"type":"table","header":["…"],"rows":[["…"]]}]}`, or the same array of blocks without the
 *    envelope. JSON is the safe way to send a cell that itself holds a comma, a quote or a line
 *    break, exactly as it is for a workbook.
 *
 * Nothing is invented: an empty body parses to no blocks, and the caller refuses to write a file
 * rather than writing an empty one.
 */
internal object DocContent {

    fun parse(content: String): List<DocBlock> {
        val text = content.trim()
        if (text.isEmpty()) return emptyList()
        if (text.startsWith("{") || text.startsWith("[")) {
            json(text)?.let { return it }
        }
        return markup(content)
    }

    /** The report's own title, when the body carries one. Empty when it does not. */
    fun titleOf(content: String): String {
        val text = content.trim()
        if (text.startsWith("{")) {
            val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
            (root?.get("title") as? JsonPrimitive)?.contentOrNull?.trim()?.let { if (it.isNotEmpty()) return it }
        }
        return ""
    }

    // ---- JSON ---------------------------------------------------------------------------------

    private fun json(text: String): List<DocBlock>? {
        val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() ?: return null
        val blocks: List<JsonElement> = when (root) {
            is JsonArray -> root.toList()
            is JsonObject -> (root["blocks"] as? JsonArray)?.toList() ?: return null
            else -> return null
        }
        val parsed = ArrayList<DocBlock>()
        blocks.forEach { element ->
            val object_ = element as? JsonObject ?: return@forEach
            val type = (object_["type"] as? JsonPrimitive)?.contentOrNull?.lowercase().orEmpty()
            when (type) {
                "heading", "h1", "h2", "h3" -> {
                    val level = when (type) {
                        "h1" -> 1
                        "h2" -> 2
                        "h3" -> 3
                        else -> (object_["level"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 1
                    }
                    val body = cell(object_["text"])
                    if (body.isNotBlank()) parsed += DocBlock.Heading(level.coerceIn(1, 4), body)
                }

                "paragraph", "p", "text" -> {
                    val body = cell(object_["text"])
                    if (body.isNotBlank()) parsed += DocBlock.Paragraph(body)
                }

                "bullets", "list", "ul" -> {
                    val items = (object_["items"] as? JsonArray)?.map { cell(it) }
                        ?.filter { it.isNotBlank() }.orEmpty()
                    if (items.isNotEmpty()) parsed += DocBlock.Bullets(items)
                }

                "table" -> tableOf(object_)?.let { parsed += it }
                else -> Unit
            }
        }
        return parsed
    }

    private fun tableOf(object_: JsonObject): DocBlock.Table? {
        val header = (object_["header"] as? JsonArray)?.map { cell(it) }.orEmpty()
        val rows = (object_["rows"] as? JsonArray)?.map { row ->
            (row as? JsonArray)?.map { cell(it) } ?: listOf(cell(row))
        }.orEmpty()
        if (header.isEmpty() && rows.isEmpty()) return null
        val width = maxOf(header.size, rows.maxOfOrNull { it.size } ?: 0)
        if (width == 0) return null
        val align = (object_["align"] as? JsonArray)?.map { value ->
            if (cell(value).equals("number", ignoreCase = true) || cell(value) == "right") {
                DocBlock.Table.Align.NUMBER
            } else {
                DocBlock.Table.Align.TEXT
            }
        }.orEmpty()
        return DocBlock.Table(
            header = pad(header, width),
            rows = rows.map { pad(it, width) },
            align = align
        )
    }

    private fun pad(row: List<String>, width: Int): List<String> =
        if (row.size == width) row else row + List(width - row.size) { "" }

    private fun cell(element: JsonElement?): String = when (element) {
        null, is JsonNull -> ""
        is JsonPrimitive -> element.content
        else -> element.toString()
    }

    // ---- Markup -------------------------------------------------------------------------------

    private fun markup(content: String): List<DocBlock> {
        val blocks = ArrayList<DocBlock>()
        val prose = StringBuilder()
        val bullets = ArrayList<String>()
        val tableLines = ArrayList<String>()

        fun flushProse() {
            val text = prose.toString().trim()
            if (text.isNotEmpty()) blocks += DocBlock.Paragraph(text)
            prose.setLength(0)
        }

        fun flushBullets() {
            if (bullets.isNotEmpty()) blocks += DocBlock.Bullets(bullets.toList())
            bullets.clear()
        }

        fun flushTable() {
            if (tableLines.isEmpty()) return
            tableOf(tableLines.toList())?.let { blocks += it }
            tableLines.clear()
        }

        for (raw in content.lines()) {
            val line = raw.trimEnd()
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> {
                    flushTable()
                    flushBullets()
                    flushProse()
                }

                isTableLine(trimmed) -> {
                    flushBullets()
                    flushProse()
                    tableLines += trimmed
                }

                trimmed.startsWith("== ") || trimmed == "==" -> {
                    flushTable()
                    flushBullets()
                    flushProse()
                    blocks += DocBlock.Heading(2, trimmed.removePrefix("==").trim())
                }

                headingLevel(trimmed) > 0 -> {
                    flushTable()
                    flushBullets()
                    flushProse()
                    blocks += DocBlock.Heading(headingLevel(trimmed), trimmed.trimStart('#').trim())
                }

                isBullet(trimmed) -> {
                    flushTable()
                    flushProse()
                    bullets += trimmed.removePrefix("- ").removePrefix("• ").trim()
                }

                trimmed.startsWith("@") -> {
                    // A title block: the label and the value are one line of prose, not a table.
                    flushTable()
                    flushBullets()
                    flushProse()
                    val rest = trimmed.removePrefix("@").trim()
                    val label = rest.substringBefore(':').trim()
                    val value = rest.substringAfter(':', "").trim()
                    blocks += DocBlock.Paragraph(if (value.isEmpty()) label else "$label: $value")
                }

                else -> {
                    flushTable()
                    flushBullets()
                    if (prose.isNotEmpty()) prose.append(' ')
                    prose.append(trimmed)
                }
            }
        }
        flushTable()
        flushBullets()
        flushProse()
        return blocks
    }

    /** `# Heading` through `#### Heading`: a level, or 0 when the line is not a heading. */
    private fun headingLevel(trimmed: String): Int {
        if (!trimmed.startsWith("#")) return 0
        val hashes = trimmed.takeWhile { it == '#' }.length
        if (hashes > 4) return 0
        val rest = trimmed.drop(hashes)
        if (rest.isEmpty() || !rest.startsWith(" ")) return 0
        return hashes
    }

    private fun isBullet(trimmed: String): Boolean =
        trimmed.startsWith("- ") || trimmed.startsWith("• ") || trimmed.startsWith("* ")

    private fun isTableLine(trimmed: String): Boolean =
        trimmed.startsWith("|") && trimmed.count { it == '|' } >= 2

    private fun tableOf(lines: List<String>): DocBlock.Table? {
        val rows = lines.map { line ->
            line.trim().trim('|').split('|').map { it.trim() }
        }.filterNot { cells -> cells.isNotEmpty() && cells.all { SEPARATOR.matches(it) } }
        if (rows.isEmpty()) return null
        val header = rows.first()
        val body = rows.drop(1)
        val width = maxOf(header.size, body.maxOfOrNull { it.size } ?: 0)
        if (width == 0) return null
        val align = List(width) { column ->
            // A column is a figure column when most of its cells are numbers: that is what decides
            // the alignment, and it is read off the content rather than guessed from the header.
            val cells = body.mapNotNull { it.getOrNull(column) }.filter { it.isNotBlank() }
            val numbers = cells.count { NUMBER.matches(it) }
            if (cells.isNotEmpty() && numbers * 2 >= cells.size) {
                DocBlock.Table.Align.NUMBER
            } else {
                DocBlock.Table.Align.TEXT
            }
        }
        return DocBlock.Table(
            header = pad(header, width),
            rows = body.map { pad(it, width) },
            align = align
        )
    }

    private val SEPARATOR = Regex("""^:?-{2,}:?$""")

    /** A figure: digits with an optional sign, separators and a decimal part, or a percent. */
    private val NUMBER = Regex("""^[-+(]?\s*[\d٠-٩][\d٠-٩,.\u066B\u066C\s]*\)?\s*[%٪]?$""")
}
