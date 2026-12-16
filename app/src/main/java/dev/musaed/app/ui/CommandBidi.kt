package dev.musaed.app.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

/**
 * A command is Latin text typed into a line that is otherwise Arabic: `/brainstorm ربحية الربع`.
 *
 * The bidi algorithm gives a neutral character the direction of what surrounds it, and a slash at
 * the start of an Arabic paragraph takes the paragraph's: the slash is moved to the far end of the
 * run and the row reads «brainstorm/ ربحية الربع». Wrapping the Latin run in a left-to-right
 * isolate (U+2066 … U+2069) makes it one unit with its own direction, so the slash stays where it
 * was typed and the name reads left to right inside the Arabic line.
 *
 * The isolate is for drawing and nothing else. It goes in at the moment a line is shown and never
 * into the message, the request or anything stored: what the model is sent keeps the plain token,
 * which is what [isolate] being a display call and not a data one is there to guarantee.
 */
object CommandBidi {

    /** Left-to-right isolate: everything up to [PDI] is laid out as its own left-to-right run. */
    const val LRI = '\u2066'

    /** Pop directional isolate: ends the run [LRI] started. */
    const val PDI = '\u2069'

    /**
     * How much of [line] is the Latin run at its start, or 0 when there is nothing to isolate.
     *
     * The run is the command name together with any Latin hint after it (`/discover-brand <topic>`),
     * and it stops at the first Arabic letter, so an Arabic argument is never swallowed into it. A
     * line that does not start with a slash is not a command and is left alone.
     */
    fun runEnd(line: String): Int {
        if (!line.startsWith('/')) return 0
        if (line.startsWith(LRI)) return 0
        var end = 0
        while (end < line.length && !isArabic(line[end])) end++
        // A space at the end of the run belongs between the two, not inside the isolate.
        while (end > 0 && line[end - 1] == ' ') end--
        return end
    }

    /** [line] with its leading command run isolated for drawing. Anything else comes back as it is. */
    fun isolate(line: String): String {
        val end = runEnd(line)
        if (end == 0) return line
        return buildString(line.length + 2) {
            append(LRI)
            append(line, 0, end)
            append(PDI)
            append(line, end, line.length)
        }
    }

    /**
     * Where a cursor at [offset] in the typed line sits once [isolate] has added its two characters,
     * so a field can draw the isolated line without changing the value the person is editing.
     */
    fun displayOffset(offset: Int, runEnd: Int): Int = when {
        runEnd == 0 -> offset
        offset <= 0 -> 1
        offset < runEnd -> offset + 1
        else -> offset + 2
    }

    /** The way back, for a tap or an arrow key landing on a drawn character. */
    fun originalOffset(offset: Int, runEnd: Int): Int = when {
        runEnd == 0 -> offset
        offset <= 1 -> 0
        offset <= runEnd + 1 -> offset - 1
        else -> offset - 2
    }

    private fun isArabic(c: Char): Boolean = when (c.code) {
        in 0x0600..0x06FF, in 0x0750..0x077F, in 0x08A0..0x08FF,
        in 0xFB50..0xFDFF, in 0xFE70..0xFEFF -> true

        else -> false
    }
}

/**
 * The composer's own field, drawn with the command isolated and its value left exactly as typed.
 *
 * Only the leading command run is touched, so every ordinary message draws through the identity
 * mapping, and the two characters added for the screen are mapped around in both directions: the
 * cursor stays where the person put it and what [ChatHomeScreen] sends keeps the plain token.
 */
object CommandTokenIsolation : VisualTransformation {

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val end = CommandBidi.runEnd(raw)
        if (end == 0) return TransformedText(text, OffsetMapping.Identity)
        // Inserted through a builder rather than rebuilt from a plain string: an input method's
        // composing region is a span on this text, and dropping it takes the underline out from
        // under the word being typed.
        val builder = AnnotatedString.Builder(text)
        builder.insert(0, CommandBidi.LRI.toString())
        builder.insert(end + 1, CommandBidi.PDI.toString())
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int =
                CommandBidi.displayOffset(offset, end).coerceIn(0, raw.length + 2)

            override fun transformedToOriginal(offset: Int): Int =
                CommandBidi.originalOffset(offset, end).coerceIn(0, raw.length)
        }
        return TransformedText(builder.toAnnotatedString(), mapping)
    }
}
