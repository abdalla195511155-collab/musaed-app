package dev.musaed.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.musaed.app.ui.forText
import dev.musaed.app.ui.latinFirst

/** One rendered piece of a markdown answer. */
sealed interface MdBlock {
    data class Paragraph(val text: String) : MdBlock
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Code(val language: String, val code: String) : MdBlock
    data class Bullets(val items: List<String>) : MdBlock
    data class Numbered(val items: List<String>) : MdBlock
    data class Quote(val text: String) : MdBlock
    /** A pipe table: the header row and the body rows, cells already trimmed. */
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
    data object Rule : MdBlock
}

/**
 * A small markdown parser covering what models actually emit: headings, fenced code, bullets,
 * numbered lists, quotes, rules and inline bold/italic/code/links.
 *
 * Pure so it is unit tested; the Compose side below only draws the result.
 */
object Markdown {

    fun parse(text: String): List<MdBlock> {
        val blocks = mutableListOf<MdBlock>()
        val lines = text.replace("\r\n", "\n").split("\n")
        val paragraph = StringBuilder()

        fun flush() {
            if (paragraph.isNotBlank()) {
                blocks += MdBlock.Paragraph(paragraph.toString().trim())
                paragraph.setLength(0)
            }
        }

        var i = 0
        while (i < lines.size) {
            val trimmed = lines[i].trim()
            when {
                trimmed.startsWith("```") -> {
                    flush()
                    val language = trimmed.removePrefix("```").trim()
                    val code = StringBuilder()
                    i += 1
                    while (i < lines.size && !lines[i].trim().startsWith("```")) {
                        code.append(lines[i]).append('\n')
                        i += 1
                    }
                    blocks += MdBlock.Code(language, code.toString().trimEnd('\n'))
                }

                trimmed.isEmpty() -> flush()

                trimmed.startsWith("#") -> {
                    flush()
                    val level = trimmed.takeWhile { it == '#' }.length.coerceIn(1, 6)
                    blocks += MdBlock.Heading(level, trimmed.drop(level).trim())
                }

                trimmed == "---" || trimmed == "***" || trimmed == "___" -> {
                    flush()
                    blocks += MdBlock.Rule
                }

                trimmed.startsWith(">") -> {
                    flush()
                    val quote = mutableListOf<String>()
                    while (i < lines.size && lines[i].trim().startsWith(">")) {
                        quote += lines[i].trim().removePrefix(">").trim()
                        i += 1
                    }
                    blocks += MdBlock.Quote(quote.joinToString(" "))
                    continue
                }

                isBullet(trimmed) -> {
                    flush()
                    val items = mutableListOf<String>()
                    while (i < lines.size && isBullet(lines[i].trim())) {
                        items += lines[i].trim().drop(2).trim()
                        i += 1
                    }
                    blocks += MdBlock.Bullets(items)
                    continue
                }

                isNumbered(trimmed) -> {
                    flush()
                    val items = mutableListOf<String>()
                    while (i < lines.size && isNumbered(lines[i].trim())) {
                        items += lines[i].trim().substringAfter(". ").trim()
                        i += 1
                    }
                    blocks += MdBlock.Numbered(items)
                    continue
                }

                // A pipe table: the header line, then the row of dashes under it. Rendering it
                // as paragraphs leaves the pipes in the answer, which is what the person saw.
                else -> if (isTableStart(lines, i)) {
                    flush()
                    val header = cells(lines[i])
                    val body = mutableListOf<List<String>>()
                    var j = i + 2
                    while (j < lines.size && lines[j].contains('|') && lines[j].isNotBlank()) {
                        body += cells(lines[j])
                        j += 1
                    }
                    blocks += MdBlock.Table(header = header, rows = body)
                    i = j
                    continue
                } else {
                    if (paragraph.isNotEmpty()) paragraph.append('\n')
                    paragraph.append(trimmed)
                }
            }
            i += 1
        }
        flush()
        return blocks
    }

    /** A line with pipes, followed by the dashes-and-colons row that makes it a table. */
    private fun isTableStart(lines: List<String>, index: Int): Boolean {
        if (index + 1 >= lines.size) return false
        if (!lines[index].contains('|')) return false
        val next = lines[index + 1].trim()
        if (!next.contains('-') || !next.contains('|')) return false
        return next.split('|').all { part ->
            val cell = part.trim()
            cell.isEmpty() || cell.all { it == '-' || it == ':' }
        } && next.any { it == '-' }
    }

