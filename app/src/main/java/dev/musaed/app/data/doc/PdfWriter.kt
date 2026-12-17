package dev.musaed.app.data.doc

import java.io.ByteArrayOutputStream
import java.text.Normalizer
import java.util.Locale
import java.util.zip.Deflater

/**
 * A report as a PDF: a real page, in Arabic, with the font that draws it carried inside the file.
 *
 * The hard part of Arabic in PDF is that a PDF has no idea what a letter is. It draws glyphs in the
 * order it is given, at the widths the font declares. So everything a reader does for free has to
 * be done here, before the bytes are written:
 *
 *  - **shaping** - each letter is written as its isolated, initial, medial or final form
 *    ([ArabicShaper]), because otherwise every word comes out as separate letters;
 *  - **bidi** - the line is reordered into the visual sequence a reader's eye follows ([Bidi]),
 *    because a PDF draws left to right whatever the language is;
 *  - **an embedded font** - the same font whose glyphs were chosen is written into the file
 *    ([DocFonts]), so the reader cannot substitute one without Arabic and turn the page into boxes;
 *  - **a ToUnicode map** - so the text can still be selected, searched and read back out, which is
 *    also what lets the app's own preview show the report rather than a page of nothing.
 *
 * Long reports are laid out page by page: a table breaks between rows and repeats its header on the
 * next page, a heading is never left alone at the foot of a page, and every page carries its number.
 */
internal object PdfWriter {

    private const val PAGE_WIDTH = 595.28f
    private const val PAGE_HEIGHT = 841.89f
    private const val MARGIN_LEFT = 56f
    private const val MARGIN_RIGHT = 56f
    private const val MARGIN_TOP = 62f
    private const val MARGIN_BOTTOM = 62f
    private const val FOOTER_BASELINE = 30f

    private const val BODY_SIZE = 11f
    private const val TABLE_SIZE = 9.5f
    private const val CELL_PADDING = 5f
    private const val ROW_PADDING = 4f

    private const val CONTENT_WIDTH = PAGE_WIDTH - MARGIN_LEFT - MARGIN_RIGHT

    /** One font family, with the glyphs that ended up on the page and what each one says. */
    private class Family(val font: TrueTypeFont) {
        /** Glyph number to the characters it was drawn for, for the ToUnicode map. */
        val used = LinkedHashMap<Int, String>()

        fun glyph(codePoint: Int): Int {
            val glyph = font.glyphId(codePoint)
            return if (glyph != 0) glyph else font.glyphId('?'.code)
        }
    }

    /** A font at a size, and the name it is drawn under on the page. */
    private class Face(val family: Family, val size: Float, val resource: String) {
        val lineHeight: Float = size * 1.45f

        fun advance(unit: ArabicShaper.Unit): Float =
            family.font.advance(family.glyph(unit.codePoint)) * size / family.font.unitsPerEm
    }

    /** One laid-out line: the units to draw, already in visual order, and how wide it is. */
    private class Line(
        val units: List<ArabicShaper.Unit>,
        val levels: IntArray,
        val width: Float,
        val level: Int
    )

    private class Page {
        val ops = StringBuilder(4096)
        var cursor = PAGE_HEIGHT - MARGIN_TOP
    }

