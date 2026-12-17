package dev.musaed.app.ui

/**
 * An Arabic sentence with an English clause inside it.
 *
 * The bidi algorithm reads one paragraph as one directional context. When a Latin clause ends in a
 * neutral character - a colon, a full stop - and the line breaks there, that neutral takes the
 * paragraph's direction and starts the next line: «تم reconciliation successful. workbook
 * generated with 4 sheets:» was drawn with the colon in front of «4 sheets», on a line of its own.
 * Isolating each Latin run (U+2066 … U+2069) gives it its own direction, which keeps its
 * punctuation at its own end.
 *
 * Drawing only: the isolate goes in when a paragraph is laid out and never reaches the stored
 * message or the request, which is the same rule the composer's command run follows.
 */
object MixedBidi {
    /** Left-to-right isolate: everything up to [PDI] is laid out as its own left-to-right run. */
    const val LRI = "\u2066"

    /** Pop directional isolate: ends the run [LRI] started. */
    const val PDI = "\u2069"

    private val ARABIC = Regex("[\u0600-\u06FF]")

    /**
     * A run of Latin letters, digits, spaces and the punctuation that sits inside a sentence. It
     * starts and ends on a letter or a digit and may carry the sentence's closing punctuation, so
     * a colon at the end of an English clause travels with the clause instead of being left to the
     * paragraph's direction.
     */
    private val LATIN_RUN = Regex(
        """[A-Za-z0-9](?:[A-Za-z0-9 .,:;'’()/&%$#@!?+\-=_"\[\]<>|\\]*[A-Za-z0-9])?[.,:;!?)\]]{0,3}"""
    )

    private fun isArabic(ch: Char): Boolean = ARABIC.matches(ch.toString())

    /** True when the paragraph starts in Arabic and carries a Latin word somewhere inside it. */
    fun needsIsolation(text: String): Boolean {
        if (text.isEmpty()) return false
        val firstStrong = text.firstOrNull { it.isLetter() } ?: return false
        if (!isArabic(firstStrong)) return false
        return text.any { it.isLetter() && it.code < 0x0590 }
    }

    /** [text] with each Latin run isolated, or exactly [text] when there is nothing to isolate. */
    fun isolate(text: String): String {
        if (!needsIsolation(text)) return text
        return LATIN_RUN.replace(text) { match ->
            val run = match.value
            if (run.any { it.isLetter() && it.code < 0x0590 }) "$LRI$run$PDI" else run
        }
    }
}
