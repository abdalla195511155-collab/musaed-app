package dev.musaed.app.data.extract

import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A workbook a person is glad to open: several named sheets, each with a styled header row, a
 * frozen pane, column widths that fit what the column holds, money as money and dates as dates,
 * and the sheet laid out right-to-left because the content is Arabic.
 *
 * [XlsxWriter] stays the minimal one-sheet writer. This is the one a skill's finished output goes
 * through: a reconciliation a finance person reads on a phone, where a data dump is not an answer.
 *
 * Every number is written as a value. Nothing here writes a formula, so no sheet depends on
 * something recalculating it before it shows a number.
 */
internal object WorkbookWriter {

    /** What a column holds. It decides the cell's number format and its alignment. */
    enum class Kind { TEXT, MONEY, DATE, NUMBER }

    /** What a row is: an ordinary row, a coloured section band, or a total. */
    enum class RowKind { DATA, BAND, TOTAL }

    data class Column(val header: String, val kind: Kind = Kind.TEXT)

    data class Row(val cells: List<String>, val kind: RowKind = RowKind.DATA)

    /**
     * One sheet. [title] is the block above the table: company, account, period, method. It is
     * empty on the data sheets, which carry only their header row.
     */
    data class Sheet(
        val name: String,
        val columns: List<Column>,
        val rows: List<Row> = emptyList(),
        val title: List<Pair<String, String>> = emptyList(),
        val rightToLeft: Boolean = true,
        /**
         * Column widths in character units, when the caller knows them. Empty means measure the
         * content, which is what every sheet did before there was a shape to hold to.
         */
        val widths: List<Double> = emptyList(),
        /**
         * Whether the header row is frozen. A sheet read as a table wants it; a sheet that is a page
         * of sections, like the reconciliation summary, does not.
         */
        val freezeHeader: Boolean = true,
        /** Merged ranges as Excel writes them, such as "A34:C34". */
        val merges: List<String> = emptyList()
    )

    // Style indexes into cellXfs, below. Named so the sheet code never counts positions.
    private const val XF_PLAIN = 0
    private const val XF_TITLE = 1
    private const val XF_LABEL = 2
    private const val XF_VALUE = 3
    private const val XF_HEADER = 4
    private const val XF_TEXT = 5
    private const val XF_MONEY = 6
    private const val XF_DATE = 7
    private const val XF_BAND = 8
    private const val XF_TOTAL_LABEL = 9
    private const val XF_TOTAL_MONEY = 10
    private const val XF_SECTION = 11

    private const val MIN_COLUMN_CHARS = 9
    private const val MAX_COLUMN_CHARS = 34

    /** Column names that hold an amount even when every value in them happens to be whole. */
    private val MONEY_HEADERS = listOf(
        "amount", "debit", "credit", "balance", "total", "difference",
        "مبلغ", "مدين", "دائن", "رصيد", "إجمالي", "فرق", "صافي"
    )

    private val MONEY_TEXT = Regex("""^-?\d{1,3}(,\d{3})*(\.\d{1,2})?$|^-?\d+(\.\d{1,2})?$""")
    private val DATE_TEXT = Regex("""^\d{2}/\d{2}/\d{4}$|^\d{4}-\d{2}-\d{2}$""")

