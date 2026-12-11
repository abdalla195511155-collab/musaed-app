package dev.musaed.app.data.extract

/**
 * RFC 4180 delimited text: quoted fields, doubled quotes inside a quoted field, and newlines that
 * belong to a field instead of ending a row.
 */
internal object Csv {

    data class Parsed(val rows: List<List<String>>, val delimiter: Char, val malformedReason: String?)

    fun parse(text: String, delimiter: Char): Parsed {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var index = 0
        var quotedField = false
        var sawAny = false
        var unterminatedQuote = false

        fun endField() {
            row.add(field.toString())
            field.setLength(0)
            quotedField = false
        }

        fun endRow() {
            endField()
            rows.add(row)
            row = ArrayList()
            sawAny = false
        }

        while (index < text.length) {
            val c = text[index]
            if (quotedField) {
                when {
                    c == '"' && index + 1 < text.length && text[index + 1] == '"' -> {
                        field.append('"')
                        index += 2
                    }
                    c == '"' -> {
                        quotedField = false
                        index++
                    }
                    else -> {
                        field.append(c)
                        index++
                    }
                }
                continue
            }
            when {
                c == '"' && field.isEmpty() -> {
                    quotedField = true
                    sawAny = true
                    index++
                }
                c == delimiter -> {
                    endField()
                    sawAny = true
                    index++
                }
                c == '\n' -> {
                    endRow()
                    index++
                }
                c == '\r' -> {
                    endRow()
                    index += if (index + 1 < text.length && text[index + 1] == '\n') 2 else 1
                }
                else -> {
                    field.append(c)
                    sawAny = true
                    index++
                }
            }
        }
        if (quotedField) unterminatedQuote = true
        if (sawAny || field.isNotEmpty() || row.isNotEmpty()) endRow()

        val reason = if (unterminatedQuote) "the file ends inside a quoted field" else null
        return Parsed(rows = rows, delimiter = delimiter, malformedReason = reason)
    }

    /** Renders rows back to delimited text, quoting only the fields that need it. */
    fun render(rows: List<List<String>>, delimiter: Char): String = rows.joinToString("\n") { row ->
        row.joinToString(delimiter.toString()) { field -> renderField(field, delimiter) }
    }

    private fun renderField(field: String, delimiter: Char): String {
        val needsQuotes = field.any { it == delimiter || it == '"' || it == '\n' || it == '\r' } ||
            field.startsWith(" ") || field.endsWith(" ")
        if (!needsQuotes) return field
        return "\"" + field.replace("\"", "\"\"") + "\""
    }
}

/** CSV and TSV: one table block, cells addressed A1, B1, ... */
internal object DelimitedText {

    fun extract(bytes: ByteArray, delimiter: Char, type: DocumentType): ExtractionResult {
        if (Encodings.looksBinary(bytes)) {
            return ExtractionResult.unsupported(type, "the file looks binary, not delimited text")
        }
        val decoded = Encodings.decode(bytes)
        val parsed = Csv.parse(decoded.text, delimiter)
        val rows = parsed.rows.filterNot { row -> row.size == 1 && row[0].isBlank() }
        if (rows.isEmpty()) {
            return ExtractionResult.unsupported(type, "the file has no rows")
        }

        val width = rows.maxOf { it.size }
        val cells = ArrayList<Cell>(rows.size * width)
        rows.forEachIndexed { rowIndex, row ->
            for (columnIndex in 0 until width) {
                val value = row.getOrNull(columnIndex).orEmpty()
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

        val table = ExtractionTable(
            name = null,
            rowCount = rows.size,
            columnCount = width,
            cells = cells
        )
        val warnings = buildList {
            if (parsed.malformedReason != null) add(parsed.malformedReason)
            if (decoded.lossy) add("decoded as ${decoded.charset}: the file was not valid UTF-8 or Windows-1256")
        }
        val status = if (warnings.isEmpty()) ExtractionStatus.OK else ExtractionStatus.PARTIAL
        return ExtractionResult(
            type = type,
            status = status,
            text = Csv.render(rows, delimiter),
            blocks = listOf(Block.Table(table)),
            pageCount = 0,
            encoding = decoded.charset,
            reason = warnings.firstOrNull(),
            warnings = warnings
        )
    }
}

/** Plain text: paragraphs split on blank lines, one page, encoding reported. */
internal object PlainText {

    fun extract(bytes: ByteArray): ExtractionResult {
        if (Encodings.looksBinary(bytes)) {
            return ExtractionResult.unsupported(DocumentType.TXT, "the file looks binary, not text")
        }
        val decoded = Encodings.decode(bytes)
        val text = TextUtil.tidy(decoded.text)
        if (text.isEmpty()) {
            return ExtractionResult.unsupported(DocumentType.TXT, "the file has no text")
        }
        val warnings = if (decoded.lossy) {
            listOf("decoded as ${decoded.charset}: the file was not valid UTF-8 or Windows-1256")
        } else {
            emptyList()
        }
        val paragraphs = text.split(Regex("\n\\s*\n"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { Block.Paragraph(it) }
        return ExtractionResult(
            type = DocumentType.TXT,
            status = if (warnings.isEmpty()) ExtractionStatus.OK else ExtractionStatus.PARTIAL,
            text = text,
            blocks = paragraphs,
            pageCount = 1,
            encoding = decoded.charset,
            reason = warnings.firstOrNull(),
            warnings = warnings
        )
    }
}
