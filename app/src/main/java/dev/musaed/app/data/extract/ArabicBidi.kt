package dev.musaed.app.data.extract

/**
 * Right-to-left reordering for text pulled out of a PDF.
 *
 * A PDF does not store reading order. It stores glyphs at coordinates, and for Arabic (and Hebrew)
 * the glyphs come out in the order they are painted, which is right to left: the visual order. A
 * naive extractor therefore returns "عورشملا ريرقت" where the document says "تقرير المشروع".
 *
 * Reordering happens on the decoded runs rather than on single characters, so a ligature that maps
 * to more than one character (lam-alef) keeps its internal order. Digits and Latin words keep
 * theirs, and only their position moves.
 *
 * Which direction a document was written in is not something the file states, so the decision is
 * made from the text itself: in Arabic, "ة" and "ى" can end a word but never start one. Whichever
 * ordering puts them at word ends is the logical one, and that ordering is used. This is stable for
 * the same input, so extraction stays deterministic.
 */
internal object ArabicBidi {

    private val RTL_RANGES = listOf(
        0x0590..0x05FF, // Hebrew
        0x0600..0x06FF, // Arabic
        0x0700..0x074F, // Syriac
        0x0750..0x077F, // Arabic Supplement
        0x08A0..0x08FF, // Arabic Extended-A
        0xFB1D..0xFDFF, // Hebrew and Arabic presentation forms
        0xFE70..0xFEFF  // Arabic presentation forms-B
    )

    fun isRtl(c: Char): Boolean = RTL_RANGES.any { c.code in it }

    fun containsRtl(text: String): Boolean = text.any { isRtl(it) }

    private fun isNeutral(c: Char): Boolean =
        c.isWhitespace() || c in ".,:;!?()[]{}<>\"'`/\\|+-=*&^%$#@~_،؛؟«»…"

    private fun isStrong(c: Char): Boolean = !isNeutral(c) && !c.isDigit()

    /**
     * Reorders one line of decoded runs into reading order.
     *
     * Runs of right-to-left text are reversed among themselves; a right-to-left line also has its
     * runs laid out from the right, so the run order is reversed as well.
     */
    fun reorder(chunks: List<String>): String {
        if (chunks.isEmpty()) return ""
        if (chunks.none { containsRtl(it) }) return chunks.joinToString("")

        val directions = chunks.map { direction(it) }
        var rtlCount = 0
        var ltrCount = 0
        chunks.forEach { chunk ->
            chunk.forEach { c ->
                if (isStrong(c)) {
                    if (isRtl(c)) rtlCount++ else ltrCount++
                }
            }
        }
        val paragraphRtl = rtlCount > ltrCount

        val runs = ArrayList<MutableList<String>>()
        val runDirections = ArrayList<Int>()
        chunks.forEachIndexed { index, chunk ->
            val dir = directions[index]
            if (runs.isNotEmpty() && runDirections.last() == dir) {
                runs.last().add(chunk)
            } else {
                runs.add(mutableListOf(chunk))
                runDirections.add(dir)
            }
        }

        val orderedRuns = if (paragraphRtl) runs.indices.reversed().toList() else runs.indices.toList()
        val out = StringBuilder()
        orderedRuns.forEach { runIndex ->
            val run = runs[runIndex]
            val isRtlRun = runDirections[runIndex] == RTL
            if (isRtlRun) {
                for (chunkIndex in run.indices.reversed()) out.append(run[chunkIndex])
            } else {
                run.forEach { out.append(it) }
            }
        }
        return out.toString()
    }

    /**
     * A measure of whether Arabic text is in reading order, used to choose between the order the
     * file paints in and the reordered version.
     *
     * Two things give it away, and neither depends on the document's meaning:
     *  - the definite article. In reading order a word begins with "ال"; in painting order the same
     *    word ends with "لا", because its letters are laid out right to left.
     *  - "ة" and "ى" can end an Arabic word but never start one.
     *
     * Whichever order scores higher is the one kept. A tie means there was no evidence either way.
     */
    fun readingOrderScore(text: String): Int {
        var score = 0
        text.split(Regex("[\\s\\u0000-\\u0020]+")).forEach { word ->
            val trimmed = word.trim { !it.isLetter() && !isRtl(it) }
            if (trimmed.length < 2) return@forEach
            if (trimmed.startsWith("\u0627\u0644")) score += 2
            if (trimmed.endsWith("\u0644\u0627")) score -= 2
            if (trimmed.last() == '\u0629' || trimmed.last() == '\u0649') score++
            if (trimmed.first() == '\u0629' || trimmed.first() == '\u0649') score--
        }
        return score
    }

    private const val RTL = 1
    private const val LTR = 2
    private const val NEUTRAL = 0

    private fun direction(chunk: String): Int {
        var sawStrong = false
        var sawLtr = false
        for (c in chunk) {
            if (isRtl(c)) return RTL
            if (isStrong(c) && !isNeutral(c)) {
                sawStrong = true
                sawLtr = true
            }
        }
        return if (sawStrong && sawLtr) LTR else NEUTRAL
    }
}
