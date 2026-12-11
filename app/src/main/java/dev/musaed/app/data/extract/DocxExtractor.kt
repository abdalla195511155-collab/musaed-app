package dev.musaed.app.data.extract

import java.io.ByteArrayInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/** Shared zip reading for the OOXML formats, with a cap so a zip bomb cannot exhaust the device. */
internal object OoxmlZip {

    const val MAX_ENTRY_BYTES: Int = 24 * 1024 * 1024

    fun read(bytes: ByteArray): Map<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        val zip = ZipInputStream(ByteArrayInputStream(bytes))
        zip.use { stream ->
            while (true) {
                val entry: ZipEntry = stream.nextEntry ?: break
                if (entry.isDirectory) continue
                val name = entry.name
                val data = stream.readBytes()
                if (data.size > MAX_ENTRY_BYTES) {
                    throw IllegalStateException("part '$name' is larger than ${MAX_ENTRY_BYTES / (1024 * 1024)} MB")
                }
                entries[name] = data
            }
        }
        return entries
    }

    fun readOrNull(bytes: ByteArray): Map<String, ByteArray>? = runCatching { read(bytes) }.getOrNull()

    fun text(entries: Map<String, ByteArray>, name: String): String? =
        entries[name]?.toString(Charsets.UTF_8)
}

/**
 * DOCX: paragraphs and tables in document order, read from word/document.xml.
 *
 * A table becomes a [Block.Table] with A1-style addresses, so a caller can tell a table from a
 * paragraph and can point at a specific cell. Paragraphs inside cells stay with their cell.
 */
internal object DocxExtractor {

    fun extract(bytes: ByteArray): ExtractionResult {
        val entries = OoxmlZip.readOrNull(bytes)
            ?: return ExtractionResult.unsupported(
                DocumentType.DOCX,
                "not a readable DOCX: the zip container is corrupt or truncated"
            )
        val document = OoxmlZip.text(entries, "word/document.xml")
            ?: return ExtractionResult.unsupported(DocumentType.DOCX, "word/document.xml is missing, so this is not a DOCX")
        if (document.isBlank()) {
            return ExtractionResult.unsupported(DocumentType.DOCX, "word/document.xml is empty")
        }

        val blocks = ArrayList<Block>()
        val paragraphs = ArrayList<String>()

        // A stack of open tables: the innermost is the one rows and cells are added to.
        val tables = ArrayList<TableBuilder>()
        val paragraph = StringBuilder()
        var insideParagraph = false
        var paragraphInCell = 0
        var cellBuilder: CellBuilder? = null
        var rowBuilder: RowBuilder? = null

        fun finishParagraph() {
            val text = paragraph.toString().trim()
            paragraph.setLength(0)
            insideParagraph = false
            if (cellBuilder != null) {
                if (text.isNotEmpty()) {
                    if (cellBuilder!!.text.isNotEmpty()) cellBuilder!!.text.append('\n')
                    cellBuilder!!.text.append(text)
                }
                return
            }
            if (text.isEmpty()) return
            paragraphs.add(text)
            blocks.add(Block.Paragraph(text))
        }

        fun finishCell() {
            val cell = cellBuilder ?: return
            cellBuilder = null
            rowBuilder?.cells?.add(cell)
        }

        fun finishRow() {
            val row = rowBuilder ?: return
            rowBuilder = null
            tables.lastOrNull()?.rows?.add(row)
        }

        fun finishTable() {
            val table = tables.removeLastOrNull() ?: return
            if (tables.isEmpty()) {
                val built = table.build()
                if (built.rowCount > 0) blocks.add(Block.Table(built))
            } else {
                // A nested table: keep its text inside the cell that holds it.
                val text = table.rows.joinToString("\n") { row ->
                    row.cells.joinToString("\t") { it.text.toString().trim() }
                }
                val owner = cellBuilder
                if (owner != null && text.isNotBlank()) {
                    if (owner.text.isNotEmpty()) owner.text.append('\n')
                    owner.text.append(text)
                }
            }
        }

        TinyXml.walk(document) { event ->
            when (event) {
                is TinyXml.Event.Start -> {
                    when (TinyXml.localName(event.name)) {
                        "p" -> {
                            insideParagraph = true
                            if (cellBuilder != null) paragraphInCell++
                        }
                        "tbl" -> {
                            if (insideParagraph) finishParagraph()
                            tables.add(TableBuilder())
                        }
                        "tr" -> {
                            if (insideParagraph) finishParagraph()
                            rowBuilder = RowBuilder()
                        }
                        "tc" -> {
                            if (insideParagraph) finishParagraph()
                            cellBuilder = CellBuilder()
                        }
                        "tab" -> if (insideParagraph) paragraph.append('\t')
                        "br", "cr" -> if (insideParagraph) paragraph.append('\n')
                        "noBreakHyphen" -> if (insideParagraph) paragraph.append('-')
                    }
                    if (event.selfClosing) {
                        if (TinyXml.localName(event.name) == "p") finishParagraph()
                    }
                }
                is TinyXml.Event.End -> {
                    when (TinyXml.localName(event.name)) {
                        "p" -> {
                            finishParagraph()
                            if (paragraphInCell > 0) paragraphInCell--
                        }
                        "tc" -> finishCell()
                        "tr" -> finishRow()
                        "tbl" -> finishTable()
                    }
                }
                is TinyXml.Event.Text -> {
                    if (insideParagraph) paragraph.append(event.text)
                }
            }
        }
        finishParagraph()

        val text = buildString {
            blocks.forEach { block ->
                when (block) {
                    is Block.Paragraph -> {
                        if (isNotEmpty()) append('\n')
                        append(block.text)
                    }
                    is Block.Table -> {
                        if (isNotEmpty()) append("\n\n")
                        block.table.cells
                            .groupBy { it.row }
                            .toSortedMap()
                            .forEach { (_, row) ->
                                append(row.sortedBy { it.column }.joinToString("\t") { it.text })
                                append('\n')
                            }
                    }
                    is Block.Page -> Unit
                }
            }
        }

        val tidyText = TextUtil.tidy(text)
        if (tidyText.isEmpty()) {
            return ExtractionResult.unsupported(DocumentType.DOCX, "the document has no text")
        }
        return ExtractionResult(
            type = DocumentType.DOCX,
            status = ExtractionStatus.OK,
            text = tidyText,
            blocks = blocks,
            pageCount = 0
        )
    }

    private class TableBuilder {
        val rows = ArrayList<RowBuilder>()

        fun build(): ExtractionTable {
            val width = rows.maxOfOrNull { it.cells.size } ?: 0
            val cells = ArrayList<Cell>()
            rows.forEachIndexed { rowIndex, row ->
                for (columnIndex in 0 until width) {
                    val cell = row.cells.getOrNull(columnIndex)
                    val value = cell?.text?.toString()?.trim().orEmpty()
                    cells.add(
                        if (value.isEmpty()) {
                            Cell.empty(rowIndex, columnIndex)
                        } else {
                            Cell(
                                address = Cell.addressOf(rowIndex, columnIndex),
                                row = rowIndex,
                                column = columnIndex,
                                kind = CellKind.TEXT,
                                text = value
                            )
                        }
                    )
                }
            }
            return ExtractionTable(
                name = null,
                rowCount = rows.size,
                columnCount = width,
                cells = cells
            )
        }
    }

    private class RowBuilder {
        val cells = ArrayList<CellBuilder>()
    }

    private class CellBuilder {
        val text = StringBuilder()
    }
}
