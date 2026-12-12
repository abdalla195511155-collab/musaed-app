package dev.musaed.app.data.scale

import java.io.BufferedReader
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.util.zip.ZipFile

/** One data row of a table, addressed by its position after the header, starting at 1. */
data class Row(val number: Long, val cells: List<String>) {
    fun cell(index: Int): String = cells.getOrNull(index).orEmpty()
}

/**
 * A table that can be read more than once without ever being held whole.
 *
 * Every source here is a stream over the file on disk: a 200,000-row workbook and a 20-row one cost
 * the same memory. That is the whole point of the interface, so nothing on it returns a list of
 * rows. [rows] hands back a sequence the caller walks, and each call restarts from the top.
 */
interface RowSource : Closeable {

    /** `csv`, `tsv` or `xlsx`. */
    val kind: String

    /** Facts about the file that a profile states: sheets, pages, delimiter, encoding. */
    val detail: Map<String, String>

    /** The header, trimmed. Empty when the file has no readable header row. */
    val columns: List<String>

    /** Every data row, in file order. A new sequence each call; each one closes over the file. */
    fun rows(): Sequence<Row>
}

/** What one pass over the data saw, so a caller can report without keeping any of it. */
data class Scan(val rows: Long, val ragged: Long)

/**
 * RFC 4180 rows read from a file one line at a time.
 *
 * The parser is a character stream with one character of pushback: quoted fields may contain
 * commas and newlines, and a doubled quote is one quote. Nothing is split on "\n" first, because a
 * description field in a real statement does contain one.
 */
class DelimitedSource(
    private val file: File,
    override val kind: String = "csv"
) : RowSource {

    private val delimiter: Char by lazy { sniffDelimiter() }
    private val charset: Charset by lazy { sniffCharset() }

    private val headerRow: List<String> by lazy {
        open().use { stream -> readRow(stream, delimiter) ?: emptyList() }
    }

    override val columns: List<String>
        get() = headerRow.map { it.trim() }

    override val detail: Map<String, String>
        get() = linkedMapOf(
            "delimiter" to (if (delimiter == '\t') "tab" else delimiter.toString()),
            "encoding" to charset.name()
        )

    override fun rows(): Sequence<Row> = sequence {
        open().use { stream ->
            readRow(stream, delimiter) // header
            var number = 0L
            while (true) {
                val cells = readRow(stream, delimiter) ?: break
                if (cells.size == 1 && cells[0].isBlank()) continue
                number++
                yield(Row(number, cells))
            }
        }
    }

    override fun close() = Unit

    private fun open(): CharStream {
        val reader = BufferedReader(
            InputStreamReader(FileInputStream(file), charset),
            64 * 1024
        )
        return CharStream(reader, stripBom = true)
    }

    /** Comma, semicolon or tab: whichever the header row uses most. */
    private fun sniffDelimiter(): Char {
        val line = runCatching {
            BufferedReader(InputStreamReader(FileInputStream(file), sniffCharset()), 8 * 1024)
                .use { it.readLine() }
        }.getOrNull().orEmpty()
        val candidates = listOf(',', ';', '\t', '|')
        return candidates.maxByOrNull { candidate ->
            var count = 0
            var quoted = false
            for (ch in line) {
                if (ch == '"') quoted = !quoted else if (ch == candidate && !quoted) count++
            }
            count
        }?.takeIf { line.contains(it) } ?: ','
    }

    /**
     * UTF-8 unless the bytes say otherwise. A byte-order mark wins; a file that is not valid UTF-8
     * falls back to windows-1256, which is what an Arabic statement exported from an older system
     * is in.
     */
    private fun sniffCharset(): Charset {
        val head = ByteArray(64 * 1024)
        val read = runCatching { FileInputStream(file).use { it.read(head) } }.getOrDefault(0)
        if (read >= 3 && head[0] == 0xEF.toByte() && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte()) {
            return Charsets.UTF_8
        }
        if (read >= 2 && head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte()) return Charsets.UTF_16LE
        if (read >= 2 && head[0] == 0xFE.toByte() && head[1] == 0xFF.toByte()) return Charsets.UTF_16BE
        val sample = String(head, 0, read, Charsets.UTF_8)
        val broken = sample.count { it == '\uFFFD' }
        return if (broken > 0) runCatching { Charset.forName("windows-1256") }.getOrDefault(Charsets.UTF_8)
        else Charsets.UTF_8
    }
}

