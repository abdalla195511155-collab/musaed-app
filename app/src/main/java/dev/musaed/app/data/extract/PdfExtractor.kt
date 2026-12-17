package dev.musaed.app.data.extract

import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.floor

/**
 * PDF text extraction with font encoding support.
 *
 * The old reader pulled literal strings out of content streams and handed the raw bytes back as
 * text. That works for a PDF whose fonts happen to be Latin-1 and silently produces garbage for
 * anything else: a document using an Identity-H CID font, or a subset TrueType font whose byte
 * codes are glyph indices, came back as mojibake. Arabic was the visible symptom.
 *
 * This reads the document structure instead:
 *  - objects, including compressed object streams, so fonts and pages can be found at all;
 *  - each page's resources and its content streams;
 *  - every font's /ToUnicode CMap (bfchar and bfrange, one and two byte codes), which is the
 *    mapping that turns glyph codes back into the characters the author typed;
 *  - simple-font encodings (WinAnsi) for the fonts that do not carry a CMap.
 *
 * When a character cannot be decoded it is dropped and counted, and the result is reported as
 * [ExtractionStatus.PARTIAL] with the font names in the reason. Garbled text is never returned as
 * if it were fine.
 */
internal object PdfExtractor {

    fun extract(bytes: ByteArray): ExtractionResult =
        ByteArrayPdfSource(bytes).use { extract(it) }

    /** The same reader over a source the caller owns; the caller closes it. */
    fun extract(source: PdfSource): ExtractionResult {
        val document = PdfDocument(source)
        val pages = document.pages()

        if (pages.isEmpty()) {
            // A PDF with no page objects (or one too broken to describe its pages): fall back to
            // reading the streams directly, which still recovers text from simple documents.
            val text = TextUtil.tidy(document.rawStreamText())
            if (text.isEmpty()) {
                // Say how many objects were found at all. "No page objects" reads the same whether
                // the file was not parsed (zero objects) or was parsed and simply had no pages, and
                // those are different bugs in different places.
                return ExtractionResult.unsupported(
                    DocumentType.PDF,
                    "no page objects and no text streams: the file is not a readable PDF " +
                        "(${document.objectCount} objects were found in ${source.length} bytes)"
                )
            }
            return ExtractionResult(
                type = DocumentType.PDF,
                status = ExtractionStatus.PARTIAL,
                text = text,
                blocks = listOf(Block.Paragraph(text)),
                pageCount = 0,
                reason = "the page tree could not be read; text came from the raw content streams"
            )
        }

        val parsedPages = ArrayList<Page.Parsed>(pages.size)
        val warnings = ArrayList<String>()
        val unmappedFonts = LinkedHashSet<String>()
        var undecoded = 0

        pages.forEachIndexed { index, page ->
            val parsed = page.extractLines()
            parsedPages.add(parsed)
            undecoded += parsed.undecoded
            unmappedFonts.addAll(parsed.unmappedFonts)
            if (parsed.undecoded > 0) {
                warnings.add(
                    "page ${index + 1}: ${parsed.undecoded} characters came from fonts without a usable " +
                        "encoding map (${parsed.unmappedFonts.joinToString(", ")})"
                )
            }
        }

        val text = TextUtil.tidy(orderPages(parsedPages))
        val anyText = text.isNotEmpty()
        val blocks = ArrayList<Block>()
        parsedPages.forEachIndexed { index, parsed ->
            blocks.add(Block.Page(index + 1, TextUtil.tidy(parsed.text(reordered = true))))
            // A page whose runs fall into columns is also offered as a table, so the statement
            // reader sees cells instead of a page of text with one cell per line.
            PdfTable.of(index + 1, parsed.positioned)?.let { blocks.add(Block.Table(it)) }
        }
        val status = when {
            !anyText -> ExtractionStatus.PARTIAL
            undecoded > 0 -> ExtractionStatus.PARTIAL
            else -> ExtractionStatus.OK
        }
        val reason = when {
            undecoded > 0 ->
                "$undecoded characters could not be decoded and were dropped: " +
                    "${unmappedFonts.joinToString(", ")} has no ToUnicode map"
            !anyText -> "the document has no text layer (it is probably a scan)"
            else -> null
        }
        return ExtractionResult(
            type = DocumentType.PDF,
            status = status,
            text = text,
            blocks = blocks,
            pageCount = pages.size,
            reason = reason,
            warnings = warnings
        )
    }

    /**
     * Pages reordered into reading order, with the direction chosen once for the whole document so
     * a page cannot disagree with its neighbours.
     */
    private fun orderPages(parsedPages: List<Page.Parsed>): String {
        val asWritten = parsedPages.joinToString("\n\n") { it.text(reordered = false) }
        val reordered = parsedPages.joinToString("\n\n") { it.text(reordered = true) }
        if (asWritten == reordered) return asWritten
        val writtenScore = ArabicBidi.readingOrderScore(asWritten)
        val reorderedScore = ArabicBidi.readingOrderScore(reordered)
        return if (reorderedScore >= writtenScore) reordered else asWritten
    }

    /**
     * The same reader, rendering only the pages in [from]..[to].
     *
     * A statement that runs to hundreds of pages is asked about a few of them at a time, and
     * rendering every page to answer about one is how a preview turns into an out-of-memory kill.
     * The page tree is still parsed whole (that is cheap: it is object references, not text), but
     * only the requested pages have their content streams decoded and their text built.
     */
    fun extractRange(bytes: ByteArray, from: Int, to: Int): ExtractionResult =
        ByteArrayPdfSource(bytes).use { extractRange(it, from, to) }