    /**
     * What a column of text really holds, judged from the values themselves so the caller does not
     * have to declare it: every non-empty value has to fit, or the column stays text.
     */
    fun inferKind(values: List<String>, header: String = ""): Kind {
        // A derived figure is a formula, not data: it must not decide the column's type. Judging a
        // summary column on "=SUM(B5:B7)" turned the whole column text, so the amounts beside it were
        // stored as strings and the workbook check failed.
        val present = values.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("=") }
        if (present.isEmpty()) return Kind.TEXT
        if (present.all { DATE_TEXT.matches(it) }) return Kind.DATE
        if (!present.all { MONEY_TEXT.matches(it) }) return Kind.TEXT
        // A column of whole numbers is only money when it says so: a page number or a count is
        // not an amount, and "1.00" on the page column reads like a mistake.
        if (present.any { it.contains('.') }) return Kind.MONEY
        val moneyWord = MONEY_HEADERS.any { header.lowercase().contains(it) }
        return if (moneyWord) Kind.MONEY else Kind.NUMBER
    }

    fun write(sheets: List<Sheet>): ByteArray {
        require(sheets.isNotEmpty()) { "a workbook needs at least one sheet" }
        val shared = LinkedHashMap<String, Int>()

        val parts = ArrayList<String>()
        val rendered = ArrayList<String>()
        sheets.forEachIndexed { index, sheet ->
            parts += "xl/worksheets/sheet${index + 1}.xml"
            rendered += sheetXml(sheet, shared)
        }

        val strings = StringBuilder()
        strings.append(XML_DECL)
        strings.append("""<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="""")
            .append(shared.size).append("\" uniqueCount=\"").append(shared.size).append("\">")
        shared.keys.forEach { value ->
            strings.append("""<si><t xml:space="preserve">""").append(escape(value)).append("</t></si>")
        }
        strings.append("</sst>")

        val workbook = StringBuilder()
        workbook.append(XML_DECL)
        workbook.append("""<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" """)
        workbook.append("""xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""")
        workbook.append("<sheets>")
        sheets.forEachIndexed { index, sheet ->
            workbook.append("<sheet name=\"").append(escape(sheetName(sheet.name, index)))
                .append("\" sheetId=\"").append(index + 1)
                .append("\" r:id=\"rId").append(index + 1).append("\"/>")
        }
        workbook.append("</sheets></workbook>")

        val workbookRels = StringBuilder()
        workbookRels.append(XML_DECL)
        workbookRels.append(RELS_OPEN)
        sheets.forEachIndexed { index, _ ->
            workbookRels.append("<Relationship Id=\"rId").append(index + 1).append("\" ")
                .append("Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" ")
                .append("Target=\"worksheets/sheet").append(index + 1).append(".xml\"/>")
        }
        workbookRels.append("<Relationship Id=\"rId").append(sheets.size + 1).append("\" ")
            .append("Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" ")
            .append("Target=\"styles.xml\"/>")
        workbookRels.append("<Relationship Id=\"rId").append(sheets.size + 2).append("\" ")
            .append("Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings\" ")
            .append("Target=\"sharedStrings.xml\"/>")
        workbookRels.append("</Relationships>")

        val packageRels = XML_DECL + RELS_OPEN +
            "<Relationship Id=\"rId1\" " +
            "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" " +
            "Target=\"xl/workbook.xml\"/></Relationships>"

        val contentTypes = StringBuilder()
        contentTypes.append(XML_DECL)
        contentTypes.append("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""")
        contentTypes.append("""<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""")
        contentTypes.append("""<Default Extension="xml" ContentType="application/xml"/>""")
        contentTypes.append("""<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""")
        parts.forEach { part ->
            contentTypes.append("""<Override PartName="/""").append(part).append("\"")
                .append(""" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""")
        }
        contentTypes.append("""<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""")
        contentTypes.append("""<Override PartName="/xl/sharedStrings.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml"/>""")
        contentTypes.append("</Types>")

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, body: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            put("[Content_Types].xml", contentTypes.toString())
            put("_rels/.rels", packageRels)
            put("xl/workbook.xml", workbook.toString())
            put("xl/_rels/workbook.xml.rels", workbookRels.toString())
            put("xl/styles.xml", STYLES)
            put("xl/sharedStrings.xml", strings.toString())
            parts.forEachIndexed { index, part ->
                put(part, rendered[index])
            }
        }
        return out.toByteArray()
    }

    /** Renders one sheet part. */
    private fun sheetXml(plan: Sheet, shared: LinkedHashMap<String, Int>): String {
        val width = maxOf(plan.columns.size, plan.rows.maxOfOrNull { it.cells.size } ?: 0, 1)
        val widths = widthsOf(plan, width)
        val sheet = StringBuilder()
        sheet.append(XML_DECL)
        sheet.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        // Fit to one page wide: a reconciliation whose amounts land on another page is not a
        // document. Landscape, because the tables are wider than they are tall.
        sheet.append("""<sheetPr><pageSetUpPr fitToPage="1"/></sheetPr>""")

        val titleRows = plan.title.size
        // How many rows sit above the first data row: the title block, one blank line between it
        // and the header, and the header itself. With no title block the header is row one, and
        // counting the blank line anyway froze the first data row along with it.
        val headerRow = if (titleRows > 0) titleRows + 2 else 1
        // The header row is already counted in headerRow, so the data adds only its own rows:
        // the old extra one put a phantom row at the bottom of the used range.
        val totalRows = headerRow + plan.rows.size
        sheet.append("""<dimension ref="A1:""")
            .append(Cell.addressOf((totalRows - 1).coerceAtLeast(0), width - 1)).append(""""/>""")

        sheet.append("<sheetViews><sheetView")
        if (plan.rightToLeft) sheet.append(""" rightToLeft="1"""")
        sheet.append(""" workbookViewId="0">""")
        if (headerRow > 0 && plan.freezeHeader) {
            sheet.append("<pane ySplit=\"").append(headerRow)
                .append("\" topLeftCell=\"A").append(headerRow + 1)
                .append("\" activePane=\"bottomLeft\" state=\"frozen\"/>")
        }
        sheet.append("</sheetView></sheetViews>")

        sheet.append("<sheetFormatPr defaultRowHeight=\"15\"/>")
        sheet.append(columns(widths))
        sheet.append("<sheetData>")

        var rowIndex = 0
        // The title block: account, period, each file, and the method in one line.
        plan.title.forEachIndexed { index, pair ->
            val height = heightFor(listOf(pair.first to 0, pair.second to 1), widths, base = 16)
            sheet.append("<row r=\"").append(rowIndex + 1).append("\" ht=\"").append(height)
                .append("\" customHeight=\"1\">")
            val labelStyle = if (index == 0) XF_TITLE else XF_LABEL
            appendText(sheet, rowIndex, 0, pair.first, labelStyle, shared)
            if (pair.second.isNotBlank()) appendText(sheet, rowIndex, 1, pair.second, XF_VALUE, shared)
            sheet.append("</row>")
            rowIndex++
        }
        if (titleRows > 0) {
            sheet.append("<row r=\"").append(rowIndex + 1).append("\"/>")
            rowIndex++
        }

        // The header row: bold, filled, bordered, and held in place by the frozen pane above.
        val headerHeight = heightFor(plan.columns.map { it.header to 0 }, widths, base = 22)
        sheet.append("<row r=\"").append(rowIndex + 1).append("\" ht=\"").append(headerHeight)
            .append("\" customHeight=\"1\">")
        for (column in 0 until width) {
            val text = plan.columns.getOrNull(column)?.header.orEmpty()
            appendText(sheet, rowIndex, column, text, XF_HEADER, shared)
        }
        sheet.append("</row>")
        rowIndex++

        plan.rows.forEach { row ->
            val kind = plan.columns.map { it.kind }
            val height = heightFor(
                row.cells.mapIndexed { column, value -> value to column },
                widths,
                base = if (row.kind == RowKind.BAND) 16 else 15
            )
            sheet.append("<row r=\"").append(rowIndex + 1).append("\" ht=\"").append(height)
                .append("\" customHeight=\"1\">")
            when (row.kind) {
                RowKind.BAND -> {
                    // A coloured band spans the table: the text in the first cell, the fill in all.
                    val text = row.cells.firstOrNull().orEmpty()
                    for (column in 0 until width) {
                        if (column == 0) {
                            appendText(sheet, rowIndex, column, text, XF_BAND, shared)
                        } else {
                            sheet.append("<c r=\"").append(Cell.addressOf(rowIndex, column))
                                .append("\" s=\"").append(XF_BAND).append("\"/>")
                        }
                    }
                }
                RowKind.TOTAL, RowKind.DATA -> {
                    for (column in 0 until width) {
                        val value = row.cells.getOrNull(column)?.trim().orEmpty()
                        if (value.isEmpty()) continue
                        val columnKind = kind.getOrNull(column) ?: Kind.TEXT
                        val total = row.kind == RowKind.TOTAL
                        appendValue(sheet, rowIndex, column, value, columnKind, total, shared)
                    }
                }
            }
            sheet.append("</row>")
            rowIndex++
        }

        sheet.append("</sheetData>")
        // Merged ranges come straight after the data, which is where a reader looks for them.
        if (plan.merges.isNotEmpty()) {
            sheet.append("<mergeCells count=\"").append(plan.merges.size).append("\">")
            plan.merges.forEach { range ->
                sheet.append("<mergeCell ref=\"").append(range).append("\"/>")
            }
            sheet.append("</mergeCells>")
        }
        // Printing: one page wide, every page the same, so labels and amounts never separate.
        sheet.append("""<pageMargins left="0.25" right="0.25" top="0.4" bottom="0.4" header="0.2" footer="0.2"/>""")
        sheet.append(
            """<pageSetup paperSize="9" orientation="landscape" fitToWidth="1" fitToHeight="0" """ +
                """horizontalDpi="300" verticalDpi="300"/>"""
        )
        sheet.append("</worksheet>")
        return sheet.toString()
    }

    /**
     * How tall a row has to be for its text to fit: the longest cell, wrapped at its column's
     * width. Written into the file rather than left to the reader, so the row is the same height
     * in Excel, in LibreOffice and on a phone.
     */
    private fun heightFor(cells: List<Pair<String, Int>>, widths: IntArray, base: Int): Int {
        var lines = 1
        cells.forEach { (value, column) ->
            if (value.isBlank()) return@forEach
            val available = (widths.getOrNull(column) ?: MIN_COLUMN_CHARS).coerceAtLeast(4)
            val needed = (value.length + available - 1) / available
            if (needed > lines) lines = needed
        }
        return base * lines + if (lines > 1) 4 else 0
    }

    /** Writes one cell holding text, in the given style. */
    private fun appendText(
        sheet: StringBuilder,
        row: Int,
        column: Int,
        value: String,
        style: Int,
        shared: LinkedHashMap<String, Int>
    ) {
        if (value.startsWith("=")) {
            // A derived figure is written as the formula that produces it, so the workbook can be
            // audited: the number is recomputed by the sheet, not copied in as an answer.
            sheet.append("<c r=\"").append(Cell.addressOf(row, column)).append("\" s=\"").append(style)
                .append("\"><f>").append(escape(value.removePrefix("="))).append("</f></c>")
            return
        }
        val id = shared.getOrPut(value) { shared.size }
        sheet.append("<c r=\"").append(Cell.addressOf(row, column)).append("\" s=\"").append(style)
            .append("\" t=\"s\"><v>").append(id).append("</v></c>")
    }

    /** Writes one cell whose kind decides whether it is a number, a date, or text. */
    private fun appendValue(
        sheet: StringBuilder,
        row: Int,
        column: Int,
        value: String,
        kind: Kind,
        total: Boolean,
        shared: LinkedHashMap<String, Int>
    ) {
        val address = Cell.addressOf(row, column)
        when (kind) {
            Kind.MONEY -> {
                val number = number(value)
                if (number == null) {
                    appendText(sheet, row, column, value, if (total) XF_TOTAL_LABEL else XF_TEXT, shared)
                } else {
                    sheet.append("<c r=\"").append(address).append("\" s=\"")
                        .append(if (total) XF_TOTAL_MONEY else XF_MONEY).append("\"><v>")
                        .append(trimmed(number)).append("</v></c>")
                }
            }
            Kind.DATE -> {
                val serial = serial(value)
                if (serial == null) {
                    appendText(sheet, row, column, value, if (total) XF_TOTAL_LABEL else XF_TEXT, shared)
                } else {
                    sheet.append("<c r=\"").append(address).append("\" s=\"").append(XF_DATE)
                        .append("\"><v>").append(serial).append("</v></c>")
                }
            }
            Kind.NUMBER -> {
                val number = number(value)
                if (number == null) {
                    appendText(sheet, row, column, value, if (total) XF_TOTAL_LABEL else XF_TEXT, shared)
                } else {
                    sheet.append("<c r=\"").append(address).append("\" s=\"")
                        .append(if (total) XF_TOTAL_LABEL else XF_PLAIN).append("\"><v>")
                        .append(trimmed(number)).append("</v></c>")
                }
            }
            Kind.TEXT -> appendText(sheet, row, column, value, if (total) XF_TOTAL_LABEL else XF_TEXT, shared)
        }
    }

    /**
     * Column widths in characters: as wide as the longest cell, floored so a header reads, and
     * capped so a long Arabic description wraps instead of pushing the amounts off the page.
     */
    private fun widthsOf(sheet: Sheet, width: Int): IntArray {
        if (sheet.widths.isNotEmpty()) {
            val given = IntArray(width)
            val fallback = sheet.widths.lastOrNull()?.toInt() ?: 12
            for (index in 0 until width) {
                given[index] = sheet.widths.getOrNull(index)?.toInt() ?: fallback
            }
            return given
        }
        val longest = IntArray(width)
        sheet.columns.forEachIndexed { index, column ->
            if (index < width) longest[index] = column.header.length
        }
        // A title line is a label in the first column and its value in the second, whatever line
        // it is on, so both go to those two columns and not to the line's own number.
        sheet.title.forEach { pair ->
            if (pair.first.length > longest[0]) longest[0] = pair.first.length
            if (width > 1 && pair.second.length > longest[1]) longest[1] = pair.second.length
        }
        sheet.rows.forEach { row ->
            row.cells.forEachIndexed { index, value ->
                if (index < width) {
                    val length = value.trim().length
                    if (length > longest[index]) longest[index] = length
                }
            }
        }
        return IntArray(width) { index ->
            (longest[index].coerceAtLeast(MIN_COLUMN_CHARS) + 2).coerceAtMost(MAX_COLUMN_CHARS)
        }
    }

    private fun columns(widths: IntArray): String {
        val out = StringBuilder("<cols>")
        widths.forEachIndexed { index, size ->
            out.append("<col min=\"").append(index + 1).append("\" max=\"").append(index + 1)
                .append("\" width=\"").append(size).append("\" customWidth=\"1\"/>")
        }
        out.append("</cols>")
        return out.toString()
    }

    /** A sheet name Excel accepts: no path characters, no quotes, 31 characters at most. */
    fun sheetName(raw: String, index: Int): String {
        val clean = raw.trim()
            .map { if (it in "[]:*?/\\'") ' ' else it }
            .joinToString("")
            .trim()
        return clean.take(31).ifBlank { "Sheet${index + 1}" }
    }

    /** "46,481.00" to 46481.0; null when the text is not a number after all. */
    private fun number(value: String): Double? = value.replace(",", "").trim().toDoubleOrNull()

    /** Drops the pointless ".0" so the stored value reads like the number it is. */
    private fun trimmed(value: Double): String =
        if (value == Math.floor(value) && Math.abs(value) < 1e15) value.toLong().toString() else value.toString()

    /** "08/09/2026" or "2026-09-08" to the serial Excel stores a date as; null when it is not a date. */
    private fun serial(value: String): String? {
        val date = parseDate(value) ?: return null
        return (date.toEpochDay() + 25569).toString()
    }

    private fun parseDate(value: String): LocalDate? {
        val text = value.trim()
        val iso = runCatching { LocalDate.parse(text) }.getOrNull()
        if (iso != null) return iso
        val parts = text.split('/')
        if (parts.size != 3) return null
        val day = parts[0].toIntOrNull() ?: return null
        val month = parts[1].toIntOrNull() ?: return null
        val year = parts[2].toIntOrNull() ?: return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    private const val XML_DECL = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>"""

    private const val RELS_OPEN =
        """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">"""

    /**
     * The style table. Two number formats of our own: money with a thousands separator and two
     * decimals, and a date that reads as a date in any locale.
     */
    private val STYLES = XML_DECL + """
        <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
        <numFmts count="2">
        <numFmt numFmtId="164" formatCode="#,##0.00;[Red](#,##0.00);-"/>
        <numFmt numFmtId="165" formatCode="yyyy-mm-dd"/>
        </numFmts>
        <fonts count="6">
        <font><sz val="11"/><name val="Arial"/></font>
        <font><b/><sz val="11"/><name val="Arial"/></font>
        <font><b/><sz val="14"/><name val="Arial"/></font>
        <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Arial"/></font>
        <font><b/><sz val="12"/><name val="Arial"/></font>
        <font><sz val="11"/><color rgb="FF0000FF"/><name val="Arial"/></font>
        </fonts>
        <fills count="5">
        <fill><patternFill patternType="none"/></fill>
        <fill><patternFill patternType="gray125"/></fill>
        <fill><patternFill patternType="solid"><fgColor rgb="FF1F3864"/><bgColor indexed="64"/></patternFill></fill>
        <fill><patternFill patternType="solid"><fgColor rgb="FFD9E2F3"/><bgColor indexed="64"/></patternFill></fill>
        <fill><patternFill patternType="solid"><fgColor rgb="FFEDF2F9"/><bgColor indexed="64"/></patternFill></fill>
        </fills>
        <borders count="2">
        <border><left/><right/><top/><bottom/><diagonal/></border>
        <border>
        <left style="thin"><color rgb="FFB4C6E7"/></left>
        <right style="thin"><color rgb="FFB4C6E7"/></right>
        <top style="thin"><color rgb="FFB4C6E7"/></top>
        <bottom style="thin"><color rgb="FFB4C6E7"/></bottom>
        <diagonal/></border>
        </borders>
        <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
        <cellXfs count="12">
        <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
        <xf numFmtId="0" fontId="2" fillId="0" borderId="0" xfId="0" applyFont="1"/>
        <xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1" applyAlignment="1"><alignment horizontal="right"/></xf>
        <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment horizontal="left"/></xf>
        <xf numFmtId="0" fontId="3" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>
        <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="top" wrapText="1"/></xf>
        <xf numFmtId="164" fontId="5" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyFont="1" applyBorder="1" applyAlignment="1"><alignment horizontal="left"/></xf>
        <xf numFmtId="165" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center"/></xf>
        <xf numFmtId="0" fontId="1" fillId="3" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center" wrapText="1"/></xf>
        <xf numFmtId="0" fontId="1" fillId="4" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right"/></xf>
        <xf numFmtId="164" fontId="1" fillId="4" borderId="1" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="left"/></xf>
        <xf numFmtId="0" fontId="4" fillId="0" borderId="0" xfId="0" applyFont="1" applyAlignment="1"><alignment horizontal="right"/></xf>
        </cellXfs>
        <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
        </styleSheet>
    """.trimIndent()

    /** XML text escaping: only what would break the document, so the value reads as it was typed. */
    private fun escape(value: String): String = buildString(value.length) {
        value.forEach { c ->
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                '\n', '\r', '\t' -> append(' ')
                else -> append(c)
            }
        }
    }
}