/** A character stream with one character of pushback and BOM skipping. */
internal class CharStream(reader: Reader, stripBom: Boolean) : Closeable {

    private val reader = if (reader.markSupported()) reader else BufferedReader(reader, 64 * 1024)
    private val buffer = CharArray(64 * 1024)
    private var length = 0
    private var position = 0
    private var pushed = -1

    init {
        if (stripBom) {
            val first = read()
            if (first != 0xFEFF) {
                if (first >= 0) pushBack(first)
            }
        }
    }

    fun read(): Int {
        if (pushed >= 0) {
            val value = pushed
            pushed = -1
            return value
        }
        if (position >= length) {
            length = reader.read(buffer)
            position = 0
            if (length <= 0) return -1
        }
        return buffer[position++].code
    }

    fun pushBack(value: Int) {
        pushed = value
    }

    override fun close() {
        runCatching { reader.close() }
    }
}

/** One RFC 4180 row, or null at end of file. */
internal fun readRow(stream: CharStream, delimiter: Char): List<String>? {
    val fields = ArrayList<String>(16)
    val field = StringBuilder()
    var quoted = false
    var started = false
    var value = stream.read()
    if (value < 0) return null
    while (true) {
        if (value < 0) {
            fields.add(field.toString())
            return if (fields.size == 1 && fields[0].isEmpty() && !started) null else fields
        }
        val ch = value.toChar()
        if (quoted) {
            if (ch == '"') {
                val next = stream.read()
                if (next == '"'.code) {
                    field.append('"')
                    value = stream.read()
                    continue
                }
                quoted = false
                value = next
                continue
            }
            field.append(ch)
            value = stream.read()
            continue
        }
        when (ch) {
            '"' -> if (field.isEmpty()) {
                quoted = true
                started = true
            } else {
                field.append(ch)
            }

            delimiter -> {
                fields.add(field.toString())
                field.setLength(0)
                started = true
            }

            '\r' -> {
                val next = stream.read()
                if (next != '\n'.code && next >= 0) stream.pushBack(next)
                fields.add(field.toString())
                return fields
            }

            '\n' -> {
                fields.add(field.toString())
                return fields
            }

            else -> field.append(ch)
        }
        value = stream.read()
    }
}

/**
 * A workbook read sheet by sheet, row by row, straight out of the zip.
 *
 * An xlsx is a zip of XML parts, and every part here is consumed as a stream: the shared string
 * table is spilled to a temporary file with an 8-byte index per string, and a sheet is walked one
 * `<row>` element at a time. A 300,000-row sheet therefore costs a few megabytes, not a few
 * gigabytes, and the number is the same whether the sheet is 300 rows or 300,000.
 */