    fun write(blocks: List<DocBlock>, title: String, fonts: DocFonts): ByteArray {
        val regular = Family(TrueTypeFont(fonts.regular))
        val bold = Family(TrueTypeFont(fonts.bold))
        val pages = ArrayList<Page>()
        var page = Page()
        pages += page

        val body = Face(regular, BODY_SIZE, "F1")
        val tableBody = Face(regular, TABLE_SIZE, "F1")
        val tableHeader = Face(bold, TABLE_SIZE, "F2")

        fun newPage() {
            page = Page()
            pages += page
        }

        fun ensure(height: Float) {
            if (page.cursor - height < MARGIN_BOTTOM) newPage()
        }

        fun putLine(face: Face, line: Line, x: Float, baseline: Float) = drawLine(page, face, line, x, baseline)

        /** A block of text, one line at a time, breaking the page between lines when it must. */
        fun putParagraph(text: String, face: Face, gapAfter: Float) {
            for (line in layout(text, face, CONTENT_WIDTH)) {
                ensure(face.lineHeight)
                page.cursor -= face.lineHeight
                val x = if (line.level == 1) PAGE_WIDTH - MARGIN_RIGHT - line.width else MARGIN_LEFT
                putLine(face, line, x, page.cursor + face.size * 0.28f)
            }
            page.cursor -= gapAfter
        }

        if (title.isNotBlank()) {
            val face = Face(bold, 20f, "F2")
            for (line in layout(title, face, CONTENT_WIDTH)) {
                ensure(face.lineHeight)
                page.cursor -= face.lineHeight
                val x = if (line.level == 1) PAGE_WIDTH - MARGIN_RIGHT - line.width else MARGIN_LEFT
                putLine(face, line, x, page.cursor + face.size * 0.28f)
            }
            page.cursor -= 12f
        }

        for (block in blocks) {
            when (block) {
                is DocBlock.Heading -> {
                    val size = when (block.level) {
                        1 -> 17f
                        2 -> 14f
                        3 -> 12.5f
                        else -> 11.5f
                    }
                    val face = Face(bold, size, "F2")
                    val lines = layout(block.text, face, CONTENT_WIDTH)
                    val before = if (page.cursor < PAGE_HEIGHT - MARGIN_TOP - 1f) size * 0.75f else 0f
                    // A heading left alone at the foot of a page has stopped doing its job: it
                    // takes the first two lines of the block under it with it, or it moves over.
                    val keepWith = 2 * body.lineHeight + 6f
                    ensure(before + lines.size * face.lineHeight + keepWith)
                    page.cursor -= before
                    for (line in lines) {
                        page.cursor -= face.lineHeight
                        val x = if (line.level == 1) PAGE_WIDTH - MARGIN_RIGHT - line.width else MARGIN_LEFT
                        putLine(face, line, x, page.cursor + face.size * 0.28f)
                    }
                    page.cursor -= size * 0.4f
                }

                is DocBlock.Paragraph -> putParagraph(block.text, body, gapAfter = 6f)

                is DocBlock.Bullets -> {
                    for (item in block.items) {
                        val marker = "•"
                        val markerWidth = width(marker, body) + 6f
                        val direction = Bidi.paragraphLevel(item)
                        val lines = layout(item, body, CONTENT_WIDTH - markerWidth)
                        lines.forEachIndexed { index, line ->
                            ensure(body.lineHeight)
                            page.cursor -= body.lineHeight
                            val baseline = page.cursor + body.size * 0.28f
                            if (direction == 1) {
                                val textRight = PAGE_WIDTH - MARGIN_RIGHT - markerWidth
                                if (index == 0) {
                                    val bullet = layout(marker, body, markerWidth).first()
                                    putLine(body, bullet, PAGE_WIDTH - MARGIN_RIGHT - bullet.width, baseline)
                                }
                                putLine(body, line, textRight - line.width, baseline)
                            } else {
                                if (index == 0) putLine(body, layout(marker, body, markerWidth).first(), MARGIN_LEFT, baseline)
                                putLine(body, line, MARGIN_LEFT + markerWidth, baseline)
                            }
                        }
                        page.cursor -= 2f
                    }
                    page.cursor -= 6f
                }

                is DocBlock.Table -> {
                    val columns = maxOf(block.header.size, block.rows.maxOfOrNull { it.size } ?: 0)
                    if (columns == 0) continue
                    val widths = columnWidths(block, columns, tableBody, tableHeader)
                    val rtl = Bidi.paragraphLevel(block.header.joinToString(" ")) == 1 ||
                        block.rows.any { row -> Bidi.paragraphLevel(row.joinToString(" ")) == 1 }

                    fun columnLeft(column: Int): Float {
                        val before = (0 until column).sumOf { widths[it].toDouble() }.toFloat()
                        // A right-to-left table starts at the right margin: the first column of the
                        // content is the rightmost column on the page, the order an Arabic reader
                        // reads it in.
                        return if (rtl) PAGE_WIDTH - MARGIN_RIGHT - before - widths[column]
                        else MARGIN_LEFT + before
                    }

                    fun cellLines(text: String, column: Int, face: Face): List<Line> =
                        layout(text, face, widths[column] - 2 * CELL_PADDING)

                    fun rowHeight(cells: List<String>, face: Face): Float {
                        val tallest = cells.mapIndexed { column, text ->
                            cellLines(text, column, face).size
                        }.maxOrNull() ?: 1
                        return tallest * face.lineHeight + 2 * ROW_PADDING
                    }

                    fun drawRow(cells: List<String>, face: Face, shaded: Boolean) {
                        val height = rowHeight(cells, face)
                        val top = page.cursor
                        val bottom = top - height
                        if (shaded) {
                            page.ops.append(fmt(0.93f)).append(" g ")
                            page.ops.append(fmt(MARGIN_LEFT)).append(' ').append(fmt(bottom)).append(' ')
                            page.ops.append(fmt(CONTENT_WIDTH)).append(' ').append(fmt(height)).append(" re f\n")
                            page.ops.append("0 g\n")
                        }
                        cells.forEachIndexed { column, text ->
                            val left = columnLeft(column)
                            cellLines(text, column, face).forEachIndexed { index, line ->
                                val baseline = top - ROW_PADDING - face.lineHeight * index - face.size * 0.85f
                                val x = if (rtl) left + widths[column] - CELL_PADDING - line.width
                                else left + CELL_PADDING
                                putLine(face, line, x, baseline)
                            }
                        }
                        page.ops.append("0.8 G 0.5 w\n")
                        page.ops.append(fmt(MARGIN_LEFT)).append(' ').append(fmt(bottom)).append(" m ")
                        page.ops.append(fmt(MARGIN_LEFT + CONTENT_WIDTH)).append(' ').append(fmt(bottom)).append(" l S\n")
                        page.ops.append("0 g\n")
                        page.cursor = bottom
                    }

                    val headerHeight = rowHeight(block.header, tableHeader)
                    val firstRowHeight = block.rows.firstOrNull()?.let { rowHeight(it, tableBody) } ?: 0f
                    ensure(headerHeight + firstRowHeight + 4f)
                    drawRow(block.header, tableHeader, shaded = true)
                    for (row in block.rows) {
                        val height = rowHeight(row, tableBody)
                        if (page.cursor - height < MARGIN_BOTTOM) {
                            newPage()
                            drawRow(block.header, tableHeader, shaded = true)
                        }
                        drawRow(row, tableBody, shaded = false)
                    }
                    page.cursor -= 8f
                }
            }
        }

        // The page numbers are written once the number of pages is known: a footer that says
        // "page 3 of 3" cannot be written by a page that does not know there are three.
        val total = pages.size
        pages.forEachIndexed { number, it ->
            val face = Face(regular, 9f, "F1")
            val text = "صفحة ${number + 1} من $total"
            val line = layout(text, face, CONTENT_WIDTH).first()
            it.ops.append("0.75 G 0.6 w\n")
            it.ops.append(
                fmt(MARGIN_LEFT) + " " + fmt(FOOTER_BASELINE + 12f) + " m " +
                    fmt(PAGE_WIDTH - MARGIN_RIGHT) + " " + fmt(FOOTER_BASELINE + 12f) + " l S\n"
            )
            it.ops.append("0 g\n")
            drawLine(it, face, line, (PAGE_WIDTH - line.width) / 2f, FOOTER_BASELINE)
        }

        return serialize(pages, regular, bold)
    }