    /**
     * The same page range, read from the file through a memory map.
     *
     * This is the entry point a 100 MB statement should use: the file is never copied into the heap,
     * so the cost of reading five pages is five pages' worth of text rather than the whole document
     * three times over.
     */
    fun extractRange(file: java.io.File, from: Int, to: Int): ExtractionResult =
        MappedPdfSource(file).use { extractRange(it, from, to) }

    fun extractRange(source: PdfSource, from: Int, to: Int): ExtractionResult {
        val document = PdfDocument(source)
        val pages = document.pages()
        if (pages.isEmpty()) return extract(source)
        val first = from.coerceIn(1, pages.size)
        val last = to.coerceIn(first, pages.size)
        val warnings = ArrayList<String>()
        val unmappedFonts = LinkedHashSet<String>()
        var undecoded = 0
        val blocks = ArrayList<Block>(last - first + 1)
        for (index in (first - 1)..(last - 1)) {
            val parsed = pages[index].extractLines()
            undecoded += parsed.undecoded
            unmappedFonts.addAll(parsed.unmappedFonts)
            if (parsed.undecoded > 0) {
                warnings.add(
                    "page ${index + 1}: ${parsed.undecoded} characters came from fonts without a " +
                        "usable encoding map (${parsed.unmappedFonts.joinToString(", ")})"
                )
            }
            blocks.add(Block.Page(index + 1, TextUtil.tidy(parsed.text(reordered = true))))
            PdfTable.of(index + 1, parsed.positioned)?.let { blocks.add(Block.Table(it)) }
        }
        val text = blocks.filterIsInstance<Block.Page>().joinToString("\n\n") { it.text }
        val status = when {
            text.isBlank() -> ExtractionStatus.PARTIAL
            undecoded > 0 -> ExtractionStatus.PARTIAL
            else -> ExtractionStatus.OK
        }
        val reason = when {
            undecoded > 0 ->
                "$undecoded characters could not be decoded and were dropped: " +
                    "${unmappedFonts.joinToString(", ")} has no ToUnicode map"
            text.isBlank() -> "the requested pages have no text layer (they are probably a scan)"
            else -> null
        }
        return ExtractionResult(
            type = DocumentType.PDF,
            status = status,
            text = text,
            blocks = blocks,
            pageCount = pages.size,
            reason = reason,
            warnings = warnings
        )
    }

    // ---------------------------------------------------------------------------------------
    // PDF values
    // ---------------------------------------------------------------------------------------

    internal sealed class PdfValue {
        object Null : PdfValue()
        data class Bool(val value: Boolean) : PdfValue()
        data class Num(val value: Double) : PdfValue()
        data class Str(val bytes: ByteArray) : PdfValue()
        data class Name(val value: String) : PdfValue()
        data class Arr(val items: List<PdfValue>) : PdfValue()
        data class Dict(val entries: Map<String, PdfValue>) : PdfValue() {
            operator fun get(key: String): PdfValue? = entries[key]
        }
        data class Ref(val number: Int) : PdfValue()
    }

    /** A tiny lexer over the file's bytes, read as Latin-1 so every byte maps to one char. */
    internal class PdfLexer(private val src: CharSequence, var pos: Int = 0) {

        fun eof(): Boolean = pos >= src.length

        fun skipSpace() {
            while (pos < src.length) {
                val c = src[pos]
                when {
                    c == '%' -> {
                        while (pos < src.length && src[pos] != '\n' && src[pos] != '\r') pos++
                    }
                    c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\u000C' || c == '\u0000' -> pos++
                    else -> return
                }
            }
        }

        fun skipEol() {
            if (pos < src.length && src[pos] == '\r') pos++
            if (pos < src.length && src[pos] == '\n') pos++
        }

        fun startsWithWord(word: String): Boolean = src.startsWith(word, pos)

        fun parseValue(): PdfValue? {
            skipSpace()
            if (eof()) return null
            return when (val c = src[pos]) {
                '/' -> PdfValue.Name(readName())
                '(' -> readLiteralString()
                '[' -> readArray()
                '<' -> if (pos + 1 < src.length && src[pos + 1] == '<') readDict() else readHexString()
                '+', '-', '.' -> readNumberOrRef()
                else -> when {
                    c.isDigit() -> readNumberOrRef()
                    src.startsWith("true", pos) -> {
                        pos += 4
                        PdfValue.Bool(true)
                    }
                    src.startsWith("false", pos) -> {
                        pos += 5
                        PdfValue.Bool(false)
                    }
                    src.startsWith("null", pos) -> {
                        pos += 4
                        PdfValue.Null
                    }
                    else -> {
                        // An operator or keyword: consume it so callers can keep walking.
                        while (pos < src.length && !isDelimiter(src[pos])) pos++
                        null
                    }
                }
            }
        }

        private fun isDelimiter(c: Char): Boolean =
            c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\u000C' || c == '\u0000' ||
                c == '(' || c == ')' || c == '<' || c == '>' || c == '[' || c == ']' ||
                c == '{' || c == '}' || c == '/' || c == '%'

        private fun readName(): String {
            pos++ // '/'
            val start = pos
            while (pos < src.length && !isDelimiter(src[pos])) pos++
            return src.substring(start, pos)
        }