class XlsxSource(
    private val file: File,
    private val wantedSheet: String? = null
) : RowSource {

    private val zip: ZipFile = ZipFile(file)
    private var stringsTable: SharedStrings? = null
    private val styles: CellStyles by lazy { CellStyles.read(zip) }
    private val workbookSheets: List<Pair<String, String>> by lazy { readWorkbook() }
    private val part: String by lazy { partOf(wantedSheet) }

    override val kind: String get() = "xlsx"

    val sheetNames: List<String> get() = workbookSheets.map { it.first }

    override val detail: Map<String, String>
        get() = linkedMapOf(
            "sheets" to sheetNames.size.toString(),
            "sheet" to (wantedSheet ?: sheetNames.firstOrNull() ?: "1")
        )

    override val columns: List<String> by lazy {
        readSheet().use { scanner ->
            val first = scanner.next() ?: return@use emptyList()
            parseRow(first).map { it.text.trim() }
        }
    }

    override fun rows(): Sequence<Row> = sequence {
        val scanner = readSheet()
        try {
            val header = scanner.next() ?: return@sequence
            val width = parseRow(header).size
            var number = 0L
            while (true) {
                val xml = scanner.next() ?: break
                val cells = parseRow(xml)
                if (cells.isEmpty() || cells.all { it.text.isBlank() }) continue
                number++
                yield(Row(number, normalise(cells, width)))
            }
        } finally {
            scanner.close()
        }
    }

    /** Built on first use and kept for the life of the source, so one scan does not read it twice. */
    private fun strings(): SharedStrings =
        stringsTable ?: SharedStrings(zip).also { stringsTable = it }

    override fun close() {
        runCatching { stringsTable?.close() }
        stringsTable = null
        runCatching { zip.close() }
    }

    private fun normalise(cells: List<Cell>, width: Int): List<String> {
        if (width <= 0) return cells.map { it.text }
        val out = ArrayList<String>(width)
        for (index in 0 until width) out.add(cells.getOrNull(index)?.text.orEmpty())
        return out
    }

    private fun partOf(sheet: String?): String {
        val sheets = workbookSheets
        if (sheets.isEmpty()) return "xl/worksheets/sheet1.xml"
        if (sheet == null) return sheets.first().second
        val exact = sheets.firstOrNull { it.first.equals(sheet, ignoreCase = true) }
        if (exact != null) return exact.second
        val byIndex = sheet.toIntOrNull()
        if (byIndex != null && byIndex in 1..sheets.size) return sheets[byIndex - 1].second
        return sheets.first().second
    }

    /** Sheet name to part path, in workbook order, falling back to the zip's own order. */
    private fun readWorkbook(): List<Pair<String, String>> {
        val names = ArrayList<Pair<String, String>>()
        val relationships = LinkedHashMap<String, String>()
        runCatching {
            zip.getInputStream(zip.getEntry("xl/_rels/workbook.xml.rels")).use { input ->
                val xml = input.readBytes().toString(Charsets.UTF_8)
                val regex = Regex("""<Relationship\b[^>]*>""")
                for (match in regex.findAll(xml)) {
                    val id = attribute(match.value, "Id") ?: continue
                    val target = attribute(match.value, "Target") ?: continue
                    relationships[id] = if (target.startsWith("/")) target.drop(1) else "xl/$target"
                }
            }
        }
        runCatching {
            val entry = zip.getEntry("xl/workbook.xml") ?: return@runCatching
            zip.getInputStream(entry).use { input ->
                val xml = input.readBytes().toString(Charsets.UTF_8)
                val regex = Regex("""<sheet\b[^>]*>""")
                for (match in regex.findAll(xml)) {
                    val name = attribute(match.value, "name") ?: continue
                    val id = attribute(match.value, "r:id") ?: attribute(match.value, "id")
                    val target = id?.let { relationships[it] }
                    if (target != null) names.add(name to target)
                }
            }
        }
        if (names.isNotEmpty()) return names
        val fallback = zip.entries().asSequence()
            .filter { it.name.matches(Regex("""xl/worksheets/sheet\d+\.xml""")) }
            .sortedBy { it.name }
            .mapIndexed { index, entry -> "Sheet${index + 1}" to entry.name }
            .toList()
        return fallback
    }

    private fun readSheet(): TagScanner {
        val entry = zip.getEntry(part) ?: zip.entries().asSequence()
            .firstOrNull { it.name.matches(Regex("""xl/worksheets/sheet\d+\.xml""")) }
            ?: throw Refused(
                Limits.refusal(
                    "the workbook has no worksheet part",
                    "readable zip but no xl/worksheets/*.xml",
                    "Open it in a spreadsheet app and save it again, or export the sheet as CSV."
                )
            )
        return TagScanner(zip.getInputStream(entry), "row")
    }

    /** One `<c>` cell: its column, its raw text and whether its style says it is a date. */
    private data class Cell(val column: Int, val text: String, val isDate: Boolean)

    private fun parseRow(xml: String): List<Cell> {
        val cells = ArrayList<Cell>(16)
        var index = 0
        var fallbackColumn = 0
        while (true) {
            val start = xml.indexOf("<c", index)
            if (start < 0) break
            val after = xml.getOrNull(start + 2)
            if (after == null || !(after == ' ' || after == '>' || after == '/')) {
                index = start + 2
                continue
            }
            val openEnd = xml.indexOf('>', start)
            if (openEnd < 0) break
            val openTag = xml.substring(start, openEnd + 1)
            val selfClosing = openTag.endsWith("/>")
            val close = if (selfClosing) openEnd else {
                val end = xml.indexOf("</c>", openEnd)
                if (end < 0) xml.length else end + 4
            }
            val body = if (selfClosing) "" else xml.substring(openEnd + 1, maxOf(openEnd + 1, close - 4))
            index = close

            val reference = attribute(openTag, "r")
            val column = reference?.let { columnIndex(it) } ?: fallbackColumn
            fallbackColumn = column + 1
            val type = attribute(openTag, "t").orEmpty()
            val style = attribute(openTag, "s")?.toIntOrNull() ?: -1

            val value = when (type) {
                "s" -> rawValue(body)?.toIntOrNull()?.let { strings().get(it) }.orEmpty()
                "inlineStr" -> inlineText(body)
                "str" -> rawValue(body).orEmpty()
                "b" -> if (rawValue(body) == "1") "TRUE" else "FALSE"
                "e" -> rawValue(body).orEmpty()
                else -> rawValue(body).orEmpty()
            }
            val isDate = (type.isEmpty() || type == "n") && styles.isDate(style)
            val text = if (isDate) {
                value.toDoubleOrNull()?.let { Values.fromSerial(it)?.toString() } ?: value
            } else {
                value
            }
            cells.add(Cell(column, text, isDate))
        }
        if (cells.isEmpty()) return emptyList()
        val width = (cells.maxOf { it.column } + 1)
        val out = ArrayList<Cell>(width)
        var cursor = 0
        for (cell in cells) {
            while (cursor < cell.column) {
                out.add(Cell(cursor, "", false))
                cursor++
            }
            out.add(cell)
            cursor++
        }
        return out
    }

    private fun rawValue(body: String): String? {
        val start = body.indexOf("<v>")
        if (start < 0) {
            val selfClosing = Regex("""<v\s*/>""").find(body)
            if (selfClosing != null) return ""
            return null
        }
        val end = body.indexOf("</v>", start)
        if (end < 0) return null
        return unescape(body.substring(start + 3, end))
    }

    private fun inlineText(body: String): String {
        val out = StringBuilder()
        var index = 0
        while (true) {
            val start = body.indexOf("<t", index)
            if (start < 0) break
            val openEnd = body.indexOf('>', start)
            if (openEnd < 0) break
            val close = body.indexOf("</t>", openEnd)
            if (close < 0) break
            out.append(unescape(body.substring(openEnd + 1, close)))
            index = close + 4
        }
        return out.toString()
    }

    private fun columnIndex(reference: String): Int {
        var value = 0
        var seen = false
        for (ch in reference) {
            val upper = ch.uppercaseChar()
            if (upper in 'A'..'Z') {
                value = value * 26 + (upper - 'A' + 1)
                seen = true
            } else if (seen) {
                break
            }
        }
        return if (seen) value - 1 else 0
    }
}

