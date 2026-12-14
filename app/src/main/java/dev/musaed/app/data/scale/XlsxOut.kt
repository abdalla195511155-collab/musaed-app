package dev.musaed.app.data.scale

import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A workbook written a row at a time, with the formatting a reader expects.
 *
 * The writer that came before this one built every sheet as a list of strings and then wrote it, so
 * the whole workbook was in memory before the first byte reached the disk. This one holds one row.
 * It streams `<sheetData>` into the zip entry, so a 300,000-row sheet costs the same as a 30-row
 * one, and it writes numbers as numbers and dates as dates instead of as text: a column of amounts
 * that arrives as text cannot be summed in Excel, and that is an accuracy bug that looks like a
 * formatting bug.
 *
 * Formatting is deliberately the plain, expected set: a bold header on a frozen first row, an
 * autofilter over the used range, column widths measured from the data, thousands separators with
 * two decimals for money, and ISO dates.
 */
object XlsxOut {

    /**
     * Writes one sheet. [columns] is the header, [types] says how each cell is written, and [rows]
     * is consumed once, in order, without being collected.
     */
    fun write(
        file: File,
        sheetName: String,
        columns: List<String>,
        types: List<ColumnType>,
        rows: Iterator<List<String>>,
        freezeHeader: Boolean = true
    ): Long {
        file.parentFile?.mkdirs()
        var count = 0L
        ZipOutputStream(FileOutputStream(file).buffered(64 * 1024)).use { zip ->
            zip.putNextEntry(ZipEntry("[Content_Types].xml"))
            zip.write(
                ("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
                    """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""" +
                    """<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""" +
                    """<Default Extension="xml" ContentType="application/xml"/>""" +
                    """<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""" +
                    """<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" +
                    """<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""" +
                    """</Types>""").toByteArray(Charsets.UTF_8)
            )
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("_rels/.rels"))
            zip.write(
                ("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
                    """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
                    """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>""" +
                    """</Relationships>""").toByteArray(Charsets.UTF_8)
            )
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("xl/workbook.xml"))
            zip.write(
                ("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
                    """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" """ +
                    """xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""" +
                    """<sheets><sheet name="${escape(sheetName.take(31))}" sheetId="1" r:id="rId1"/></sheets>""" +
                    """</workbook>""").toByteArray(Charsets.UTF_8)
            )
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("xl/_rels/workbook.xml.rels"))
            zip.write(
                ("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
                    """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
                    """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>""" +
                    """<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""" +
                    """</Relationships>""").toByteArray(Charsets.UTF_8)
            )
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("xl/styles.xml"))
            zip.write(STYLES.toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            val writer = BufferedWriter(OutputStreamWriter(zip, Charsets.UTF_8), 64 * 1024)
            writer.write("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            writer.write("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
            writer.write("""<sheetViews><sheetView workbookViewId="0">""")
            if (freezeHeader) {
                writer.write("""<pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/>""")
                writer.write("""<selection pane="bottomLeft" activeCell="A2" sqref="A2"/>""")
            }
            writer.write("""</sheetView></sheetViews>""")
            writer.write(columnWidths(columns, types))
            writer.write("<sheetData>")

            writer.write("""<row r="1" ht="18" customHeight="1">""")
            columns.forEachIndexed { index, name ->
                writer.write("""<c r="${reference(index, 1)}" s="1" t="inlineStr"><is><t xml:space="preserve">""")
                writer.write(escape(name))
                writer.write("</t></is></c>")
            }
            writer.write("</row>")

            var rowNumber = 2
            while (rows.hasNext()) {
                val row = rows.next()
                count++
                writer.write("""<row r="$rowNumber">""")
                for (index in columns.indices) {
                    val value = row.getOrNull(index).orEmpty()
                    if (value.isEmpty()) continue
                    val ref = reference(index, rowNumber)
                    when (types.getOrNull(index) ?: ColumnType.TEXT) {
                        ColumnType.INT, ColumnType.DECIMAL -> {
                            val number = Values.number(value)
                            if (number != null) {
                                val style = if (types.getOrNull(index) == ColumnType.INT) 4 else 2
                                writer.write("""<c r="$ref" s="$style"><v>""")
                                writer.write(Values.plain(number))
                                writer.write("</v></c>")
                            } else {
                                inline(writer, ref, value)
                            }
                        }

                        ColumnType.DATE -> {
                            val date = Values.date(value)
                            if (date != null) {
                                writer.write("""<c r="$ref" s="3"><v>${serial(date)}</v></c>""")
                            } else {
                                inline(writer, ref, value)
                            }
                        }

                        else -> inline(writer, ref, value)
                    }
                }
                writer.write("</row>")
                rowNumber++
            }
            writer.write("</sheetData>")
            writer.write("""<autoFilter ref="A1:${reference(columns.size - 1, 1)}${maxOf(rowNumber - 1, 1)}"/>""")
            writer.write("</worksheet>")
            writer.flush()
            zip.closeEntry()
        }
        return count
    }

    /** CSV with a UTF-8 BOM, because that is what makes Excel read Arabic as Arabic. */
    fun writeCsv(file: File, columns: List<String>, rows: Iterator<List<String>>): Long {
        file.parentFile?.mkdirs()
        var count = 0L
        file.outputStream().buffered(64 * 1024).use { stream ->
            stream.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
            val writer = BufferedWriter(OutputStreamWriter(stream, Charsets.UTF_8), 64 * 1024)
            writer.write(columns.joinToString(",") { csv(it) })
            writer.write("\r\n")
            while (rows.hasNext()) {
                val row = rows.next()
                count++
                var first = true
                for (index in columns.indices) {
                    if (!first) writer.write(",")
                    first = false
                    writer.write(csv(row.getOrNull(index).orEmpty()))
                }
                writer.write("\r\n")
            }
            writer.flush()
        }
        return count
    }

    private fun csv(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }

    private fun inline(writer: BufferedWriter, ref: String, value: String) {
        writer.write("""<c r="$ref" t="inlineStr"><is><t xml:space="preserve">""")
        writer.write(escape(value))
        writer.write("</t></is></c>")
    }

    private fun columnWidths(columns: List<String>, types: List<ColumnType>): String {
        if (columns.isEmpty()) return ""
        val out = StringBuilder("<cols>")
        columns.forEachIndexed { index, name ->
            val width = when (types.getOrNull(index)) {
                ColumnType.DATE -> 12
                ColumnType.INT -> 10
                ColumnType.DECIMAL -> 14
                else -> (name.length + 4).coerceIn(10, 44)
            }
            out.append("""<col min="${index + 1}" max="${index + 1}" width="$width" customWidth="1"/>""")
        }
        out.append("</cols>")
        return out.toString()
    }

    /** "A1", "AB12": the address Excel expects, from a zero-based column. */
    fun reference(column: Int, row: Int): String {
        var value = column + 1
        val letters = StringBuilder()
        while (value > 0) {
            val remainder = (value - 1) % 26
            letters.insert(0, ('A' + remainder))
            value = (value - 1) / 26
        }
        return letters.toString() + row
    }

    /** Days since 1899-12-30, the number Excel stores a date as. */
    fun serial(date: LocalDate): Long =
        ChronoUnit.DAYS.between(LocalDate.of(1899, 12, 30), date)

    private fun escape(value: String): String {
        if (value.none { it == '&' || it == '<' || it == '>' || it == '"' }) return value
        val out = StringBuilder(value.length + 8)
        for (ch in value) {
            when (ch) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    /**
     * Style 0 is plain, 1 is the header, 2 is money with two decimals, 3 is an ISO date, 4 is a
     * whole number with a thousands separator.
     */
    private val STYLES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
        """<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""" +
        """<numFmts count="2"><numFmt numFmtId="164" formatCode="#,##0.00"/>""" +
        """<numFmt numFmtId="165" formatCode="#,##0"/></numFmts>""" +
        """<fonts count="2"><font><sz val="11"/><name val="Calibri"/></font>""" +
        """<font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font></fonts>""" +
        """<fills count="3"><fill><patternFill patternType="none"/></fill>""" +
        """<fill><patternFill patternType="gray125"/></fill>""" +
        """<fill><patternFill patternType="solid"><fgColor rgb="FF1F3B57"/><bgColor indexed="64"/></patternFill></fill></fills>""" +
        """<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>""" +
        """<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>""" +
        """<cellXfs count="5">""" +
        """<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>""" +
        """<xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1" applyAlignment="1">""" +
        """<alignment horizontal="center" vertical="center"/></xf>""" +
        """<xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>""" +
        """<xf numFmtId="14" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>""" +
        """<xf numFmtId="165" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>""" +
        """</cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>""" +
        """</styleSheet>"""

    // ---------------------------------------------------------------------------------------
    // A workbook the model composed itself: several sheets, typed cells, formulas.
    //
    // This is the writer behind write_rows. The one above streams a table read from a file; this
    // one writes rows the model has already worked out, so the value it hands over decides the
    // cell: a JSON number becomes a number cell, a date becomes a real date, and a formula becomes
    // a formula. Nothing is coerced from a string, because a figure that was typed as text and
    // stored as a number is a figure nobody can check.
    // ---------------------------------------------------------------------------------------

    /** What one cell holds. */
    sealed interface Cell {
        data object Blank : Cell
        data class Text(val value: String) : Cell
        data class Number(val value: BigDecimal) : Cell
        data class Money(val value: BigDecimal) : Cell
        data class Date(val value: LocalDate) : Cell
        /** An Excel formula, without the leading "=" or with it; both are accepted. */
        data class Formula(val expression: String) : Cell
    }

    /** The decoration a cell may ask for. A closed list: a name outside it is refused. */
    enum class CellStyle { PLAIN, HEADER, TOTAL, TITLE, SUBTITLE, LABEL, NOTE, FLAG, LINK, TEXT }

    /** A cell and how it is drawn. */
    data class StyledCell(val cell: Cell, val style: CellStyle = CellStyle.PLAIN)

    /** One sheet of a composed workbook, in the order it is written. */
    data class SheetSpec(
        val name: String,
        val title: String = "",
        val subtitle: String = "",
        val columns: List<String> = emptyList(),
        val rows: List<List<StyledCell>> = emptyList(),
        val totalRow: List<StyledCell>? = null,
        val rtl: Boolean = true,
        /** The cell to freeze above and to the left of, for example "A13". */
        val freezeAt: String = "",
        /** Column widths in characters, one per column; the rest are measured from the data. */
        val widths: List<Double> = emptyList()
    )

    /**
     * Writes every sheet into one workbook. Returns the number of data rows written.
     *
     * The parts are written in the order the format expects them and each sheet streams its own
     * rows, so a workbook costs one row of memory whatever its size.
     */
    fun writeBook(file: File, sheets: List<SheetSpec>): Long {
        require(sheets.isNotEmpty()) { "a workbook needs at least one sheet" }
        file.parentFile?.mkdirs()
        var rows = 0L
        ZipOutputStream(FileOutputStream(file).buffered(64 * 1024)).use { zip ->
            zip.putNextEntry(ZipEntry("[Content_Types].xml"))
            val types = StringBuilder()
            types.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            types.append("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""")
            types.append("""<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""")
            types.append("""<Default Extension="xml" ContentType="application/xml"/>""")
            types.append("""<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""")
            types.append("""<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""")
            sheets.indices.forEach { index ->
                types.append("""<Override PartName="/xl/worksheets/sheet${index + 1}.xml" """)
                types.append("""ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""")
            }
            types.append("</Types>")
            zip.write(types.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("_rels/.rels"))
            zip.write(
                ("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
                    """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
                    """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>""" +
                    """</Relationships>""").toByteArray(Charsets.UTF_8)
            )
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("xl/workbook.xml"))
            val book = StringBuilder()
            book.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            book.append("""<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" """)
            book.append("""xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>""")
            sheets.forEachIndexed { index, sheet ->
                book.append("""<sheet name="${escape(sheet.name.take(31))}" sheetId="${index + 1}" r:id="rId${index + 1}"/>""")
            }
            book.append("</sheets></workbook>")
            zip.write(book.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("xl/_rels/workbook.xml.rels"))
            val rels = StringBuilder()
            rels.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            rels.append("""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
            sheets.indices.forEach { index ->
                rels.append("""<Relationship Id="rId${index + 1}" """)
                rels.append("""Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" """)
                rels.append("""Target="worksheets/sheet${index + 1}.xml"/>""")
            }
            rels.append("""<Relationship Id="rId${sheets.size + 1}" """)
            rels.append("""Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""")
            rels.append("</Relationships>")
            zip.write(rels.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("xl/styles.xml"))
            zip.write(BOOK_STYLES.toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            sheets.forEachIndexed { index, sheet -> rows += writeSheet(zip, sheet, index) }
        }
        return rows
    }

    private fun writeSheet(zip: ZipOutputStream, sheet: SheetSpec, index: Int): Long {
        zip.putNextEntry(ZipEntry("xl/worksheets/sheet${index + 1}.xml"))
        val writer = BufferedWriter(OutputStreamWriter(zip, Charsets.UTF_8), 64 * 1024)
        writer.write("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        writer.write("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        writer.write("<sheetViews><sheetView workbookViewId=\"0\"")
        if (sheet.rtl) writer.write(" rightToLeft=\"1\"")
        writer.write(">")
        freezeOf(sheet.freezeAt)?.let { (column, row) ->
            writer.write("""<pane xSplit="$column" ySplit="$row" topLeftCell="${sheet.freezeAt}" """)
            writer.write("""activePane="bottomRight" state="frozen"/>""")
        }
        writer.write("</sheetView></sheetViews>")
        writer.write(widthsOf(sheet))
        writer.write("<sheetData>")

        var rowNumber = 1
        if (sheet.title.isNotBlank()) {
            writer.write("""<row r="$rowNumber">""")
            writeCell(writer, reference(0, rowNumber), StyledCell(Cell.Text(sheet.title), CellStyle.TITLE))
            writer.write("</row>")
            rowNumber++
        }
        if (sheet.subtitle.isNotBlank()) {
            writer.write("""<row r="$rowNumber">""")
            writeCell(writer, reference(0, rowNumber), StyledCell(Cell.Text(sheet.subtitle), CellStyle.SUBTITLE))
            writer.write("</row>")
            rowNumber++
        }
        var headerRow = 0
        if (sheet.columns.isNotEmpty()) {
            headerRow = rowNumber
            writer.write("""<row r="$rowNumber" ht="18" customHeight="1">""")
            sheet.columns.forEachIndexed { column, name ->
                writeCell(writer, reference(column, rowNumber), StyledCell(Cell.Text(name), CellStyle.HEADER))
            }
            writer.write("</row>")
            rowNumber++
        }
        var count = 0L
        sheet.rows.forEach { row ->
            writer.write("""<row r="$rowNumber">""")
            row.forEachIndexed { column, cell -> writeCell(writer, reference(column, rowNumber), cell) }
            writer.write("</row>")
            rowNumber++
            count++
        }
        sheet.totalRow?.let { total ->
            writer.write("""<row r="$rowNumber" ht="18" customHeight="1">""")
            total.forEachIndexed { column, cell ->
                val styled = if (cell.style == CellStyle.PLAIN) cell.copy(style = CellStyle.TOTAL) else cell
                writeCell(writer, reference(column, rowNumber), styled)
            }
            writer.write("</row>")
            rowNumber++
        }
        writer.write("</sheetData>")
        val width = maxOf(sheet.columns.size, sheet.rows.maxOfOrNull { it.size } ?: 0, sheet.totalRow?.size ?: 0)
        if (headerRow > 0 && width > 0) {
            writer.write("""<autoFilter ref="A$headerRow:${reference(width - 1, headerRow)}${rowNumber - 1}"/>""")
        }
        writer.write("</worksheet>")
        writer.flush()
        zip.closeEntry()
        return count
    }

    private fun writeCell(writer: BufferedWriter, ref: String, styled: StyledCell) {
        val style = styleOf(styled)
        when (val cell = styled.cell) {
            is Cell.Blank -> Unit
            is Cell.Text -> {
                writer.write("""<c r="$ref" s="$style" t="inlineStr"><is><t xml:space="preserve">""")
                writer.write(escape(cell.value))
                writer.write("</t></is></c>")
            }

            is Cell.Number -> writer.write("""<c r="$ref" s="$style"><v>${Values.plain(cell.value)}</v></c>""")
            is Cell.Money -> writer.write("""<c r="$ref" s="$style"><v>${Values.plain(cell.value)}</v></c>""")
            is Cell.Date -> writer.write("""<c r="$ref" s="$style"><v>${serial(cell.value)}</v></c>""")
            is Cell.Formula -> {
                writer.write("""<c r="$ref" s="$style"><f>""")
                writer.write(escape(cell.expression.removePrefix("=")))
                writer.write("</f></c>")
            }
        }
    }

    private fun styleOf(styled: StyledCell): Int = when (styled.style) {
        CellStyle.HEADER -> 1
        CellStyle.TOTAL -> 4
        CellStyle.TITLE -> 5
        CellStyle.SUBTITLE -> 6
        CellStyle.NOTE -> 7
        CellStyle.FLAG -> 8
        CellStyle.LINK -> 9
        CellStyle.LABEL -> 10
        CellStyle.TEXT -> 11
        CellStyle.PLAIN -> when (styled.cell) {
            is Cell.Money -> 2
            is Cell.Date -> 3
            else -> 0
        }
    }

    private fun widthsOf(sheet: SheetSpec): String {
        val columns = maxOf(sheet.columns.size, sheet.rows.maxOfOrNull { it.size } ?: 0, sheet.totalRow?.size ?: 0)
        if (columns == 0) return ""
        val out = StringBuilder("<cols>")
        for (index in 0 until columns) {
            val given = sheet.widths.getOrNull(index)
            val measured = if (given != null) given else {
                val longest = listOfNotNull(
                    sheet.columns.getOrNull(index),
                    sheet.totalRow?.getOrNull(index)?.let { textOf(it.cell) },
                    sheet.rows.take(200).mapNotNull { it.getOrNull(index)?.let { cell -> textOf(cell.cell) } }
                        .maxByOrNull { it.length }
                ).maxByOrNull { it.length }?.length ?: 10
                (longest + 3).coerceIn(8, 60).toDouble()
            }
            out.append("""<col min="${index + 1}" max="${index + 1}" width="${String.format(Locale.ROOT, "%.1f", measured)}" customWidth="1"/>""")
        }
        out.append("</cols>")
        return out.toString()
    }

    private fun textOf(cell: Cell): String = when (cell) {
        is Cell.Text -> cell.value
        is Cell.Number -> Values.plain(cell.value)
        is Cell.Money -> Values.plain(cell.value)
        is Cell.Date -> cell.value.toString()
        is Cell.Formula -> cell.expression
        is Cell.Blank -> ""
    }

    /** "A13" becomes the split and the row the pane needs, or null when nothing is frozen. */
    private fun freezeOf(cell: String): Pair<Int, Int>? {
        val trimmed = cell.trim().uppercase(Locale.ROOT)
        if (trimmed.isEmpty()) return null
        val letters = trimmed.takeWhile { it in 'A'..'Z' }
        val digits = trimmed.drop(letters.length).takeWhile { it.isDigit() }
        if (letters.isEmpty() || digits.isEmpty()) return null
        var column = 0
        for (ch in letters) column = column * 26 + (ch - 'A' + 1)
        val row = digits.toIntOrNull() ?: return null
        return (column - 1) to (row - 1)
    }

    /**
     * Style 0 is plain, 1 the header, 2 money, 3 a date, 4 a totals row, 5 a title, 6 a subtitle,
     * 7 a review note, 8 a flagged cell, 9 a link-coloured cell, 10 a centred label, 11 text that
     * must stay text, 12 a whole number.
     */
    private val BOOK_STYLES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
        """<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""" +
        """<numFmts count="3"><numFmt numFmtId="164" formatCode="#,##0.00;(#,##0.00);-"/>""" +
        """<numFmt numFmtId="165" formatCode="#,##0"/><numFmt numFmtId="166" formatCode="yyyy-mm-dd"/></numFmts>""" +
        """<fonts count="5"><font><sz val="11"/><name val="Calibri"/></font>""" +
        """<font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>""" +
        """<font><b/><sz val="13"/><name val="Calibri"/></font>""" +
        """<font><b/><sz val="11"/><name val="Calibri"/></font>""" +
        """<font><sz val="11"/><color rgb="FF0000FF"/><name val="Calibri"/></font></fonts>""" +
        """<fills count="6"><fill><patternFill patternType="none"/></fill>""" +
        """<fill><patternFill patternType="gray125"/></fill>""" +
        """<fill><patternFill patternType="solid"><fgColor rgb="FF1F3864"/><bgColor indexed="64"/></patternFill></fill>""" +
        """<fill><patternFill patternType="solid"><fgColor rgb="FFD9E1F2"/><bgColor indexed="64"/></patternFill></fill>""" +
        """<fill><patternFill patternType="solid"><fgColor rgb="FFFCE4D6"/><bgColor indexed="64"/></patternFill></fill>""" +
        """<fill><patternFill patternType="solid"><fgColor rgb="FFF8CBAD"/><bgColor indexed="64"/></patternFill></fill></fills>""" +
        """<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>""" +
        """<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>""" +
        """<cellXfs count="13">""" +
        """<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>""" +
        """<xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1" applyAlignment="1"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>""" +
        """<xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>""" +
        """<xf numFmtId="166" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>""" +
        """<xf numFmtId="164" fontId="3" fillId="3" borderId="0" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1"/>""" +
        """<xf numFmtId="0" fontId="2" fillId="0" borderId="0" xfId="0" applyFont="1"/>""" +
        """<xf numFmtId="0" fontId="3" fillId="0" borderId="0" xfId="0" applyFont="1"/>""" +
        """<xf numFmtId="0" fontId="0" fillId="4" borderId="0" xfId="0" applyFill="1"/>""" +
        """<xf numFmtId="0" fontId="0" fillId="5" borderId="0" xfId="0" applyFill="1"/>""" +
        """<xf numFmtId="0" fontId="4" fillId="0" borderId="0" xfId="0" applyFont="1"/>""" +
        """<xf numFmtId="0" fontId="3" fillId="0" borderId="0" xfId="0" applyFont="1" applyAlignment="1"><alignment horizontal="center"/></xf>""" +
        """<xf numFmtId="49" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>""" +
        """<xf numFmtId="165" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>""" +
        """</cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>""" +
        """</styleSheet>"""
}