        private fun readArray(): PdfValue {
            pos++ // '['
            val items = ArrayList<PdfValue>()
            while (true) {
                skipSpace()
                if (eof()) break
                if (src[pos] == ']') {
                    pos++
                    break
                }
                val value = parseValue()
                if (value == null) {
                    if (src[pos] == ']') continue
                    if (eof()) break
                    // Unknown token inside an array: step over it.
                    while (pos < src.length && !isDelimiter(src[pos])) pos++
                    if (!eof() && src[pos] == ']') continue
                    continue
                }
                items.add(value)
            }
            return PdfValue.Arr(items)
        }

        private fun readDict(): PdfValue {
            pos += 2 // '<<'
            val entries = LinkedHashMap<String, PdfValue>()
            while (true) {
                skipSpace()
                if (eof()) break
                if (src.startsWith(">>", pos)) {
                    pos += 2
                    break
                }
                if (src[pos] != '/') {
                    // Not a key: step over whatever this is.
                    if (parseValue() == null) {
                        while (pos < src.length && !isDelimiter(src[pos])) pos++
                        if (eof()) break
                        pos++
                    }
                    continue
                }
                val key = readName()
                val value = parseValue() ?: PdfValue.Null
                entries[key] = value
            }
            return PdfValue.Dict(entries)
        }

        private fun readLiteralString(): PdfValue.Str {
            pos++ // '('
            val out = StringBuilder()
            var depth = 1
            while (pos < src.length) {
                val c = src[pos]
                when (c) {
                    '\\' -> {
                        pos++
                        if (pos >= src.length) break
                        when (val escape = src[pos]) {
                            'n' -> {
                                out.append('\n')
                                pos++
                            }
                            'r' -> {
                                out.append('\r')
                                pos++
                            }
                            't' -> {
                                out.append('\t')
                                pos++
                            }
                            'b' -> {
                                out.append('\b')
                                pos++
                            }
                            'f' -> {
                                out.append('\u000C')
                                pos++
                            }
                            '(', ')', '\\' -> {
                                out.append(escape)
                                pos++
                            }
                            '\r' -> {
                                pos++
                                skipEol()
                            }
                            '\n' -> pos++
                            in '0'..'7' -> {
                                var octal = 0
                                var digits = 0
                                while (digits < 3 && pos < src.length && src[pos] in '0'..'7') {
                                    octal = octal * 8 + (src[pos] - '0')
                                    pos++
                                    digits++
                                }
                                out.append((octal and 0xFF).toChar())
                            }
                            else -> {
                                out.append(escape)
                                pos++
                            }
                        }
                    }
                    '(' -> {
                        depth++
                        out.append(c)
                        pos++
                    }
                    ')' -> {
                        depth--
                        pos++
                        if (depth == 0) break
                        out.append(c)
                    }
                    else -> {
                        out.append(c)
                        pos++
                    }
                }
            }
            return PdfValue.Str(out.toString().toByteArray(Charsets.ISO_8859_1))
        }

        private fun readHexString(): PdfValue.Str {
            pos++ // '<'
            val hex = StringBuilder()
            while (pos < src.length && src[pos] != '>') {
                val c = src[pos]
                if (c.isLetterOrDigit()) hex.append(c)
                pos++
            }
            if (pos < src.length) pos++ // '>'
            if (hex.length % 2 == 1) hex.append('0')
            val bytes = ByteArray(hex.length / 2)
            for (index in bytes.indices) {
                val value = hex.substring(index * 2, index * 2 + 2).toIntOrNull(16) ?: 0
                bytes[index] = value.toByte()
            }
            return PdfValue.Str(bytes)
        }

        private fun readNumberOrRef(): PdfValue {
            val start = pos
            if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
            while (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) pos++
            val text = src.substring(start, pos)
            val number = text.toDoubleOrNull() ?: 0.0
            // "12 0 R" is a reference to object 12.
            if (text.none { it == '.' }) {
                val save = pos
                skipSpace()
                val genStart = pos
                while (pos < src.length && src[pos].isDigit()) pos++
                if (pos > genStart) {
                    skipSpace()
                    if (pos < src.length && src[pos] == 'R' &&
                        (pos + 1 >= src.length || isDelimiter(src[pos + 1]))
                    ) {
                        pos++
                        return PdfValue.Ref(number.toInt())
                    }
                }
                pos = save
            }
            return PdfValue.Num(number)
        }
    }

    internal class PdfEntry(val dict: PdfValue.Dict?, val stream: ByteArray?)

    // ---------------------------------------------------------------------------------------
    // Document
    // ---------------------------------------------------------------------------------------

    internal class PdfDocument(private val source: PdfSource) {

        private val entries = HashMap<Int, PdfEntry>()

        /** How many objects the scan found, so a failure can say whether anything was parsed. */
        val objectCount: Int get() = entries.size

        init {
            scanObjects()
            expandObjectStreams()
        }

