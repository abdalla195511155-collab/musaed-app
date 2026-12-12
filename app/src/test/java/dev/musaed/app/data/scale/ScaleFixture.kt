package dev.musaed.app.data.scale

import java.io.File
import java.time.LocalDate
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The fixtures that make "large" a number instead of an adjective.
 *
 * Today's real case was a 63-page statement with 600 rows and a ledger with 314 postings. These
 * generate ten times that, and they are generated rather than committed so the shape is visible in
 * the code: 6,000 statement rows over 600 pages, 3,140 ledger postings in a workbook, and a
 * 60,000-row file that exists to prove memory does not grow with rows.
 *
 * The data is deterministic: same seed, same bytes, so a benchmark that says 1,840 ms today says
 * something when it says 4,000 ms tomorrow.
 */
object ScaleFixture {

    const val STATEMENT_ROWS = 6_000
    const val STATEMENT_PAGES = 600
    const val LEDGER_ROWS = 3_140
    const val WIDE_ROWS = 60_000

    private val descriptions = listOf(
        "ATM withdrawal Riyadh Olaya",
        "POS purchase, Panda Market",
        "Transfer to Ahmed, rent March",
        "Salary deposit",
        "Online payment \"Noon\" order 8812",
        "Bank fee, monthly",
        "Cheque deposit",
        "STC bill payment",
        "تحويل إلى محمد - إيجار",
        "سحب نقدي من ماكينة",
        "POS purchase, Jarir Bookstore",
        "Refund from Extra"
    )

    private val accounts = listOf("1001", "1002", "2001", "2002")
    private val channels = listOf("ATM", "POS", "ONLINE", "TRANSFER", "FEE")
    private val costCentres = listOf("CC-10", "CC-20", "CC-30", "CC-40", "CC-50")

    private val statementHeader = listOf(
        "date", "value_date", "description", "reference", "debit", "credit", "balance",
        "account", "branch", "currency", "channel", "notes"
    )

    private val ledgerHeader = listOf(
        "posting_id", "date", "account", "cost_center", "description", "debit", "credit",
        "currency", "reference"
    )

    /** A statement as CSV: 6,000 rows, quoted commas, doubled quotes, Arabic, blank cells. */
    fun statement(dir: File, rows: Int = STATEMENT_ROWS): File {
        val file = File(dir, "statement-$rows.csv")
        var balance = 125_000.00
        file.bufferedWriter(Charsets.UTF_8, 64 * 1024).use { writer ->
            writer.write(statementHeader.joinToString(","))
            writer.write("\r\n")
            for (index in 0 until rows) {
                val date = LocalDate.of(2026, 1, 1).plusDays((index % 365).toLong())
                val description = descriptions[index % descriptions.size]
                val debit = if (index % 3 == 0) 100.0 + (index % 900) else 0.0
                val credit = if (index % 3 != 0) 250.0 + (index % 700) else 0.0
                balance += credit - debit
                val reference = "REF" + String.format(Locale.ROOT, "%08d", 100_000 + index)
                val notes = if (index % 7 == 0) "reconciled" else ""
                val cells = listOf(
                    date.toString(),
                    date.plusDays(1).toString(),
                    description,
                    reference,
                    money(debit),
                    money(credit),
                    money(balance),
                    accounts[index % accounts.size],
                    "BR" + (index % 3),
                    "SAR",
                    channels[index % channels.size],
                    notes
                ).map { quote(it) }
                writer.write(cells.joinToString(","))
                writer.write("\r\n")
            }
        }
        return file
    }

    /** A ledger as a workbook, written by the app's own streaming writer. */
    fun ledger(dir: File, rows: Int = LEDGER_ROWS): File {
        val file = File(dir, "ledger-$rows.xlsx")
        val iterator = ledgerRows(rows)
        XlsxOut.write(
            file = file,
            sheetName = "Postings",
            columns = ledgerHeader,
            types = listOf(
                ColumnType.INT, ColumnType.DATE, ColumnType.TEXT, ColumnType.TEXT, ColumnType.TEXT,
                ColumnType.DECIMAL, ColumnType.DECIMAL, ColumnType.TEXT, ColumnType.TEXT
            ),
            rows = iterator
        )
        return file
    }

    fun ledgerRows(rows: Int = LEDGER_ROWS): Iterator<List<String>> {
        val base = LocalDate.of(2026, 1, 1)
        return (0 until rows).asSequence().map { index ->
            val date = base.plusDays((index % 365).toLong())
            val debit = if (index % 4 == 0) 500.0 + (index % 300) else 0.0
            val credit = if (index % 4 != 0) 120.0 + (index % 400) else 0.0
            listOf(
                (index + 1).toString(),
                date.toString(),
                accounts[index % accounts.size],
                costCentres[index % costCentres.size],
                descriptions[index % descriptions.size],
                money(debit),
                money(credit),
                "SAR",
                "REF" + String.format(Locale.ROOT, "%08d", 100_000 + (index % 6_000))
            )
        }.iterator()
    }