    // ---- layout ------------------------------------------------------------------------------

    private fun width(text: String, face: Face): Float {
        var total = 0f
        for (unit in ArabicShaper.shape(text)) total += face.advance(unit)
        return total
    }

    /**
     * Breaks text into lines that fit [maxWidth], then puts each line into the order it is drawn in.
     *
     * Breaking happens in logical order, at spaces, because that is where a line may end in the
     * language; reordering happens per line, because that is what the Unicode algorithm says and
     * because a line's ends are what the reader sees.
     */
    private fun layout(text: String, face: Face, maxWidth: Float): List<Line> {
        val units = ArabicShaper.shape(text)
        if (units.isEmpty()) return listOf(Line(emptyList(), IntArray(0), 0f, Bidi.paragraphLevel(text)))
        val levels = Bidi.levels(text)
        val direction = Bidi.paragraphLevel(text)
        val lines = ArrayList<Line>()

        var start = 0
        while (start < units.size) {
            var width = 0f
            var lastBreak = -1
            var index = start
            while (index < units.size) {
                val advance = face.advance(units[index])
                if (units[index].codePoint == ' '.code) lastBreak = index
                if (width + advance > maxWidth && index > start) break
                width += advance
                index++
            }
            val end = when {
                index >= units.size -> units.size
                lastBreak > start -> lastBreak
                else -> index.coerceAtLeast(start + 1)
            }
            val slice = units.subList(start, end)
            var lineWidth = 0f
            for (unit in slice) lineWidth += face.advance(unit)
            val unitLevels = IntArray(slice.size) { levels[slice[it].from.coerceIn(0, levels.size - 1)] }
            val order = Bidi.reorder(unitLevels)
            val visual = order.map { slice[it] }
            lines += Line(visual, IntArray(visual.size) { unitLevels[order[it]] }, lineWidth, direction)
            start = if (lastBreak > start && end == lastBreak) lastBreak + 1 else end
        }
        return lines
    }

