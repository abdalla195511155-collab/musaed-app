package dev.musaed.app.data.extract

import java.time.LocalDate
import kotlin.math.floor

/**
 * XLSX: every sheet, every cell, numbers kept as numbers.
 *
 * The old reader only looked at xl/sharedStrings.xml, so a sheet of numbers came out as nothing at
 * all. This walks the workbook to find the real sheet parts in workbook order, resolves the shared
 * string table, keeps each cell at the address the file gives it (so gaps and empty cells stay
 * visible), and turns date-formatted numbers into dates instead of raw serials.
 */
internal object XlsxExtractor {

    private const val MAX_CELLS = 200_000

    fun extract(bytes: ByteArray): ExtractionResult {
        val entries = OoxmlZip.readOrNull(bytes)
            ?: return ExtractionResult.unsupported(
                DocumentType.XLSX,
                "not a readable XLSX: the zip container is corrupt or truncated"
            )
        val workbook = OoxmlZip.text(entries, "xl/workbook.xml")
            ?: return ExtractionResult.unsupported(DocumentType.XLSX, "xl/workbook.xml is missing, so this is not an XLSX")
        val shared = readSharedStrings(entries)
        val styles = readStyles(entries)
        val sheets = readSheets(entries, workbook)
        if (sheets.isEmpty()) {
            return ExtractionResult.unsupported(DocumentType.XLSX, "the workbook has no sheets")
        }

        val blocks = ArrayList<Block>()
        val warnings = ArrayList<String>()
        val text = StringBuilder()
        var cellBudget = MAX_CELLS

        sheets.forEach { sheet ->
            val xml = OoxmlZip.text(entries, sheet.part)
            if (xml == null) {
                warnings.add("sheet '${sheet.name}' is listed in the workbook but its part is missing")
                return@forEach
            }
            val table = readSheet(xml, sheet.name, shared, styles, cellBudget)
            cellBudget -= table.cells.size
            blocks.add(Block.Table(table))
            if (text.isNotEmpty()) text.append("\n\n")
            text.append("## ").append(sheet.name).append('\n')
            for (rowIndex in 0 until table.rowCount) {
                text.append(table.rowText(rowIndex).joinToString("\t")).append('\n')
            }
            if (cellBudget <= 0) {
                warnings.add("the workbook is larger than $MAX_CELLS cells; the rest was not read")
            }
        }

        val tidyText = TextUtil.tidy(text.toString())
        if (tidyText.isEmpty()) {
            return ExtractionResult.unsupported(DocumentType.XLSX, "the workbook has no cell values")
        }
        return ExtractionResult(
            type = DocumentType.XLSX,
            status = if (warnings.isEmpty()) ExtractionStatus.OK else ExtractionStatus.PARTIAL,
            text = tidyText,
            blocks = blocks,
            pageCount = sheets.size,
            reason = warnings.firstOrNull(),
            warnings = warnings
        )
    }

    private data class Sheet(val name: String, val part: String)