/** The shared string table, spilled to a temporary file so its size is the file's, not the heap's. */
internal class SharedStrings(private val zip: ZipFile) : Closeable {

    private val temp: File = File.createTempFile("musaed-strings-", ".bin")
    private val raf = RandomAccessFile(temp, "rw")
    private var offsets = LongArray(1024)
    private var count = 0
    private var loaded = false
    private val cache = object : LinkedHashMap<Int, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, String>?): Boolean = size > 512
    }

    fun get(index: Int): String {
        load()
        if (index < 0 || index >= count) return ""
        cache[index]?.let { return it }
        return runCatching {
            raf.seek(offsets[index])
            val length = raf.readInt()
            val bytes = ByteArray(length)
            raf.readFully(bytes)
            String(bytes, Charsets.UTF_8).also { cache[index] = it }
        }.getOrDefault("")
    }

    private fun load() {
        if (loaded) return
        loaded = true
        val entry = zip.getEntry("xl/sharedStrings.xml") ?: return
        zip.getInputStream(entry).use { input ->
            val scanner = TagScanner(input, "si")
            while (true) {
                val xml = scanner.next() ?: break
                val text = allText(xml)
                append(text)
            }
        }
        raf.seek(0)
    }

    private fun append(value: String) {
        if (count == offsets.size) offsets = offsets.copyOf(offsets.size * 2)
        offsets[count++] = raf.length()
        raf.seek(raf.length())
        val bytes = value.toByteArray(Charsets.UTF_8)
        raf.writeInt(bytes.size)
        raf.write(bytes)
    }

    /** Every `<t>` run inside one `<si>`, joined: rich text is one string. */
    private fun allText(xml: String): String {
        val out = StringBuilder()
        var index = 0
        while (true) {
            val start = xml.indexOf("<t", index)
            if (start < 0) break
            val after = xml.getOrNull(start + 2)
            if (after == null || !(after == ' ' || after == '>')) {
                index = start + 2
                continue
            }
            val openEnd = xml.indexOf('>', start)
            if (openEnd < 0) break
            if (xml[openEnd - 1] == '/') {
                index = openEnd + 1
                continue
            }
            val close = xml.indexOf("</t>", openEnd)
            if (close < 0) break
            out.append(unescape(xml.substring(openEnd + 1, close)))
            index = close + 4
        }
        return out.toString()
    }

    override fun close() {
        runCatching { raf.close() }
        runCatching { temp.delete() }
    }
}