        private fun scanObjects() {
            // No String is built from the file, and no Regex either.
            //
            // Android's java.util.regex.Matcher keeps its subject as a String: hand it a
            // CharSequence that is not a String and it scans text.toString(), which here is
            // "PdfSource@1a2b3c". The scan then found nothing, a real 63-page statement came back
            // as "no page objects and no text streams", and the app told the model the file was
            // unreadable while the same bytes read as 63 pages in the JVM test. A hand-written scan
            // walks the source itself and behaves the same on both.
            val src: CharSequence = source
            var cursor = 0
            while (true) {
                val header = findObjectHeader(src, cursor) ?: break
                val number = parseInt(src, header[0], header[1])
                var next = header[2]
                if (number != null) {
                    val lexer = PdfLexer(src, header[2])
                    val value = lexer.parseValue()
                    val dict = value as? PdfValue.Dict
                    var stream: ByteArray? = null
                    lexer.skipSpace()
                    if (lexer.startsWithWord("stream")) {
                        lexer.pos += "stream".length
                        lexer.skipEol()
                        val from = lexer.pos
                        val declared = (dict?.get("Length") as? PdfValue.Num)?.value?.toInt()
                        var to = -1
                        if (declared != null && declared >= 0 && from + declared <= src.length) {
                            to = from + declared
                        }
                        if (to < 0) {
                            val marker = src.indexOf("endstream", from)
                            to = if (marker < 0) src.length else marker
                            while (to > from && (src[to - 1] == '\n' || src[to - 1] == '\r')) to--
                        }
                        stream = source.bytesOf(from, to)
                        lexer.pos = to
                    }
                    entries[number] = PdfEntry(dict, stream)
                    next = maxOf(lexer.pos, header[2])
                }
                cursor = if (next > cursor) next else cursor + 1
            }
        }

        /**
         * The next "N G obj" header at or after [from], as [numberStart, numberEnd, valueStart].
         *
         * A hand-written scan rather than a pattern, for the reason in [scanObjects]. "obj" has to
         * end the word, or "objx" would match and the lexer would read a value out of nothing.
         */
        private fun findObjectHeader(src: CharSequence, from: Int): IntArray? {
            var i = from
            while (i < src.length) {
                if (!src[i].isDigit()) { i++; continue }
                var a = i
                while (a < src.length && src[a].isDigit()) a++
                var b = a
                while (b < src.length && src[b].isWhitespace()) b++
                if (b == a) { i = a; continue }
                var c = b
                while (c < src.length && src[c].isDigit()) c++
                if (c == b) { i = a; continue }
                var d = c
                while (d < src.length && src[d].isWhitespace()) d++
                if (d == c) { i = a; continue }
                if (d + 3 <= src.length &&
                    src[d] == 'o' && src[d + 1] == 'b' && src[d + 2] == 'j' &&
                    (d + 3 == src.length || !src[d + 3].isLetterOrDigit())
                ) {
                    return intArrayOf(i, a, d + 3)
                }
                i = a
            }
            return null
        }

        private fun parseInt(src: CharSequence, from: Int, to: Int): Int? {
            if (to <= from) return null
            var value = 0L
            for (index in from until to) {
                val c = src[index]
                if (c < '0' || c > '9') return null
                value = value * 10 + (c - '0')
                if (value > Int.MAX_VALUE) return null
            }
            return value.toInt()
        }

        /** Objects packed into an /ObjStm stream are invisible to a plain scan; unpack them. */
        private fun expandObjectStreams() {
            val containers = entries.entries
                .filter { (_, entry) -> nameOf(entry.dict?.get("Type")) == "ObjStm" }
                .map { it.value }
            containers.forEach { container ->
                val data = streamOf(container) ?: return@forEach
                val count = (container.dict?.get("N") as? PdfValue.Num)?.value?.toInt() ?: return@forEach
                val first = (container.dict?.get("First") as? PdfValue.Num)?.value?.toInt() ?: return@forEach
                val text = String(data, Charsets.ISO_8859_1)
                if (first > text.length) return@forEach
                val header = text.substring(0, first).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                var index = 0
                var unpacked = 0
                while (index + 1 < header.size && unpacked < count) {
                    val number = header[index].toIntOrNull()
                    val offset = header[index + 1].toIntOrNull()
                    if (number != null && offset != null) {
                        val lexer = PdfLexer(text, first + offset)
                        val value = lexer.parseValue()
                        if (value is PdfValue.Dict && !entries.containsKey(number)) {
                            entries[number] = PdfEntry(value, null)
                        }
                        unpacked++
                    }
                    index += 2
                }
            }
        }

        private fun nameOf(value: PdfValue?): String? = (resolve(value) as? PdfValue.Name)?.value

        fun resolve(value: PdfValue?, depth: Int = 0): PdfValue? {
            if (value == null) return null
            if (value is PdfValue.Ref && depth < 12) {
                val target = entries[value.number] ?: return null
                return target.dict ?: PdfValue.Null
            }
            return value
        }

        private fun dictOf(value: PdfValue?): PdfValue.Dict? = resolve(value) as? PdfValue.Dict

        fun streamOf(entry: PdfEntry?): ByteArray? {
            val raw = entry?.stream ?: return null
            val filterValue = resolve(entry.dict?.get("Filter"))
            val filters = when (filterValue) {
                is PdfValue.Name -> listOf(filterValue.value)
                is PdfValue.Arr -> filterValue.items.mapNotNull { (resolve(it) as? PdfValue.Name)?.value }
                else -> emptyList()
            }
            var data = raw
            for (filter in filters) {
                data = when (filter) {
                    "FlateDecode", "Fl" -> inflate(data) ?: return null
                    // reportlab writes every content stream as ASCII85 then Flate. Without this
                    // every page decoded to nothing, the document was reported as having no text
                    // layer, and a live run spent 28 Python calls trying to read it by hand.
                    "ASCII85Decode", "A85" -> ascii85(data) ?: return null
                    "ASCIIHexDecode", "AHx" -> asciiHex(data) ?: return null
                    else -> return null // An image or an unsupported filter: not text.
                }
            }
            return data
        }