    /** Draws one line of text at [x] with its baseline at [baseline]. */
    private fun drawLine(page: Page, face: Face, line: Line, x: Float, baseline: Float) {
        if (line.units.isEmpty()) return
        page.ops.append("BT\n")
        page.ops.append('/').append(face.resource).append(' ').append(fmt(face.size)).append(" Tf\n")
        page.ops.append("1 0 0 1 ").append(fmt(x)).append(' ').append(fmt(baseline)).append(" Tm\n[")
        var previousAdvance = 0
        for ((index, unit) in line.units.withIndex()) {
            // A bracket or a parenthesis in a right-to-left run is drawn as its mirror image: the
            // character the author typed is the same one, facing the other way.
            val codePoint = if (line.levels.getOrNull(index)?.let { it % 2 == 1 } == true) {
                Bidi.mirror(unit.codePoint)
            } else {
                unit.codePoint
            }
            val glyph = face.family.glyph(codePoint)
            if (index > 0 && ArabicShaper.isMark(unit.codePoint) && previousAdvance > 0) {
                // A vowel mark has no width of its own: it is nudged back over the letter it
                // belongs to rather than left in the gap after it.
                page.ops.append(' ').append(-(previousAdvance / 2))
            }
            page.ops.append(" <").append(hex4(glyph)).append('>')
            face.family.used.putIfAbsent(glyph, unicodeOf(unit))
            previousAdvance = face.family.font.advance(glyph) * 1000 / face.family.font.unitsPerEm
        }
        page.ops.append("] TJ\nET\n")
    }

    private fun unicodeOf(unit: ArabicShaper.Unit): String {
        val code = Character.toChars(unit.codePoint).concatToString()
        // Presentation forms are the same letters in a different shape: what a reader should get
        // back when it copies the text is the letter that was written, not the shape it took.
        return Normalizer.normalize(code, Normalizer.Form.NFKC)
    }

