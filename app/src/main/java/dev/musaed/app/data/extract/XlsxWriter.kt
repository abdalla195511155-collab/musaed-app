package dev.musaed.app.data.extract

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The smallest honest XLSX writer: one sheet, one row per input row, values kept as numbers when
 * they are numbers and as text otherwise. No styles, no formulas, no merged cells.
 *
 * It exists so a skill can hand back a workbook a person can open and total in Excel, rather than
 * a table they have to retype. It is deliberately paired with [XlsxExtractor]: the writer is
 * tested by writing a workbook and reading it back with the reader that ships in this app, so the
 * two cannot drift apart without a test failing.
 *
 * The container is the minimum a spreadsheet application accepts: [Content_Types].xml, the package
 * relationships, xl/workbook.xml with one sheet, that sheet's part, and a shared string table.
 */
internal object XlsxWriter {

    /** One cell's worth of decision: is this text a number the sheet should hold as a number? */
    private val NUMERIC = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?")

    /**
     * Column widths, so a person opening the workbook can read it without resizing anything.
     *
     * A sheet with no widths gets the default column everywhere, and a cell whose neighbour is
     * also filled is clipped to a handful of characters: a reconciliation of 600 rows then reads
     * as fragments. The width is the longest cell in the column, floored so a header stays
     * visible and capped so one long description cannot push the amounts off the screen.
     */
    private fun columns(rows: List<List<String>>, width: Int): String {
        if (width <= 0) return ""
        val longest = IntArray(width)
        rows.forEach { row ->
            row.forEachIndexed { index, value ->
                if (index < width) {
                    val length = value.trim().length
                    if (length > longest[index]) longest[index] = length
                }
            }
        }
        val out = StringBuilder("<cols>")
        for (index in 0 until width) {
            val size = (longest[index].coerceAtLeast(MIN_COLUMN_CHARS) + 2).coerceAtMost(MAX_COLUMN_CHARS)
            out.append("<col min=\"").append(index + 1).append("\" max=\"").append(index + 1)
                .append("\" width=\"").append(size).append("\" customWidth=\"1\"/>")
        }
        out.append("</cols>")
        return out.toString()
    }

    /** Narrow enough to keep a sheet on one screen, wide enough for a date or an amount. */
    private const val MIN_COLUMN_CHARS = 9

    /** A long Arabic description does not get to take the whole width of the screen. */
    private const val MAX_COLUMN_CHARS = 52

    fun write(rows: List<List<String>>, sheetName: String = "Sheet1"): ByteArray {
        require(rows.isNotEmpty()) { "a workbook needs at least one row" }
        val width = rows.maxOf { it.size }
        val shared = LinkedHashMap<String, Int>()

        val sheet = StringBuilder()
        sheet.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sheet.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        sheet.append("""<dimension ref="A1:""").append(Cell.addressOf(rows.size - 1, (width - 1).coerceAtLeast(0)))
            .append(""""/>""")
        sheet.append(columns(rows, width))
        sheet.append("<sheetData>")
        rows.forEachIndexed { rowIndex, row ->
            sheet.append("<row r=\"").append(rowIndex + 1).append("\">")
            for (columnIndex in 0 until width) {
                val value = row.getOrNull(columnIndex)?.trim().orEmpty()
                if (value.isEmpty()) continue
                val address = Cell.addressOf(rowIndex, columnIndex)
                if (NUMERIC.matches(value)) {
                    sheet.append("<c r=\"").append(address).append("\"><v>").append(value).append("</v></c>")
                } else {
                    val id = shared.getOrPut(value) { shared.size }
                    sheet.append("<c r=\"").append(address).append("\" t=\"s\"><v>").append(id).append("</v></c>")
                }
            }
            sheet.append("</row>")
        }
        sheet.append("</sheetData></worksheet>")

        val strings = StringBuilder()
        strings.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        strings.append("""<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="""")
            .append(shared.size).append("\" uniqueCount=\"").append(shared.size).append("\">")
        shared.keys.forEach { value ->
            strings.append("""<si><t xml:space="preserve">""").append(escape(value)).append("</t></si>")
        }
        strings.append("</sst>")

        val workbook = StringBuilder()
        workbook.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        workbook.append("""<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" """)
        workbook.append("""xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""")
        workbook.append("<sheets><sheet name=\"").append(escape(sheetName.take(31).ifBlank { "Sheet1" }))
            .append("\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>")

        val workbookRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
            """<Relationship Id="rId1" """ +
            """Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" """ +
            """Target="worksheets/sheet1.xml"/>""" +
            """<Relationship Id="rId2" """ +
            """Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings" """ +
            """Target="sharedStrings.xml"/></Relationships>"""

        val packageRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
            """<Relationship Id="rId1" """ +
            """Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" """ +
            """Target="xl/workbook.xml"/></Relationships>"""

        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""" +
            """<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""" +
            """<Default Extension="xml" ContentType="application/xml"/>""" +
            """<Override PartName="/xl/workbook.xml" """ +
            """ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""" +
            """<Override PartName="/xl/worksheets/sheet1.xml" """ +
            """ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" +
            """<Override PartName="/xl/sharedStrings.xml" """ +
            """ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml"/>""" +
            """</Types>"""

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, body: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            put("[Content_Types].xml", contentTypes)
            put("_rels/.rels", packageRels)
            put("xl/workbook.xml", workbook.toString())
            put("xl/_rels/workbook.xml.rels", workbookRels)
            put("xl/worksheets/sheet1.xml", sheet.toString())
            put("xl/sharedStrings.xml", strings.toString())
        }
        return out.toByteArray()
    }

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