        /**
         * ASCII85, as PDF writes it: "z" is four zero bytes, a trailing "~>" ends the data, and a
         * last group of fewer than five characters is padded with "u" before decoding.
         */
        private fun ascii85(input: ByteArray): ByteArray? {
            val out = java.io.ByteArrayOutputStream(input.size)
            val group = IntArray(5)
            var count = 0
            var i = 0
            while (i < input.size) {
                val c = input[i].toInt() and 0xFF
                i++
                if (c == 0x7E) break
                if (c == 32 || c == 10 || c == 13 || c == 9 || c == 0) continue
                if (c == 122) {
                    if (count != 0) return null
                    repeat(4) { out.write(0) }
                    continue
                }
                if (c < 33 || c > 117) return null
                group[count++] = c - 33
                if (count == 5) {
                    var value = 0L
                    for (k in 0 until 5) value = value * 85 + group[k]
                    out.write((value shr 24).toInt() and 0xFF)
                    out.write((value shr 16).toInt() and 0xFF)
                    out.write((value shr 8).toInt() and 0xFF)
                    out.write(value.toInt() and 0xFF)
                    count = 0
                }
            }
            if (count > 0) {
                for (k in count until 5) group[k] = 84
                var value = 0L
                for (k in 0 until 5) value = value * 85 + group[k]
                val bytes = intArrayOf(
                    (value shr 24).toInt() and 0xFF,
                    (value shr 16).toInt() and 0xFF,
                    (value shr 8).toInt() and 0xFF,
                    value.toInt() and 0xFF
                )
                for (k in 0 until count - 1) out.write(bytes[k])
            }
            return out.toByteArray()
        }

        /** ASCIIHex: pairs of hex digits up to ">", an odd last digit meaning a trailing zero. */
        private fun asciiHex(input: ByteArray): ByteArray? {
            val out = java.io.ByteArrayOutputStream(input.size / 2)
            var high = -1
            for (b in input) {
                val c = b.toInt() and 0xFF
                if (c == 62) break
                if (c == 32 || c == 10 || c == 13 || c == 9) continue
                val digit = Character.digit(c, 16)
                if (digit < 0) return null
                if (high < 0) high = digit else {
                    out.write((high shl 4) or digit)
                    high = -1
                }
            }
            if (high >= 0) out.write(high shl 4)
            return out.toByteArray()
        }

        private fun streamOf(value: PdfValue?): ByteArray? {
            val reference = value as? PdfValue.Ref ?: return null
            return streamOf(entries[reference.number])
        }

        fun pages(): List<Page> {
            val pageEntries = entries.entries
                .filter { (_, entry) -> nameOf(entry.dict?.get("Type")) == "Page" }
                .sortedBy { it.key }
            return pageEntries.map { (number, entry) ->
                val dict = entry.dict ?: PdfValue.Dict(emptyMap())
                val resources = dictOf(dict["Resources"])
                val fonts = readFonts(resources)
                val content = readContent(dict)
                Page(number, content, fonts)
            }
        }

        private fun readContent(pageDict: PdfValue.Dict): String {
            val contents = pageDict["Contents"]
            val builder = StringBuilder()
            when (val resolved = resolve(contents)) {
                is PdfValue.Arr -> resolved.items.forEach { item ->
                    streamOf(item)?.let { builder.append(String(it, Charsets.ISO_8859_1)).append('\n') }
                }
                null -> Unit
                else -> streamOf(contents)?.let { builder.append(String(it, Charsets.ISO_8859_1)) }
            }
            return builder.toString()
        }

        private fun readFonts(resources: PdfValue.Dict?): Map<String, PdfFont> {
            val fontDict = dictOf(resources?.get("Font")) ?: return emptyMap()
            val fonts = LinkedHashMap<String, PdfFont>()
            fontDict.entries.forEach { (name, value) ->
                val dict = dictOf(value) ?: return@forEach
                fonts[name] = readFont(name, dict)
            }
            return fonts
        }

        private fun readFont(name: String, dict: PdfValue.Dict): PdfFont {
            val subtype = nameOf(dict["Subtype"])
            val encodingName = when (val encoding = resolve(dict["Encoding"])) {
                is PdfValue.Name -> encoding.value
                is PdfValue.Dict -> nameOf(encoding["BaseEncoding"])
                else -> null
            }
            val toUnicode = (dict["ToUnicode"] as? PdfValue.Ref)?.let { reference ->
                streamOf(entries[reference.number])?.let { data ->
                    CMap.parse(String(data, Charsets.ISO_8859_1))
                }
            }
            val twoByte = subtype == "Type0"
            return PdfFont(
                resourceName = name,
                subtype = subtype,
                twoByte = twoByte,
                toUnicode = toUnicode,
                encodingName = encodingName
            )
        }

        /** The old, structure-blind path: every stream that parses as content, in file order. */
        fun rawStreamText(): String {
            val out = StringBuilder()
            entries.entries.sortedBy { it.key }.forEach { (_, entry) ->
                val data = streamOf(entry) ?: return@forEach
                val text = String(data, Charsets.ISO_8859_1)
                if (!looksLikeContent(text)) return@forEach
                out.append(Page(0, text, emptyMap()).extractLines().text(reordered = true)).append('\n')
            }
            return out.toString()
        }

        private fun looksLikeContent(text: String): Boolean =
            text.contains("BT") && (text.contains("Tj") || text.contains("TJ"))
    }