    /** The cells of one table row, without the empty edges a leading or trailing pipe makes. */
    fun cells(line: String): List<String> {
        val parts = line.trim().trim('|').split('|')
        return parts.map { it.trim() }
    }

    private fun isBullet(line: String): Boolean =
        line.startsWith("- ") || line.startsWith("* ") || line.startsWith("+ ")

    private fun isNumbered(line: String): Boolean {
        val marker = line.substringBefore(' ')
        if (!marker.endsWith(".")) return false
        val digits = marker.dropLast(1)
        return digits.isNotEmpty() && digits.all { it.isDigit() }
    }

    /** Inline formatting: **bold**, *italic*, `code`, [label](url). */
    @Composable
    fun inline(text: String, color: Color): AnnotatedString {
        val accent = MaterialTheme.colorScheme.primary
        return buildAnnotatedString {
            var i = 0
            while (i < text.length) {
                when {
                    text.startsWith("**", i) -> {
                        val end = text.indexOf("**", i + 2)
                        if (end > 0) {
                            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                                append(text.substring(i + 2, end))
                            }
                            i = end + 2
                        } else {
                            append(text[i]); i += 1
                        }
                    }

                    text[i] == '`' -> {
                        val end = text.indexOf('`', i + 1)
                        if (end > 0) {
                            withStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = accent)) {
                                append(text.substring(i + 1, end))
                            }
                            i = end + 1
                        } else {
                            append(text[i]); i += 1
                        }
                    }

                    text.startsWith("[", i) -> {
                        val labelEnd = text.indexOf("](", i)
                        val urlEnd = if (labelEnd > 0) text.indexOf(')', labelEnd) else -1
                        if (labelEnd > 0 && urlEnd > labelEnd) {
                            val label = text.substring(i + 1, labelEnd)
                            val url = text.substring(labelEnd + 2, urlEnd)
                            withStyle(SpanStyle(color = accent)) { append(label) }
                            if (url.isNotBlank() && url != label) append(" ($url)")
                            i = urlEnd + 1
                        } else {
                            append(text[i]); i += 1
                        }
                    }

                    text[i] == '*' -> {
                        val end = text.indexOf('*', i + 1)
                        if (end > i + 1) {
                            withStyle(SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) {
                                append(text.substring(i + 1, end))
                            }
                            i = end + 1
                        } else {
                            append(text[i]); i += 1
                        }
                    }

                    else -> {
                        append(text[i]); i += 1
                    }
                }
            }
        }
    }
}