    /** Sheet names and their parts, in workbook order, via the workbook relationships. */
    private fun readSheets(entries: Map<String, ByteArray>, workbook: String): List<Sheet> {
        val rels = HashMap<String, String>()
        OoxmlZip.text(entries, "xl/_rels/workbook.xml.rels")?.let { xml ->
            TinyXml.walk(xml) { event ->
                if (event is TinyXml.Event.Start && TinyXml.localName(event.name) == "Relationship") {
                    val id = event.attributes["Id"]
                    val target = event.attributes["Target"]
                    if (id != null && target != null) rels[id] = normalisePart(target)
                }
            }
        }

        val sheets = ArrayList<Sheet>()
        TinyXml.walk(workbook) { event ->
            if (event is TinyXml.Event.Start && TinyXml.localName(event.name) == "sheet") {
                val name = event.attributes["name"] ?: "Sheet${sheets.size + 1}"
                val relId = event.attributes.entries
                    .firstOrNull { TinyXml.localName(it.key) == "id" && it.key.contains(':') }
                    ?.value
                val part = relId?.let { rels[it] }
                if (part != null && entries.containsKey(part)) {
                    sheets.add(Sheet(name, part))
                }
            }
        }
        if (sheets.isNotEmpty()) return sheets

        // No usable relationship data: fall back to the sheet parts themselves, in numeric order.
        return entries.keys
            .filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }
            .sortedBy { part -> part.filter { it.isDigit() }.toIntOrNull() ?: 0 }
            .map { part -> Sheet(part.substringAfterLast('/').removeSuffix(".xml"), part) }
    }

    private fun normalisePart(target: String): String {
        val cleaned = target.removePrefix("/")
        return if (cleaned.startsWith("xl/")) cleaned else "xl/$cleaned"
    }

    private fun readSharedStrings(entries: Map<String, ByteArray>): List<String> {
        val xml = OoxmlZip.text(entries, "xl/sharedStrings.xml") ?: return emptyList()
        val strings = ArrayList<String>()
        val current = StringBuilder()
        var insideItem = false
        var insideText = false
        TinyXml.walk(xml) { event ->
            when (event) {
                is TinyXml.Event.Start -> when (TinyXml.localName(event.name)) {
                    "si" -> {
                        insideItem = true
                        current.setLength(0)
                    }
                    "t" -> insideText = true
                }
                is TinyXml.Event.End -> when (TinyXml.localName(event.name)) {
                    "t" -> insideText = false
                    "si" -> {
                        if (insideItem) strings.add(current.toString())
                        insideItem = false
                    }
                }
                is TinyXml.Event.Text -> if (insideItem && insideText) current.append(event.text)
            }
        }
        return strings
    }

    /** Cell styles that mean "this number is a date". */
    private class Styles(val isDate: List<Boolean>) {
        fun dateOf(styleIndex: Int?): Boolean =
            styleIndex != null && styleIndex >= 0 && styleIndex < isDate.size && isDate[styleIndex]

        companion object {
            val EMPTY = Styles(emptyList())
        }
    }

    private fun readStyles(entries: Map<String, ByteArray>): Styles {
        val xml = OoxmlZip.text(entries, "xl/styles.xml") ?: return Styles.EMPTY
        val customFormats = HashMap<Int, String>()
        val cellFormats = ArrayList<Int>()
        var section = ""
        TinyXml.walk(xml) { event ->
            when (event) {
                is TinyXml.Event.Start -> when (TinyXml.localName(event.name)) {
                    "numFmts" -> section = "numFmts"
                    "cellXfs" -> section = "cellXfs"
                    "numFmt" -> {
                        val id = event.attributes["numFmtId"]?.toIntOrNull()
                        val code = event.attributes["formatCode"]
                        if (id != null && code != null) customFormats[id] = code
                    }
                    "xf" -> if (section == "cellXfs") {
                        cellFormats.add(event.attributes["numFmtId"]?.toIntOrNull() ?: 0)
                    }
                }
                is TinyXml.Event.End -> when (TinyXml.localName(event.name)) {
                    "numFmts", "cellXfs" -> section = ""
                }
                is TinyXml.Event.Text -> Unit
            }
        }
        val flags = cellFormats.map { id -> isDateFormat(id, customFormats[id]) }
        return Styles(flags)
    }

    private fun isDateFormat(numFmtId: Int, code: String?): Boolean {
        if (code != null) {
            val stripped = code
                .replace(Regex("\"[^\"]*\""), "")
                .replace(Regex("\\[[^]]*]"), "")
                .replace(Regex("[^A-Za-z]"), "")
                .lowercase()
            if (stripped.contains('y') || stripped.contains('d')) return true
            if (stripped.contains('m') && (stripped.contains('h') || stripped.contains('s'))) return true
            return false
        }
        return numFmtId in 14..22 || numFmtId in 45..47 || numFmtId in 27..36 || numFmtId in 50..58
    }

    private fun readSheet(
        xml: String,
        sheetName: String,
        shared: List<String>,
        styles: Styles,
        cellBudget: Int
    ): ExtractionTable {
        val cells = ArrayList<Cell>()
        var rowIndex = -1
        var columnIndex = -1
        var cellAddress: String? = null
        var cellType: String? = null
        var styleIndex: Int? = null
        val value = StringBuilder()
        val inline = StringBuilder()
        val formula = StringBuilder()
        var insideValue = false
        var insideInline = false
        var insideFormula = false
        var truncated = false

        fun emit() {
            if (cellAddress == null && rowIndex < 0) return
            val row = rowIndex.coerceAtLeast(0)
            val column = columnIndex.coerceAtLeast(0)
            val address = cellAddress ?: Cell.addressOf(row, column)
            val raw = if (inline.isNotEmpty()) inline.toString() else value.toString()
            // The formula is kept beside the value: a workbook read back for inspection has to show
            // which figures are calculated and which are typed, and the text of the formula is the
            // only thing that can say.
            cells.add(
                buildCell(address, row, column, cellType, styleIndex, raw, shared, styles)
                    .copy(formula = formula.takeIf { it.isNotEmpty() }?.toString())
            )
            cellAddress = null
            cellType = null
            styleIndex = null
            value.setLength(0)
            inline.setLength(0)
            formula.setLength(0)
        }

        TinyXml.walk(xml) { event ->
            if (truncated) return@walk
            when (event) {
                is TinyXml.Event.Start -> when (TinyXml.localName(event.name)) {
                    "row" -> {
                        rowIndex++
                        event.attributes["r"]?.toIntOrNull()?.let { rowIndex = it - 1 }
                        columnIndex = -1
                    }
                    "c" -> {
                        columnIndex++
                        cellType = event.attributes["t"]
                        styleIndex = event.attributes["s"]?.toIntOrNull()
                        val reference = event.attributes["r"]
                        if (reference != null) {
                            val parsed = parseReference(reference)
                            if (parsed != null) {
                                columnIndex = parsed.second
                                rowIndex = parsed.first
                                cellAddress = reference.uppercase()
                            }
                        }
                        if (cells.size >= cellBudget) {
                            truncated = true
                        }
                        if (event.selfClosing) emit()
                    }
                    "v" -> insideValue = true
                    "is" -> insideInline = true
                    "f" -> {
                        insideFormula = true
                        formula.setLength(0)
                    }
                    "t" -> Unit
                }
                is TinyXml.Event.End -> when (TinyXml.localName(event.name)) {
                    "v" -> insideValue = false
                    "is" -> insideInline = false
                    "f" -> insideFormula = false
                    "c" -> emit()
                }
                is TinyXml.Event.Text -> {
                    if (insideValue) value.append(event.text)
                    else if (insideInline) inline.append(event.text)
                    else if (insideFormula) formula.append(event.text)
                }
            }
        }

        val width = cells.maxOfOrNull { it.column + 1 } ?: 0
        val height = cells.maxOfOrNull { it.row + 1 } ?: 0
        val present = cells.associateBy { it.address }
        val filled = ArrayList<Cell>(width * height)
        for (row in 0 until height) {
            for (column in 0 until width) {
                filled.add(present[Cell.addressOf(row, column)] ?: Cell.empty(row, column))
            }
        }
        return ExtractionTable(
            name = sheetName,
            rowCount = height,
            columnCount = width,
            cells = filled
        )
    }

    private fun buildCell(
        address: String,
        row: Int,
        column: Int,
        type: String?,
        styleIndex: Int?,
        raw: String,
        shared: List<String>,
        styles: Styles
    ): Cell {
        if (raw.isEmpty() && type == null) {
            return Cell(address = address, row = row, column = column, kind = CellKind.EMPTY, text = "")
        }
        return when (type) {
            "s" -> {
                val index = raw.trim().toIntOrNull()
                val text = index?.let { shared.getOrNull(it) }.orEmpty()
                if (text.isEmpty()) {
                    Cell(address = address, row = row, column = column, kind = CellKind.EMPTY, text = "")
                } else {
                    Cell(address = address, row = row, column = column, kind = CellKind.TEXT, text = text)
                }
            }
            "inlineStr", "str" -> Cell(
                address = address,
                row = row,
                column = column,
                kind = CellKind.TEXT,
                text = raw
            )
            "b" -> Cell(
                address = address,
                row = row,
                column = column,
                kind = CellKind.BOOLEAN,
                text = if (raw.trim() == "1") "TRUE" else "FALSE",
                boolean = raw.trim() == "1"
            )
            "e" -> Cell(address = address, row = row, column = column, kind = CellKind.ERROR, text = raw)
            "d" -> Cell(address = address, row = row, column = column, kind = CellKind.DATE, text = raw)
            else -> {
                val number = raw.trim().toDoubleOrNull()
                when {
                    number == null -> Cell(
                        address = address,
                        row = row,
                        column = column,
                        kind = CellKind.TEXT,
                        text = raw
                    )
                    styles.dateOf(styleIndex) -> Cell(
                        address = address,
                        row = row,
                        column = column,
                        kind = CellKind.DATE,
                        text = excelDate(number),
                        number = number
                    )
                    else -> Cell(
                        address = address,
                        row = row,
                        column = column,
                        kind = CellKind.NUMBER,
                        text = formatNumber(raw.trim(), number),
                        number = number
                    )
                }
            }
        }
    }

    /** Keeps the digits the file wrote, without exponent noise for ordinary numbers. */
    private fun formatNumber(raw: String, number: Double): String {
        if (number == floor(number) && !raw.contains('e') && !raw.contains('E') && kotlin.math.abs(number) < 1e15) {
            return number.toLong().toString()
        }
        return raw
    }

    /** Excel serial date to an ISO date (or date-time when the serial carries a time). */
    fun excelDate(serial: Double): String {
        val whole = floor(serial).toLong()
        val fraction = serial - whole
        val epochDay = if (whole >= 61) whole - 25569 else whole - 25568
        val date = runCatching { LocalDate.ofEpochDay(epochDay) }.getOrNull()
            ?: return serial.toString()
        if (fraction <= 0.0) return date.toString()
        val seconds = Math.round(fraction * 86_400.0).toInt().coerceIn(0, 86_399)
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val secs = seconds % 60
        return "%s %02d:%02d:%02d".format(date, hours, minutes, secs)
    }

    /** "B3" to (row index 2, column index 1). */
    fun parseReference(reference: String): Pair<Int, Int>? {
        val letters = reference.takeWhile { it.isLetter() }
        val digits = reference.drop(letters.length)
        if (letters.isEmpty() || digits.isEmpty()) return null
        var column = 0
        for (c in letters.uppercase()) {
            if (c !in 'A'..'Z') return null
            column = column * 26 + (c - 'A' + 1)
        }
        val row = digits.toIntOrNull() ?: return null
        return (row - 1) to (column - 1)
    }
}
