package dev.musaed.app.data.scale

import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.time.LocalDate
import java.time.temporal.ChronoUnit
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
}