    private fun inflate(raw: ByteArray): ByteArray? {
        val first = runCatching {
            val inflater = Inflater()
            try {
                inflater.setInput(raw)
                val out = java.io.ByteArrayOutputStream(raw.size * 3)
                val buffer = ByteArray(64 * 1024)
                while (!inflater.finished()) {
                    val read = inflater.inflate(buffer)
                    if (read == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    } else {
                        out.write(buffer, 0, read)
                    }
                }
                out.toByteArray()
            } finally {
                inflater.end()
            }
        }.getOrNull()
        if (first != null && first.isNotEmpty()) return first
        // Some writers produce raw deflate without the zlib wrapper.
        return runCatching {
            val inflater = Inflater(true)
            try {
                inflater.setInput(raw)
                val out = java.io.ByteArrayOutputStream(raw.size * 3)
                val buffer = ByteArray(64 * 1024)
                while (!inflater.finished()) {
                    val read = inflater.inflate(buffer)
                    if (read == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    } else {
                        out.write(buffer, 0, read)
                    }
                }
                out.toByteArray()
            } finally {
                inflater.end()
            }
        }.getOrNull()
    }

    // ---------------------------------------------------------------------------------------
    // Fonts
    // ---------------------------------------------------------------------------------------

    internal class PdfFont(
        val resourceName: String,
        val subtype: String?,
        val twoByte: Boolean,
        val toUnicode: CMap?,
        val encodingName: String?
    ) {
        val hasWinAnsi: Boolean = encodingName == null ||
            encodingName == "WinAnsiEncoding" || encodingName == "StandardEncoding" ||
            encodingName == "MacRomanEncoding"

        fun codeBytes(): Int = toUnicode?.codeBytes ?: if (twoByte) 2 else 1
    }

    /** A parsed /ToUnicode CMap: glyph code to the characters the author typed. */
    internal class CMap(val codeBytes: Int, val map: Map<Int, String>) {

        fun decode(bytes: ByteArray): Pair<String, Int> {
            val out = StringBuilder()
            var unmapped = 0
            val width = codeBytes
            var index = 0
            while (index < bytes.size) {
                val code = if (width == 2) {
                    if (index + 1 >= bytes.size) {
                        (bytes[index].toInt() and 0xFF)
                    } else {
                        ((bytes[index].toInt() and 0xFF) shl 8) or (bytes[index + 1].toInt() and 0xFF)
                    }
                } else {
                    bytes[index].toInt() and 0xFF
                }
                val text = map[code]
                if (text != null) {
                    out.append(text)
                } else {
                    // Printable ASCII is safe to keep: a CMap that omits it still means ASCII.
                    if (width == 1 && code in 0x20..0x7E) out.append(code.toChar()) else unmapped++
                }
                index += width
            }
            return out.toString() to unmapped
        }