    /** A workbook whose strings live in a shared string table, the way a real one does. */
    fun sharedStringWorkbook(dir: File, rows: Int): File {
        val file = File(dir, "shared-$rows.xlsx")
        val strings = LinkedHashMap<String, Int>()
        fun indexOf(value: String): Int = strings.getOrPut(value) { strings.size }
        val body = StringBuilder()
        for (index in 0 until rows) {
            val account = indexOf(accounts[index % accounts.size])
            val channel = indexOf(channels[index % channels.size])
            body.append("""<row r="${index + 2}">""")
            body.append("""<c r="A${index + 2}" t="s"><v>$account</v></c>""")
            body.append("""<c r="B${index + 2}" t="s"><v>$channel</v></c>""")
            body.append("""<c r="C${index + 2}"><v>${100 + index % 500}</v></c>""")
            body.append("""<c r="D${index + 2}" s="1"><v>${XlsxOut.serial(LocalDate.of(2026, 1, 1).plusDays((index % 365).toLong()))}</v></c>""")
            body.append("</row>")
        }
        val shared = StringBuilder()
        strings.forEach { (value, _) ->
            shared.append("<si><t>").append(value).append("</t></si>")
        }
        writeZip(
            file,
            mapOf(
                "xl/worksheets/sheet1.xml" to (
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
                        """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""" +
                        """<row r="1"><c r="A1" t="inlineStr"><is><t>account</t></is></c>""" +
                        """<c r="B1" t="inlineStr"><is><t>channel</t></is></c>""" +
                        """<c r="C1" t="inlineStr"><is><t>amount</t></is></c>""" +
                        """<c r="D1" t="inlineStr"><is><t>date</t></is></c></row>""" +
                        body + "</sheetData></worksheet>"
                    ),
                "xl/sharedStrings.xml" to (
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
                        """<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="${strings.size}" uniqueCount="${strings.size}">""" +
                        shared + "</sst>"
                    ),
                "xl/styles.xml" to (
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
                        """<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""" +
                        """<cellXfs count="2"><xf numFmtId="0"/><xf numFmtId="14"/></cellXfs></styleSheet>"""
                    )
            )
        )
        return file
    }