/** Which cell styles are dates, read once from xl/styles.xml. */
internal class CellStyles(private val dateFormats: BooleanArray) {

    fun isDate(style: Int): Boolean = style in dateFormats.indices && dateFormats[style]

    companion object {
        private val BUILT_IN_DATE_IDS = setOf(14, 15, 16, 17, 18, 19, 20, 21, 22, 45, 46, 47)

        fun read(zip: ZipFile): CellStyles {
            val entry = zip.getEntry("xl/styles.xml") ?: return CellStyles(BooleanArray(0))
            val xml = runCatching { zip.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) } }
                .getOrDefault("")
            if (xml.isEmpty()) return CellStyles(BooleanArray(0))

            val custom = HashMap<Int, Boolean>()
            runCatching {
                val regex = Regex("""<numFmt\b[^>]*>""")
                for (match in regex.findAll(xml)) {
                    val id = attribute(match.value, "numFmtId")?.toIntOrNull() ?: continue
                    val code = attribute(match.value, "formatCode").orEmpty().lowercase()
                    val hasDate = code.contains('y') || code.contains('d')
                    val hasMonthOnly = code.contains('m') && !code.contains('0')
                    custom[id] = hasDate || hasMonthOnly
                }
            }

            val formats = ArrayList<Boolean>()
            runCatching {
                val cellXfs = xml.substringAfter("<cellXfs", "")
                val regex = Regex("""<xf\b[^>]*>""")
                for (match in regex.findAll(cellXfs)) {
                    val id = attribute(match.value, "numFmtId")?.toIntOrNull() ?: 0
                    formats.add(id in BUILT_IN_DATE_IDS || custom[id] == true)
                }
            }
            return CellStyles(formats.toBooleanArray())
        }
    }
}

/**
 * Streams the inner XML of every top-level `<tag>...</tag>` element in a document.
 *
 * It keeps a rolling window of the last chunk, so an element split across two reads is still one
 * element, and nothing larger than one element plus the window is ever held.
 */
internal class TagScanner(private val input: InputStream, private val tag: String) : Closeable {

    private val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8), 64 * 1024)
    private val chunk = CharArray(32 * 1024)
    private val buffer = StringBuilder(64 * 1024)
    private var eof = false
    private val open = "<$tag"
    private val close = "</$tag>"

    fun next(): String? {
        while (true) {
            val start = findOpen()
            if (start < 0) {
                // The whole buffer has been searched and the tag is not in it. Keep only enough to
                // finish a tag that straddles the next read, then read more.
                val keep = minOf(buffer.length, maxOf(open.length, 2))
                if (buffer.length > keep) buffer.delete(0, buffer.length - keep)
                if (!fill()) return null
                continue
            }
            val openEnd = buffer.indexOf(">", start)
            if (openEnd < 0) {
                if (!fill()) return null
                continue
            }
            if (buffer[openEnd - 1] == '/') {
                val element = buffer.substring(start, openEnd + 1)
                buffer.delete(0, openEnd + 1)
                return element
            }
            val end = buffer.indexOf(close, openEnd)
            if (end < 0) {
                if (!fill()) return null
                continue
            }
            val element = buffer.substring(start, end + close.length)
            buffer.delete(0, end + close.length)
            return element
        }
    }

    private fun findOpen(): Int {
        var from = 0
        while (true) {
            val index = buffer.indexOf(open, from)
            if (index < 0) return -1
            val after = buffer.getOrNull(index + open.length)
            if (after == null || after == ' ' || after == '>' || after == '/') return index
            from = index + open.length
        }
    }

    private fun fill(): Boolean {
        if (eof) return false
        val read = reader.read(chunk)
        if (read <= 0) {
            eof = true
            return false
        }
        buffer.append(chunk, 0, read)
        return true
    }

    override fun close() {
        runCatching { reader.close() }
    }
}