        companion object {
            private val SECTION = Regex("begin(codespacerange|bfchar|bfrange)([\\s\\S]*?)end\\1")

            fun parse(text: String): CMap? {
                var codeBytes = 0
                val map = HashMap<Int, String>()

                SECTION.findAll(text).forEach { section ->
                    val kind = section.groupValues[1]
                    val body = section.groupValues[2]
                    when (kind) {
                        "codespacerange" -> {
                            val tokens = tokens(body)
                            var index = 0
                            while (index + 1 < tokens.size) {
                                val low = tokens[index] as? Token.Hex
                                val high = tokens[index + 1] as? Token.Hex
                                if (low != null && high != null && low.bytes.isNotEmpty()) {
                                    codeBytes = maxOf(codeBytes, low.bytes.size)
                                }
                                index += 2
                            }
                        }
                        "bfchar" -> {
                            val tokens = tokens(body)
                            var index = 0
                            while (index + 1 < tokens.size) {
                                val src = tokens[index] as? Token.Hex
                                val dst = tokens[index + 1] as? Token.Hex
                                if (src != null && dst != null) {
                                    map[codeOf(src.bytes)] = utf16(dst.bytes)
                                }
                                index += 2
                            }
                        }
                        "bfrange" -> {
                            val tokens = tokens(body)
                            var index = 0
                            while (index + 2 < tokens.size) {
                                val low = tokens[index] as? Token.Hex
                                val high = tokens[index + 1] as? Token.Hex
                                when (val destination = tokens[index + 2]) {
                                    is Token.Hex -> {
                                        if (low != null && high != null) {
                                            val start = codeOf(low.bytes)
                                            val end = codeOf(high.bytes)
                                            val base = destination.bytes
                                            if (base.size >= 2 && end >= start && end - start <= 65_535) {
                                                for (offset in 0..(end - start)) {
                                                    map[start + offset] = utf16(increment(base, offset))
                                                }
                                            }
                                        }
                                        index += 3
                                    }
                                    is Token.Array -> {
                                        if (low != null) {
                                            val start = codeOf(low.bytes)
                                            destination.items.forEachIndexed { offset, hex ->
                                                map[start + offset] = utf16(hex.bytes)
                                            }
                                        }
                                        index += 3
                                    }
                                    else -> index += 1
                                }
                            }
                        }
                    }
                }

                if (map.isEmpty() && codeBytes == 0) return null
                return CMap(if (codeBytes == 0) 1 else codeBytes, map)
            }

            private fun increment(bytes: ByteArray, offset: Int): ByteArray {
                if (bytes.isEmpty()) return bytes
                val copy = bytes.copyOf()
                var carry = offset
                var index = copy.size - 1
                while (index >= 0 && carry > 0) {
                    val value = (copy[index].toInt() and 0xFF) + carry
                    copy[index] = (value and 0xFF).toByte()
                    carry = value shr 8
                    index--
                }
                return copy
            }

            private fun codeOf(bytes: ByteArray): Int {
                var value = 0
                for (byte in bytes) value = (value shl 8) or (byte.toInt() and 0xFF)
                return value
            }

            private fun utf16(bytes: ByteArray): String = when {
                bytes.isEmpty() -> ""
                bytes.size == 1 -> (bytes[0].toInt() and 0xFF).toChar().toString()
                else -> String(bytes, Charsets.UTF_16BE)
            }

            private sealed class Token {
                data class Hex(val bytes: ByteArray) : Token()
                data class Array(val items: List<Hex>) : Token()
                data class Number(val value: Int) : Token()
            }

            private fun tokens(body: String): List<Token> {
                val out = ArrayList<Token>()
                var index = 0
                while (index < body.length) {
                    val c = body[index]
                    when {
                        c == '<' -> {
                            val end = body.indexOf('>', index)
                            if (end < 0) break
                            out.add(Token.Hex(hexBytes(body.substring(index + 1, end))))
                            index = end + 1
                        }
                        c == '[' -> {
                            val end = body.indexOf(']', index)
                            if (end < 0) break
                            val inner = body.substring(index + 1, end)
                            val items = Regex("<([0-9A-Fa-f\\s]*)>").findAll(inner)
                                .map { Token.Hex(hexBytes(it.groupValues[1])) }
                                .toList()
                            out.add(Token.Array(items))
                            index = end + 1
                        }
                        c.isDigit() || c == '-' -> {
                            var end = index
                            while (end < body.length && (body[end].isDigit() || body[end] == '-')) end++
                            body.substring(index, end).toIntOrNull()?.let { out.add(Token.Number(it)) }
                            index = end
                        }
                        else -> index++
                    }
                }
                return out
            }

            private fun hexBytes(hex: String): ByteArray {
                val digits = hex.filter { it.isLetterOrDigit() }
                if (digits.isEmpty()) return ByteArray(0)
                val padded = if (digits.length % 2 == 1) digits + "0" else digits
                val bytes = ByteArray(padded.length / 2)
                for (index in bytes.indices) {
                    bytes[index] = (padded.substring(index * 2, index * 2 + 2).toIntOrNull(16) ?: 0).toByte()
                }
                return bytes
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Pages and content streams
    // ---------------------------------------------------------------------------------------

    internal class Page(
        val number: Int,
        val content: String,
        val fonts: Map<String, PdfFont>
    ) {
        /** A run of text as the page draws it: where it starts, and what it says. */
        data class Run(val x: Double, val y: Double, val text: String)

        /** One printed line: the runs that sit on it, in the order they were drawn. */
        data class Line(val runs: List<Run>)

        /** One page's text as decoded runs per line, plus what could not be decoded. */
        data class Parsed(
            val lines: List<List<String>>,
            val undecoded: Int,
            val unmappedFonts: List<String>,
            /**
             * The same lines with the x each run starts at.
             *
             * This is what a table needs and what the reader threw away: a PDF has no columns, only
             * text placed at positions, so the only thing that says "this figure belongs in the
             * debit column" is where it sits across the page.
             */
            val positioned: List<Line> = emptyList()
        ) {
            fun text(reordered: Boolean): String = lines.joinToString("\n") { line ->
                val joined = if (reordered) ArabicBidi.reorder(line) else line.joinToString("")
                TextUtil.normaliseArabicForms(joined)
            }
        }

        fun extractLines(): Parsed {
            val lines = ArrayList<MutableList<String>>()
            val runs = ArrayList<Run>()
            var currentLine = ArrayList<String>()
            var undecoded = 0
            val unmappedFonts = LinkedHashSet<String>()
            var currentFont: PdfFont? = null
            var textY: Double? = null
            var currentX = 0.0
            var currentY = 0.0
            var leading = 0.0
            val operands = ArrayList<PdfValue>()
            val lexer = PdfLexer(content)

            fun newline() {
                if (currentLine.isNotEmpty()) {
                    lines.add(currentLine)
                    currentLine = ArrayList()
                }
            }

            fun append(chunk: String) {
                if (chunk.isEmpty()) return
                currentLine.add(chunk)
                // The x is the position the run starts at, which is what a column is made of. The
                // advance within a run is not tracked: no font widths are parsed, and a column's
                // left edge is all the table reader needs.
                runs.add(Run(currentX, currentY, chunk))
            }

            fun moveTo(y: Double) {
                if (textY != null && abs(y - textY!!) > 0.5) newline()
                textY = y
            }

            fun show(value: PdfValue?) {
                val bytes = (value as? PdfValue.Str)?.bytes ?: return
                val font = currentFont
                val cmap = font?.toUnicode
                if (cmap != null) {
                    val width = cmap.codeBytes
                    var index = 0
                    while (index < bytes.size) {
                        val code = if (width == 2 && index + 1 < bytes.size) {
                            ((bytes[index].toInt() and 0xFF) shl 8) or (bytes[index + 1].toInt() and 0xFF)
                        } else {
                            bytes[index].toInt() and 0xFF
                        }
                        val mapped = cmap.map[code]
                        when {
                            mapped != null -> append(mapped)
                            width == 1 && code in 0x20..0x7E -> append(code.toChar().toString())
                            else -> {
                                undecoded++
                                unmappedFonts.add(font.resourceName)
                            }
                        }
                        index += width
                    }
                    return
                }
                if (font != null && font.twoByte) {
                    // A two-byte CID font with no CMap: the codes are glyph ids, not characters.
                    undecoded += maxOf(1, bytes.size / 2)
                    unmappedFonts.add(font.resourceName)
                    return
                }
                val text = StringBuilder()
                var missed = 0
                for (byte in bytes) {
                    val code = byte.toInt() and 0xFF
                    when {
                        code in 0x20..0x7E -> text.append(code.toChar())
                        code in 0xA0..0xFF -> text.append(winAnsi(code))
                        code == 0x09 -> text.append('\t')
                        else -> missed++
                    }
                }
                if (missed > 0) {
                    undecoded += missed
                    unmappedFonts.add(font?.resourceName ?: "unknown font")
                }
                append(text.toString())
            }

            while (true) {
                lexer.skipSpace()
                if (lexer.eof()) break
                val c = content[lexer.pos]
                val value = if (c == '/' || c == '(' || c == '<' || c == '[' || c.isDigit() || c == '-' || c == '+' || c == '.') {
                    lexer.parseValue()
                } else {
                    null
                }
                if (value != null) {
                    operands.add(value)
                    continue
                }
                val start = lexer.pos
                while (lexer.pos < content.length && !isDelimiterChar(content[lexer.pos])) lexer.pos++
                if (lexer.pos == start) {
                    lexer.pos++
                    continue
                }
                val operator = content.substring(start, lexer.pos)
                when (operator) {
                    "Tf" -> {
                        val name = (operands.getOrNull(operands.size - 2) as? PdfValue.Name)?.value
                        currentFont = if (name != null) fonts[name] else null
                    }
                    "Td", "TD" -> {
                        val dx = (operands.getOrNull(operands.size - 2) as? PdfValue.Num)?.value ?: 0.0
                        val dy = (operands.getOrNull(operands.size - 1) as? PdfValue.Num)?.value ?: 0.0
                        currentX += dx
                        currentY += dy
                        moveTo(currentY)
                        if (operator == "TD") leading = -dy
                    }
                    "Tm" -> {
                        val x = (operands.getOrNull(operands.size - 2) as? PdfValue.Num)?.value ?: 0.0
                        val y = (operands.getOrNull(operands.size - 1) as? PdfValue.Num)?.value ?: 0.0
                        currentX = x
                        currentY = y
                        moveTo(y)
                    }
                    "TL" -> leading = (operands.lastOrNull() as? PdfValue.Num)?.value ?: leading
                    "T*" -> {
                        currentY -= if (leading != 0.0) leading else 12.0
                        newline()
                        textY = currentY
                    }
                    "Tj" -> show(operands.lastOrNull())
                    "TJ" -> {
                        val array = operands.lastOrNull() as? PdfValue.Arr
                        array?.items?.forEach { item ->
                            when (item) {
                                is PdfValue.Str -> show(item)
                                is PdfValue.Num -> if (item.value < -180) append(" ")
                                else -> Unit
                            }
                        }
                    }
                    "'", "\"" -> {
                        newline()
                        show(operands.lastOrNull())
                    }
                    "ET" -> newline()
                    "BT" -> Unit
                }
                operands.clear()
            }
            newline()
            return Parsed(lines, undecoded, unmappedFonts.toList(), groupIntoLines(runs))
        }

        /**
         * Runs grouped into printed lines by their y, not by where the drawing commands happened to
         * break.
         *
         * A bank statement draws each cell in its own text object, so the line breaks the content
         * stream contains say nothing about the row a cell belongs to. The baseline does: cells
         * printed on one row share a y, and a table is read by putting them back in that row and
         * ordering them across the page.
         */
        private fun groupIntoLines(runs: List<Run>): List<Line> {
            if (runs.isEmpty()) return emptyList()
            val sorted = runs.sortedWith(compareByDescending<Run> { it.y }.thenBy { it.x })
            val lines = ArrayList<Line>()
            var current = ArrayList<Run>()
            var currentY = sorted.first().y
            for (run in sorted) {
                if (abs(run.y - currentY) > 2.0) {
                    lines.add(Line(current.toList()))
                    current = ArrayList()
                    currentY = run.y
                }
                current.add(run)
            }
            if (current.isNotEmpty()) lines.add(Line(current.toList()))
            return lines
        }

        private fun isDelimiterChar(c: Char): Boolean =
            c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\u000C' || c == '\u0000' ||
                c == '(' || c == ')' || c == '<' || c == '>' || c == '[' || c == ']' ||
                c == '{' || c == '}' || c == '/' || c == '%'
    }

    /** The few WinAnsi positions that differ from Latin-1. */
    private fun winAnsi(code: Int): Char = when (code) {
        0x80 -> '\u20AC'
        0x82 -> '\u201A'
        0x83 -> '\u0192'
        0x84 -> '\u201E'
        0x85 -> '\u2026'
        0x86 -> '\u2020'
        0x87 -> '\u2021'
        0x88 -> '\u02C6'
        0x89 -> '\u2030'
        0x8A -> '\u0160'
        0x8B -> '\u2039'
        0x8C -> '\u0152'
        0x8E -> '\u017D'
        0x91 -> '\u2018'
        0x92 -> '\u2019'
        0x93 -> '\u201C'
        0x94 -> '\u201D'
        0x95 -> '\u2022'
        0x96 -> '\u2013'
        0x97 -> '\u2014'
        0x98 -> '\u02DC'
        0x99 -> '\u2122'
        0x9A -> '\u0161'
        0x9B -> '\u203A'
        0x9C -> '\u0153'
        0x9E -> '\u017E'
        0x9F -> '\u0178'
        else -> code.toChar()
    }
}
