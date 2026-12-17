package dev.musaed.app.data.doc

/**
 * The parts of a sentence that must read left to right even when the sentence does not.
 *
 * The Unicode algorithm has one answer for `2026-12-01` inside an Arabic paragraph and it is not
 * the one a person wrote: the digits of each group stay left to right, but the hyphens between them
 * are neutral, so the groups swap ends and the date comes out `01-12-2026`. Every word processor
 * does the same thing, which is why an author who cares wraps the date in a direction mark.
 *
 * A report is not the place to make its author do that. These ranges are found first, and both
 * writers keep them as one left-to-right island: the PDF gives them a single even level so the
 * reordering cannot split them, and the Word writer marks them as a run of their own.
 */
internal object NumericRuns {

    private val PATTERNS = listOf(
        // A date: 2026-12-01, 01/12/2026, 2026.12.01.
        Regex("""\d{1,4}[-/.]\d{1,2}[-/.]\d{2,4}"""),
        // A time: 12:30, 09:15:42.
        Regex("""\d{1,2}:\d{2}(?::\d{2})?"""),
        // A figure with thousands separators: 1,234,567.89.
        Regex("""\d{1,3}(?:,\d{3})+(?:\.\d+)?"""),
        // A range: 2026-12-01 to 2026-12-31 is two dates, and each is found above.
        Regex("""\d{4}[-/.]\d{1,2}""")
    )

    /**
     * The same text with a left-to-right mark on each side of every run.
     *
     * For a string that is about to be drawn by something that will run the Unicode algorithm on
     * it and nothing else - a Word document, a Compose text - this is what keeps a date in one
     * piece. The marks are invisible and they are not part of the text's meaning; they are the two
     * strong stops the reordering cannot cross.
     */
    fun guard(text: String): String {
        val ranges = ranges(text)
        if (ranges.isEmpty()) return text
        val out = StringBuilder(text.length + ranges.size * 2)
        var index = 0
        for (range in ranges) {
            out.append(text, index, range.first)
            out.append(LEFT_TO_RIGHT_EMBEDDING).append(text, range.first, range.last + 1)
                .append(POP_DIRECTIONAL_FORMATTING)
            index = range.last + 1
        }
        out.append(text, index, text.length)
        return out.toString()
    }

    /**
     * U+202A and U+202C: the embedding controls, not the marks.
     *
     * A pair of left-to-right marks is the lighter way to say the same thing, and it is enough for
     * a word processor. A text view that lays the paragraph out itself can still decide otherwise,
     * so the preview is given the stronger instruction: an explicit embedding, which every
     * implementation of the algorithm honours.
     */
    private const val LEFT_TO_RIGHT_EMBEDDING = '\u202A'
    private const val POP_DIRECTIONAL_FORMATTING = '\u202C'

    /** The ranges of [text] that read left to right, in order, without overlapping. */
    fun ranges(text: String): List<IntRange> {
        val found = ArrayList<IntRange>()
        for (pattern in PATTERNS) {
            for (match in pattern.findAll(text)) {
                val range = match.range
                if (found.none { it.first <= range.last && range.first <= it.last }) found += range
            }
        }
        return found.sortedBy { it.first }
    }
}
