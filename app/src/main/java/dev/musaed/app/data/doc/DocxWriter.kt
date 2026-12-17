package dev.musaed.app.data.doc

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A report as a Word document, laid out right to left where its text is Arabic.
 *
 * Word shapes Arabic itself, so the shaping this app does for a PDF is not needed here - but the
 * direction is. A paragraph without `<w:bidi/>` is a left-to-right paragraph that happens to hold
 * Arabic: the words are right, and the numbers, dates, punctuation and column order around them are
 * not. So every paragraph carries its own direction, every Arabic run is marked as complex script,
 * and a table is marked `<w:bidiVisual/>` so its first column is the rightmost one, the way it was
 * written.
 *
 * Long reports are the reader's job here: Word breaks pages, so this only has to say what may not
 * be split. Headings keep with the text under them, and a table row never splits across pages.
 */
internal object DocxWriter {

    /** The body of the report, as the bytes of a .docx. */
    fun write(blocks: List<DocBlock>, title: String): ByteArray {
        val body = StringBuilder(16 * 1024)
        if (title.isNotBlank()) {
            body.append(
                paragraph(
                    title,
                    Format(size = 40, bold = true, keepNext = true, after = 240),
                    rtl = Bidi.paragraphLevel(title) == 1
                )
            )
        }
        for (block in blocks) {
            when (block) {
                is DocBlock.Heading -> {
                    val format = when (block.level) {
                        1 -> Format(size = 34, bold = true, keepNext = true, before = 360, outline = 0)
                        2 -> Format(size = 28, bold = true, keepNext = true, before = 300, after = 100, outline = 1)
                        else -> Format(size = 24, bold = true, keepNext = true, before = 240, after = 80, outline = 2)
                    }
                    body.append(paragraph(block.text, format, rtl = Bidi.paragraphLevel(block.text) == 1))
                }

                is DocBlock.Paragraph -> {
                    body.append(paragraph(block.text, rtl = Bidi.paragraphLevel(block.text) == 1))
                }

                is DocBlock.Bullets -> {
                    for (item in block.items) {
                        body.append(
                            paragraph(
                                "•  " + item,
                                rtl = Bidi.paragraphLevel(item) == 1,
                                indent = true
                            )
                        )
                    }
                }

                is DocBlock.Table -> body.append(table(block))
            }
        }

        val document = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
            append("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" ")
            append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">")
            append("<w:body>")
            append(body)
            append("<w:sectPr>")
            append("<w:footerReference w:type=\"default\" r:id=\"rId2\"/>")
            append("<w:pgSz w:w=\"11906\" w:h=\"16838\"/>")
            append("<w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" ")
            append("w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/>")
            append("</w:sectPr>")
            append("</w:body></w:document>")
        }

        val out = ByteArrayOutputStream(64 * 1024)
        ZipOutputStream(out).use { zip ->
            fun put(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            put("[Content_Types].xml", CONTENT_TYPES)
            put("_rels/.rels", ROOT_RELS)
            put("word/document.xml", document)
            put("word/_rels/document.xml.rels", DOCUMENT_RELS)
            put("word/styles.xml", STYLES)
            put("word/settings.xml", SETTINGS)
            put("word/footer1.xml", FOOTER)
            put("docProps/core.xml", CORE)
            put("docProps/app.xml", APP)
        }
        return out.toByteArray()
    }

    // ---- pieces ------------------------------------------------------------------------------

    /**
     * One paragraph, with everything it needs said on the paragraph itself.
     *
     * A heading used to be a `w:pStyle` reference to a heading style. LibreOffice, opening the
     * document, ignored the paragraph's own `w:jc` for those and drew every heading at the left
     * margin while the body was right-aligned - and Word, WPS and Google Docs each decide for
     * themselves what a style means. A report whose title is at the wrong margin on the reader's
     * machine is a report that looks broken, so nothing here is left to a style: the size, the
     * weight, the spacing, the outline level and the alignment are written on the paragraph.
     */
    private class Format(
        val size: Int = 22,
        val bold: Boolean = false,
        val keepNext: Boolean = false,
        val before: Int = 0,
        val after: Int = 120,
        val outline: Int = -1
    )

    private fun paragraph(text: String, format: Format = Format(), rtl: Boolean, indent: Boolean = false): String {
        val builder = StringBuilder(text.length + 400)
        builder.append("<w:p><w:pPr>")
        // A heading that is split from the paragraph under it is a heading that has stopped doing
        // its job; keepNext is how Word is told not to leave it at the foot of a page.
        if (format.keepNext) builder.append("<w:keepNext/>")
        if (rtl) builder.append("<w:bidi/>")
        builder.append("<w:spacing w:before=\"").append(format.before).append("\" w:after=\"")
            .append(format.after).append("\" w:line=\"300\" w:lineRule=\"auto\"/>")
        // `start`, not `right`: LibreOffice reads right/left in a right-to-left paragraph the
        // other way round (a paragraph marked right is drawn at the left margin), while `start`
        // and `end` are logical and every renderer that reads them agrees. Measured against
        // LibreOffice 7 with every value of w:jc before choosing this one.
        builder.append("<w:jc w:val=\"start\"/>")
        if (format.outline >= 0) builder.append("<w:outlineLvl w:val=\"").append(format.outline).append("\"/>")
        if (indent) builder.append("<w:ind w:start=\"360\"/>")
        builder.append("</w:pPr>")
        for ((index, line) in text.split('\n').withIndex()) {
            if (index > 0) builder.append("<w:r><w:br/></w:r>")
            appendRuns(builder, line, rtl, format)
        }
        builder.append("</w:p>")
        return builder.toString()
    }

    private fun appendRuns(builder: StringBuilder, line: String, rtl: Boolean, format: Format) {
        val protected = if (rtl) NumericRuns.ranges(line) else emptyList()
        var index = 0
        while (index < line.length) {
            val range = protected.firstOrNull { index >= it.first && index <= it.last }
            val end = if (range != null) range.last + 1 else {
                val next = protected.firstOrNull { it.first > index }?.first ?: line.length
                next
            }
            val segment = line.substring(index, end)
            // A left-to-right mark on each side is what actually holds a date together: a run
            // marked as not right-to-left is still reordered by the paragraph, while these two
            // characters are strong left-to-right stops the reordering cannot cross.
            val text = if (range != null) "\u200E$segment\u200E" else segment
            builder.append("<w:r><w:rPr>")
            builder.append("<w:rFonts w:ascii=\"Arial\" w:hAnsi=\"Arial\" w:cs=\"Arial\"/>")
            if (format.bold) builder.append("<w:b/><w:bCs/>")
            builder.append("<w:sz w:val=\"").append(format.size).append("\"/>")
            builder.append("<w:szCs w:val=\"").append(format.size).append("\"/>")
            if (rtl) builder.append("<w:rtl/>")
            builder.append("</w:rPr><w:t xml:space=\"preserve\">").append(escape(text)).append("</w:t></w:r>")
            index = end
        }
    }

    private fun table(table: DocBlock.Table): String {
        val columns = maxOf(table.header.size, table.rows.maxOfOrNull { it.size } ?: 0)
        if (columns == 0) return ""
        val rtl = Bidi.paragraphLevel(table.header.joinToString(" ")) == 1 ||
            table.rows.any { row -> Bidi.paragraphLevel(row.joinToString(" ")) == 1 }
        val columnWidth = 9000 / columns
        val builder = StringBuilder()
        builder.append("<w:tbl><w:tblPr>")
        // The first column of the content is the rightmost column on the page.
        if (rtl) builder.append("<w:bidiVisual/>")
        builder.append("<w:tblW w:w=\"5000\" w:type=\"pct\"/>")
        builder.append("<w:tblBorders>")
        for (edge in listOf("top", "left", "bottom", "right", "insideH", "insideV")) {
            builder.append("<w:").append(edge)
                .append(" w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"A6A6A6\"/>")
        }
        builder.append("</w:tblBorders>")
        builder.append("</w:tblPr>")
        builder.append("<w:tblGrid>")
        repeat(columns) { builder.append("<w:gridCol w:w=\"").append(columnWidth).append("\"/>") }
        builder.append("</w:tblGrid>")

        fun row(cells: List<String>, header: Boolean) {
            builder.append("<w:tr>")
            if (header) {
                // The header row is repeated on every page the table runs onto.
                builder.append("<w:trPr><w:tblHeader/><w:cantSplit/></w:trPr>")
            } else {
                builder.append("<w:trPr><w:cantSplit/></w:trPr>")
            }
            for (column in 0 until columns) {
                val text = cells.getOrNull(column).orEmpty()
                builder.append("<w:tc><w:tcPr><w:tcW w:w=\"").append(columnWidth).append("\" w:type=\"dxa\"/>")
                if (header) builder.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"EFEFEF\"/>")
                builder.append("</w:tcPr>")
                val cellRtl = Bidi.paragraphLevel(text) == 1 || rtl
                builder.append(paragraph(text, Format(after = 40), rtl = cellRtl))
                builder.append("</w:tc>")
            }
            builder.append("</w:tr>")
        }

        row(table.header, header = true)
        table.rows.forEach { row(it, header = false) }
        builder.append("</w:tbl>")
        // Word wants a paragraph between a table and whatever follows it.
        builder.append("<w:p><w:pPr>")
        if (rtl) builder.append("<w:bidi/><w:jc w:val=\"start\"/>")
        builder.append("</w:pPr></w:p>")
        return builder.toString()
    }