/** Draws a markdown answer inside the chat transcript. */
@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onBackground,
    onSaveCode: ((language: String, code: String) -> Unit)? = null
) {
    val blocks = remember(text) { Markdown.parse(text) }
    val clipboard = LocalClipboardManager.current

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Paragraph -> Text(
                    text = Markdown.inline(block.text, color),
                    // The paragraph, not the screen, decides which way it reads. Without this the
                    // answer took the app's Arabic direction and reordered every Latin line it
                    // held: a number went to the end of its heading and a file name was cut at its
                    // hyphens. See BidiText.forText.
                    style = MaterialTheme.typography.bodyLarge.forText(block.text),
                    color = color
                )

                is MdBlock.Heading -> Text(
                    text = Markdown.inline(block.text, color),
                    style = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    }.forText(block.text),
                    fontWeight = FontWeight.SemiBold,
                    color = color
                )

                is MdBlock.Code -> Column(Modifier.fillMaxWidth()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 4.dp, top = 2.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                            ) {
                                Text(
                                    text = block.language.ifBlank { "كود" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                if (onSaveCode != null) {
                                    TextButton(onClick = { onSaveCode(block.language, block.code) }) {
                                        Text("حفظ كمخرج", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                TextButton(onClick = { clipboard.setText(AnnotatedString(block.code)) }) {
                                    Text("نسخ", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            // The screen is RTL, so a horizontally scrolling box starts at its
                            // right edge and the first characters of a code line sit off screen.
                            // Code reads left to right, so the scroll box does too.
                            androidx.compose.runtime.CompositionLocalProvider(
                                androidx.compose.ui.platform.LocalLayoutDirection provides
                                    androidx.compose.ui.unit.LayoutDirection.Ltr
                            ) {
                                Text(
                                    text = block.code,
                                    style = dev.musaed.app.ui.ltrStyle(MaterialTheme.typography.bodySmall),
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 12.dp)
                                        .padding(bottom = 12.dp)
                                )
                            }
                        }
                    }
                }

                is MdBlock.Bullets -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    block.items.forEach { item ->
                        Row {
                            Text("•", color = color, style = MaterialTheme.typography.bodyLarge)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = Markdown.inline(item, color),
                                style = MaterialTheme.typography.bodyLarge.forText(item),
                                color = color
                            )
                        }
                    }
                }

                is MdBlock.Numbered -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    block.items.forEachIndexed { index, item ->
                        // A Latin item reads left to right, so its number is on its left and the
                        // item keeps the order it was written in. An Arabic item keeps the row it
                        // has always had. The row is the same height either way, so a list of both
                        // kinds still lines up.
                        val row: @Composable () -> Unit = {
                            Row {
                                Text("${index + 1}.", color = color, style = MaterialTheme.typography.bodyLarge)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = Markdown.inline(item, color),
                                    style = MaterialTheme.typography.bodyLarge.forText(item),
                                    color = color
                                )
                            }
                        }
                        if (latinFirst(item)) {
                            androidx.compose.runtime.CompositionLocalProvider(
                                androidx.compose.ui.platform.LocalLayoutDirection provides
                                    androidx.compose.ui.unit.LayoutDirection.Ltr
                            ) { row() }
                        } else {
                            row()
                        }
                    }
                }

                is MdBlock.Quote -> Row(Modifier.fillMaxWidth()) {
                    Spacer(
                        Modifier
                            .width(3.dp)
                            .height(18.dp)
                            .background(MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp))
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = Markdown.inline(block.text, color),
                        style = MaterialTheme.typography.bodyMedium.forText(block.text),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                is MdBlock.Table -> MdTable(block = block, color = color)

                MdBlock.Rule -> Spacer(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant)
                )
            }
        }
    }
}

/**
 * A pipe table as a table.
 *
 * The columns keep their order from the answer and the whole grid scrolls sideways on a narrow
 * phone rather than wrapping a row into a paragraph. Each cell is drawn as its own text, so a
 * number, an Arabic phrase and an English word in the same row each keep their own direction.
 */
@Composable
private fun MdTable(block: MdBlock.Table, color: Color) {
    val columns = block.header.size
    val widths = remember(block) {
        (0 until columns).map { column ->
            val longest = (listOf(block.header) + block.rows)
                .mapNotNull { it.getOrNull(column) }
                .maxOfOrNull { it.length } ?: 0
            (longest.coerceIn(6, 24) * 8).dp
        }
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.platform.LocalLayoutDirection provides
                androidx.compose.ui.unit.LayoutDirection.Ltr
        ) {
            Column(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 6.dp)
            ) {
                TableRow(cells = block.header, widths = widths, header = true, color = color)
                block.rows.forEachIndexed { index, row ->
                    // A last row that says it is a total is drawn as one, which is how the
                    // answer means it.
                    val total = index == block.rows.lastIndex && row.firstOrNull()?.let {
                        it.contains("الإجمالي") || it.contains("المجموع") || it.equals("Total", true)
                    } == true
                    if (index % 2 == 1) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.5f))
                        ) {
                            row.forEachIndexed { column, cell ->
                                Cell(cell, widths.getOrElse(column) { widths.last() }, false, color)
                            }
                        }
                    } else {
                        TableRow(cells = row, widths = widths, header = total, color = color)
                    }
                }
            }
        }
    }
}

@Composable
private fun TableRow(cells: List<String>, widths: List<androidx.compose.ui.unit.Dp>, header: Boolean, color: Color) {
    Row(Modifier.fillMaxWidth()) {
        cells.forEachIndexed { column, cell ->
            Cell(cell, widths.getOrElse(column) { widths.last() }, header, color)
        }
    }
}

@Composable
private fun Cell(text: String, width: androidx.compose.ui.unit.Dp, header: Boolean, color: Color) {
    Text(
        text = if (header) Markdown.inline(text, color) else Markdown.inline(text, color),
        style = if (header) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
        fontWeight = if (header) FontWeight.SemiBold else null,
        color = if (header) MaterialTheme.colorScheme.onSurface else color,
        maxLines = 6,
        modifier = Modifier
            .width(width)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}