    /**
     * Column widths from the content: as wide as the widest cell, then fitted to the page.
     *
     * A column of figures does not need the width of a sentence, and a column of sentences does not
     * get the whole page: the natural widths are scaled together, so every column keeps its share.
     */
    private fun columnWidths(
        table: DocBlock.Table,
        columns: Int,
        body: Face,
        header: Face
    ): FloatArray {
        val natural = FloatArray(columns) { 24f }
        for (column in 0 until columns) {
            var widest = width(table.header.getOrNull(column).orEmpty(), header)
            for (row in table.rows) widest = maxOf(widest, width(row.getOrNull(column).orEmpty(), body))
            natural[column] = widest + 2 * CELL_PADDING
        }
        val total = natural.sum()
        if (total <= 0f) return FloatArray(columns) { CONTENT_WIDTH / columns }
        val scale = CONTENT_WIDTH / total
        return FloatArray(columns) { column -> (natural[column] * scale).coerceIn(28f, CONTENT_WIDTH) }
    }

    // ---- serialization -----------------------------------------------------------------------

    private fun serialize(pages: List<Page>, regular: Family, bold: Family): ByteArray {
        val out = ByteArrayOutputStream(64 * 1024)
        val offsets = HashMap<Int, Int>()
        var next = 0

        fun startObject(): Int {
            val number = ++next
            offsets[number] = out.size()
            writeAscii(out, "$number 0 obj\n")
            return number
        }

        fun endObject() = writeAscii(out, "endobj\n")

        writeAscii(out, "%PDF-1.4\n")
        out.write(byteArrayOf(0x25, 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), 0x0A))

        val catalogNumber = 1
        val pagesNumber = 2
        next = 2

        val contentNumbers = ArrayList<Int>()
        for (page in pages) {
            val content = deflate(page.ops.toString().toByteArray(Charsets.US_ASCII))
            val contentNumber = startObject()
            writeAscii(out, "<< /Length ${content.size} /Filter /FlateDecode >>\nstream\n")
            out.write(content)
            writeAscii(out, "\nendstream\n")
            endObject()
            contentNumbers += contentNumber
        }

        val regularFont = writeFont(out, regular, ::startObject, ::endObject)
        val boldFont = writeFont(out, bold, ::startObject, ::endObject)

        val pageNumbers = ArrayList<Int>()
        for (index in pages.indices) {
            val number = startObject()
            pageNumbers += number
            writeAscii(
                out,
                "<< /Type /Page /Parent $pagesNumber 0 R /MediaBox [0 0 ${fmt(PAGE_WIDTH)} ${fmt(PAGE_HEIGHT)}] " +
                    "/Resources << /Font << /F1 $regularFont 0 R /F2 $boldFont 0 R >> >> " +
                    "/Contents ${contentNumbers[index]} 0 R >>\n"
            )
            endObject()
        }

        offsets[pagesNumber] = out.size()
        writeAscii(out, "$pagesNumber 0 obj\n")
        writeAscii(out, "<< /Type /Pages /Count ${pages.size} /Kids [")
        writeAscii(out, pageNumbers.joinToString(" ") { "$it 0 R" })
        writeAscii(out, "] >>\nendobj\n")

        offsets[catalogNumber] = out.size()
        writeAscii(out, "$catalogNumber 0 obj\n")
        writeAscii(out, "<< /Type /Catalog /Pages $pagesNumber 0 R >>\nendobj\n")

        val xref = out.size()
        val total = next + 1
        writeAscii(out, "xref\n0 $total\n")
        writeAscii(out, "0000000000 65535 f \n")
        for (number in 1 until total) {
            writeAscii(out, String.format(Locale.US, "%010d 00000 n \n", offsets[number] ?: 0))
        }
        writeAscii(out, "trailer\n<< /Size $total /Root $catalogNumber 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toByteArray()
    }