    private fun escape(text: String): String = buildString(text.length + 16) {
        for (character in text) {
            when (character) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                // A character XML cannot carry at all is dropped rather than written as a file
                // Word refuses to open.
                else -> if (character.code < 0x20 && character != '\t') Unit else append(character)
            }
        }
    }

    private val CONTENT_TYPES = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
          <Default Extension="xml" ContentType="application/xml"/>
          <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
          <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
          <Override PartName="/word/settings.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.settings+xml"/>
          <Override PartName="/word/footer1.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml"/>
          <Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>
          <Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>
        </Types>
    """.trimIndent()

    private val ROOT_RELS = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
          <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>
          <Relationship Id="rId4" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/>
        </Relationships>
    """.trimIndent()

    private val DOCUMENT_RELS = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
          <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/footer" Target="footer1.xml"/>
          <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/settings" Target="settings.xml"/>
        </Relationships>
    """.trimIndent()

    private val SETTINGS = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <w:settings xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
          <w:themeFontLang w:val="en-US" w:bidi="ar-SA"/>
          <w:defaultTabStop w:val="720"/>
          <w:characterSpacingControl w:val="doNotCompress"/>
        </w:settings>
    """.trimIndent()

    private val FOOTER = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <w:ftr xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
          <w:p>
            <w:pPr><w:bidi/><w:jc w:val="center"/></w:pPr>
            <w:r><w:rPr><w:rtl/></w:rPr><w:t xml:space="preserve">صفحة </w:t></w:r>
            <w:fldSimple w:instr=" PAGE "><w:r><w:t>1</w:t></w:r></w:fldSimple>
            <w:r><w:rPr><w:rtl/></w:rPr><w:t xml:space="preserve"> من </w:t></w:r>
            <w:fldSimple w:instr=" NUMPAGES "><w:r><w:t>1</w:t></w:r></w:fldSimple>
          </w:p>
        </w:ftr>
    """.trimIndent()

    private val CORE = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
            xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/"
            xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
          <dc:creator>Musaed</dc:creator>
          <cp:lastModifiedBy>Musaed</cp:lastModifiedBy>
        </cp:coreProperties>
    """.trimIndent()

    private val APP = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties">
          <Application>Musaed</Application>
        </Properties>
    """.trimIndent()

    /**
     * The styles the document uses: a right-to-left default, three heading levels that keep with
     * the text under them, and a title.
     */
    private val STYLES = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
          <w:docDefaults>
            <w:rPrDefault>
              <w:rPr>
                <w:rFonts w:ascii="Arial" w:hAnsi="Arial" w:cs="Arial"/>
                <w:sz w:val="22"/><w:szCs w:val="22"/>
                <w:lang w:val="en-US" w:bidi="ar-SA"/>
              </w:rPr>
            </w:rPrDefault>
            <w:pPrDefault>
              <w:pPr>
                <w:spacing w:after="120" w:line="300" w:lineRule="auto"/>
              </w:pPr>
            </w:pPrDefault>
          </w:docDefaults>
          <w:style w:type="paragraph" w:default="1" w:styleId="Normal">
            <w:name w:val="Normal"/>
          </w:style>
        </w:styles>
    """.trimIndent()
}