    /**
     * A PDF with one page per statement page, a few lines of text each.
     *
     * It is a real, minimal PDF (objects, a page tree, one content stream per page, a WinAnsi
     * Helvetica font), because the reader under test is the app's own PDF reader and a fake would
     * test nothing.
     */
    fun pdf(dir: File, pages: Int = STATEMENT_PAGES, linesPerPage: Int = 10): File {
        val file = File(dir, "statement-$pages-pages.pdf")
        val objects = ArrayList<String>()
        // 1 catalog, 2 pages, 3 font, then per page: page object and content stream.
        val pageIds = IntArray(pages) { 4 + it * 2 }
        objects.add("<< /Type /Catalog /Pages 2 0 R >>")
        val kids = pageIds.joinToString(" ") { "$it 0 R" }
        objects.add("<< /Type /Pages /Kids [$kids] /Count $pages >>")
        objects.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
        for (index in 0 until pages) {
            val contentId = pageIds[index] + 1
            objects.add(
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] " +
                    "/Resources << /Font << /F1 3 0 R >> >> /Contents $contentId 0 R >>"
            )
            val content = StringBuilder()
            content.append("BT /F1 9 Tf 40 800 Td 12 TL\n")
            content.append("(Page ${index + 1} of $pages) Tj\n")
            for (line in 0 until linesPerPage) {
                val row = index * linesPerPage + line + 1
                content.append("(2026-03-05  REF%08d  ATM withdrawal  %d.00) Tj T*\n".format(Locale.ROOT, row, 100 + row))
            }
            content.append("ET")
            val stream = content.toString()
            objects.add("<< /Length ${stream.length} >>\nstream\n$stream\nendstream")
        }
        val out = StringBuilder()
        out.append("%PDF-1.4\n")
        val offsets = IntArray(objects.size + 1)
        objects.forEachIndexed { index, body ->
            offsets[index + 1] = out.length
            out.append(index + 1).append(" 0 obj\n").append(body).append("\nendobj\n")
        }
        val xref = out.length
        out.append("xref\n0 ").append(objects.size + 1).append("\n")
        out.append("0000000000 65535 f \n")
        for (index in 1..objects.size) {
            out.append(String.format(Locale.ROOT, "%010d 00000 n \n", offsets[index]))
        }
        out.append("trailer\n<< /Size ").append(objects.size + 1).append(" /Root 1 0 R >>\n")
        out.append("startxref\n").append(xref).append("\n%%EOF\n")
        file.writeText(out.toString(), Charsets.ISO_8859_1)
        return file
    }

    /**
     * A statement big enough to be a memory problem: [pages] pages with [fillerBytes] of content
     * each, so the file is the size a real 12-month statement of a busy account reaches.
     */
    fun pdfLarge(dir: File, pages: Int, fillerBytes: Int): File {
        val file = File(dir, "statement-$pages-pages-big.pdf")
        // Written through a stream, not built as a String: the first version assembled the whole
        // document in a StringBuilder and died with OutOfMemoryError at 116 MB on the CI runner
        // (run 48974705313). A fixture for a memory test should not be the thing that runs out of
        // memory.
        var offset = 0L
        val out = file.outputStream().buffered(64 * 1024)
        fun emit(text: String) {
            val bytes = text.toByteArray(Charsets.ISO_8859_1)
            out.write(bytes)
            offset += bytes.size
        }

        val pageIds = IntArray(pages) { 4 + it * 2 }
        val offsets = LongArray(pages * 2 + 4)
        emit("%PDF-1.4\n")
        offsets[1] = offset
        emit("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        offsets[2] = offset
        emit("2 0 obj\n<< /Type /Pages /Kids [${pageIds.joinToString(" ") { "$it 0 R" }}] /Count $pages >>\nendobj\n")
        offsets[3] = offset
        emit("3 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>\nendobj\n")
        val filler = "% " + "x".repeat(maxOf(0, fillerBytes))
        for (index in 0 until pages) {
            val pageId = pageIds[index]
            val contentId = pageId + 1
            offsets[pageId] = offset
            emit(
                "$pageId 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] " +
                    "/Resources << /Font << /F1 3 0 R >> >> /Contents $contentId 0 R >>\nendobj\n"
            )
            val content = StringBuilder(fillerBytes + 400)
            content.append(filler).append('\n')
            content.append("BT /F1 9 Tf 40 800 Td 12 TL\n")
            content.append("(Page ${index + 1} of $pages) Tj\n")
            for (line in 0 until 10) {
                val row = index * 10 + line + 1
                content.append("(2026-03-05  REF%08d  ATM withdrawal  %d.00) Tj T*\n".format(Locale.ROOT, row, 100 + row))
            }
            content.append("ET")
            val stream = content.toString()
            offsets[contentId] = offset
            emit("$contentId 0 obj\n<< /Length ${stream.length} >>\nstream\n$stream\nendstream\nendobj\n")
        }
        val objectCount = pages * 2 + 3
        val xref = offset
        emit("xref\n0 ${objectCount + 1}\n0000000000 65535 f \n")
        for (index in 1..objectCount) {
            emit(String.format(Locale.ROOT, "%010d 00000 n \n", offsets[index]))
        }
        emit("trailer\n<< /Size ${objectCount + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        out.close()
        return file
    }

    /** A file with many rows and wide text, to show that memory is flat in the row count. */
    fun wide(dir: File, rows: Int = WIDE_ROWS): File {
        val file = File(dir, "wide-$rows.csv")
        file.bufferedWriter(Charsets.UTF_8, 64 * 1024).use { writer ->
            writer.write(statementHeader.joinToString(","))
            writer.write("\n")
            for (index in 0 until rows) {
                val date = LocalDate.of(2026, 1, 1).plusDays((index % 365).toLong())
                writer.write(
                    listOf(
                        date.toString(),
                        date.toString(),
                        quote(descriptions[index % descriptions.size] + " #" + index),
                        "REF" + index,
                        money(if (index % 2 == 0) 10.0 + index % 500 else 0.0),
                        money(if (index % 2 == 0) 0.0 else 20.0 + index % 500),
                        money(1000.0 + index),
                        accounts[index % accounts.size],
                        "BR1",
                        "SAR",
                        channels[index % channels.size],
                        ""
                    ).joinToString(",")
                )
                writer.write("\n")
            }
        }
        return file
    }

    private fun money(value: Double): String = String.format(Locale.ROOT, "%,.2f", value)

    private fun quote(value: String): String =
        if (value.any { it == ',' || it == '"' }) "\"" + value.replace("\"", "\"\"") + "\"" else value

    private fun writeZip(file: File, parts: Map<String, String>) {
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            parts.forEach { (name, body) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }
}