/** One attribute out of an XML tag, with entities decoded. */
internal fun attribute(tag: String, name: String): String? {
    val regex = Regex("""\b${Regex.escape(name)}\s*=\s*("([^"]*)"|'([^']*)')""")
    val match = regex.find(tag) ?: return null
    val value = match.groupValues[2].ifEmpty { match.groupValues[3] }
    return unescape(value)
}

internal fun unescape(value: String): String {
    if (value.indexOf('&') < 0) return value
    val out = StringBuilder(value.length)
    var index = 0
    while (index < value.length) {
        val ch = value[index]
        if (ch != '&') {
            out.append(ch)
            index++
            continue
        }
        val end = value.indexOf(';', index)
        if (end < 0 || end - index > 10) {
            out.append(ch)
            index++
            continue
        }
        val entity = value.substring(index + 1, end)
        val decoded = when {
            entity == "amp" -> "&"
            entity == "lt" -> "<"
            entity == "gt" -> ">"
            entity == "quot" -> "\""
            entity == "apos" -> "'"
            entity == "nbsp" -> "\u00A0"
            entity.startsWith("#x") || entity.startsWith("#X") ->
                entity.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
            entity.startsWith("#") -> entity.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) }
            else -> null
        }
        if (decoded == null) {
            out.append(ch)
            index++
        } else {
            out.append(decoded)
            index = end + 1
        }
    }
    return out.toString()
}

/** Picks the reader a file needs, or says which format is not a table. */
object Sources {

    /** What a file is, from its name and its first bytes, without parsing it. */
    fun kindOf(file: File, name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension == "xlsx" || extension == "xlsm") return "xlsx"
        if (extension == "tsv") return "tsv"
        if (extension == "csv") return "csv"
        if (extension == "pdf") return "pdf"
        val head = ByteArray(8)
        val read = runCatching { FileInputStream(file).use { it.read(head) } }.getOrDefault(0)
        if (read >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) {
            // A zip: an OOXML package is the only one this app reads as a table.
            return "zip"
        }
        if (read >= 4 && head[0] == '%'.code.toByte() && head[1] == 'P'.code.toByte() &&
            head[2] == 'D'.code.toByte() && head[3] == 'F'.code.toByte()
        ) {
            return "pdf"
        }
        return if (extension.isEmpty()) "text" else extension
    }

    /** Opens a table. A workbook with many sheets needs [sheet]; the first one is used otherwise. */
    fun open(file: File, name: String, sheet: String? = null): RowSource = when (kindOf(file, name)) {
        "xlsx" -> XlsxSource(file, sheet)
        "tsv" -> DelimitedSource(file, "tsv")
        "csv", "text", "txt" -> DelimitedSource(file, "csv")
        "zip" -> throw Refused(
            Limits.refusal(
                "the file is a zip but not a workbook this app can read",
                "a zip archive",
                "If it is an xlsx, open and re-save it. If it is a zip of files, attach the file you need."
            )
        )

        "pdf" -> throw Refused(
            Limits.refusal(
                "a PDF has pages, not rows",
                "a PDF",
                "Use pdf_pages with a page range for a PDF, or export the table to CSV or XLSX."
            )
        )

        else -> throw Refused(
            Limits.refusal(
                "this file is not a table the app can read",
                "a .${name.substringAfterLast('.', "unknown")} file",
                "Send a CSV, TSV or XLSX, or a PDF with a text layer."
            )
        )
    }
}