    /** A Type0 font with its own file inside: the glyph numbers here mean what they meant there. */
    private fun writeFont(
        out: ByteArrayOutputStream,
        family: Family,
        start: () -> Int,
        end: () -> Unit
    ): Int {
        val font = family.font
        val baseName = sanitizeName(font.postScriptName)

        val file = deflate(font.bytes)
        val fileNumber = start()
        writeAscii(out, "<< /Length ${file.size} /Length1 ${font.bytes.size} /Filter /FlateDecode >>\nstream\n")
        out.write(file)
        writeAscii(out, "\nendstream\n")
        end()

        val scale = 1000.0 / font.unitsPerEm
        val descriptorNumber = start()
        writeAscii(
            out,
            "<< /Type /FontDescriptor /FontName /$baseName /Flags 4 " +
                "/FontBBox [${(font.bbox[0] * scale).toInt()} ${(font.bbox[1] * scale).toInt()} " +
                "${(font.bbox[2] * scale).toInt()} ${(font.bbox[3] * scale).toInt()}] " +
                "/ItalicAngle ${fmt(font.italicAngle.toFloat())} /Ascent ${(font.ascent * scale).toInt()} " +
                "/Descent ${(font.descent * scale).toInt()} /CapHeight ${(font.capHeight * scale).toInt()} " +
                "/StemV 80 /FontFile2 $fileNumber 0 R >>\n"
        )
        end()

        val widths = StringBuilder()
        for ((glyph, _) in family.used) {
            widths.append(glyph).append(" [").append((font.advance(glyph) * scale).toInt()).append("] ")
        }
        val cidNumber = start()
        writeAscii(
            out,
            "<< /Type /Font /Subtype /CIDFontType2 /BaseFont /$baseName " +
                "/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> " +
                "/FontDescriptor $descriptorNumber 0 R /DW 1000 /W [${widths.toString().trim()}] " +
                "/CIDToGIDMap /Identity >>\n"
        )
        end()

        val toUnicodeNumber = start()
        val compressed = deflate(toUnicode(family).toByteArray(Charsets.US_ASCII))
        writeAscii(out, "<< /Length ${compressed.size} /Filter /FlateDecode >>\nstream\n")
        out.write(compressed)
        writeAscii(out, "\nendstream\n")
        end()

        val type0 = start()
        writeAscii(
            out,
            "<< /Type /Font /Subtype /Type0 /BaseFont /$baseName /Encoding /Identity-H " +
                "/DescendantFonts [$cidNumber 0 R] /ToUnicode $toUnicodeNumber 0 R >>\n"
        )
        end()
        return type0
    }

    private fun toUnicode(family: Family): String {
        val builder = StringBuilder()
        builder.append(
            "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n" +
                "/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n" +
                "/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n" +
                "1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n"
        )
        val entries = family.used.entries.toList()
        var index = 0
        while (index < entries.size) {
            val chunk = entries.subList(index, minOf(index + 100, entries.size))
            builder.append("${chunk.size} beginbfchar\n")
            for ((glyph, text) in chunk) {
                builder.append('<').append(hex4(glyph)).append("> <")
                for (character in text) builder.append(String.format(Locale.US, "%04X", character.code))
                builder.append(">\n")
            }
            builder.append("endbfchar\n")
            index += chunk.size
        }
        builder.append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n")
        return builder.toString()
    }

    private fun sanitizeName(name: String): String {
        val cleaned = name.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        return cleaned.ifBlank { "MusaedDoc" }
    }

    private fun deflate(bytes: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(bytes)
        deflater.finish()
        val buffer = ByteArray(16 * 1024)
        val out = ByteArrayOutputStream(bytes.size / 2 + 64)
        while (!deflater.finished()) {
            val read = deflater.deflate(buffer)
            out.write(buffer, 0, read)
        }
        deflater.end()
        return out.toByteArray()
    }

    private fun writeAscii(out: ByteArrayOutputStream, text: String) {
        out.write(text.toByteArray(Charsets.US_ASCII))
    }

    private fun fmt(value: Float): String = String.format(Locale.US, "%.2f", value)

    private fun hex4(value: Int): String = String.format(Locale.US, "%04X", value and 0xFFFF)
}
