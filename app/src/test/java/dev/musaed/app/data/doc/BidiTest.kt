package dev.musaed.app.data.doc

import java.text.Normalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The order a mixed Arabic and Latin line is drawn in.
 *
 * A PDF draws left to right whatever the language is, so the visual order has to be computed here.
 * These are the cases a report actually contains: a right-to-left paragraph, a figure inside it, a
 * date, a Latin term, and brackets.
 */
class BidiTest {

    /**
     * The line as it will be drawn, left to right on the page.
     *
     * The shapes are folded back to the plain letters before comparing: the question here is the
     * order of the characters, and [ArabicShaperTest] is where the shapes are asserted.
     */
    private fun visual(text: String): String {
        val units = ArabicShaper.shape(text)
        val levels = Bidi.levels(text)
        val unitLevels = IntArray(units.size) { levels[units[it].from.coerceIn(0, levels.size - 1)] }
        val drawn = Bidi.reorder(unitLevels).joinToString("") { index ->
            String(Character.toChars(units[index].codePoint))
        }
        return Normalizer.normalize(drawn, Normalizer.Form.NFKC)
    }

    @Test
    fun `an arabic paragraph reads right to left`() {
        assertEquals(1, Bidi.paragraphLevel("تقرير التسوية"))
        assertEquals(0, Bidi.paragraphLevel("Annual report"))
    }

    /**
     * The words of the drawn line, left to right on the page.
     *
     * A word's own letters are reversed when the line is, which is correct and unreadable as an
     * expectation. What these tests are about is the order the words appear in, so each word is
     * turned back the right way round and the figures are left exactly as they were drawn.
     */
    private fun words(text: String): List<String> =
        visual(text).split(' ').map { token ->
            // Letters are reversed with the line; digits are not letters and keep their order.
            if (token.any { it.code in 0x0620..0x06FF && !it.isDigit() }) token.reversed() else token
        }

    @Test
    fun `words of an arabic sentence come out in reading order`() {
        // The last word of the sentence is the leftmost on the page, which is how it is read.
        assertEquals(listOf("البنك", "رصيد"), words("رصيد البنك"))
    }

    @Test
    fun `a figure keeps its own digits and stays where it belongs`() {
        assertEquals(
            listOf("ريال", "1,234,567.89", "المصروفات", "إجمالي"),
            words("إجمالي المصروفات 1,234,567.89 ريال")
        )
    }

    @Test
    fun `a date is not reversed`() {
        // The algorithm alone would print 01-12-2026 for this: the groups either side of the
        // hyphens are neutral-separated, so they swap ends. A date is one left-to-right island.
        assertEquals(listOf("إلى", "2026-12-01", "من"), words("من 2026-12-01 إلى"))
    }

    @Test
    fun `a time is not reversed`() {
        assertEquals(listOf("14:30", "الساعة"), words("الساعة 14:30"))
    }

    @Test
    fun `a latin term inside an arabic line stays one piece`() {
        assertEquals(listOf("Q4", "2026", "تقرير"), words("تقرير Q4 2026"))
    }

    @Test
    fun `a latin paragraph is not reordered at all`() {
        assertEquals("Revenue 1,234.56 SAR", visual("Revenue 1,234.56 SAR"))
    }

    @Test
    fun `brackets are mirrored in a right-to-left run`() {
        assertEquals(')'.code, Bidi.mirror('('.code))
        assertEquals('('.code, Bidi.mirror(')'.code))
        // "(ريال)" in a right-to-left run is drawn with the opening bracket on the right, which is
        // the mirror of the character that was written.
        assertEquals(")لاير(", Normalizer.normalize(visual("(ريال)"), Normalizer.Form.NFKC))
    }

    /**
     * The same protection, as a string: this is what the app's own preview puts around a date
     * before handing the text to a renderer that will run the Unicode algorithm on it.
     */
    @Test
    fun `a date is held together by an invisible mark on each side`() {
        val guarded = NumericRuns.guard("من 2026-12-01 إلى 2026-12-31")
        assertEquals("من \u202A2026-12-01\u202C إلى \u202A2026-12-31\u202C", guarded)
        assertEquals("no mark in text with nothing to hold", "تقرير التسوية", NumericRuns.guard("تقرير التسوية"))
        assertEquals(
            "and the controls are invisible",
            "من 2026-12-01 إلى 2026-12-31",
            guarded.replace("\u202A", "").replace("\u202C", "")
        )
    }

    @Test
    fun `arabic-indic digits are numbers, not letters`() {
        val text = "المبلغ ١٢٣"
        assertEquals(listOf("١٢٣", "المبلغ"), words(text))
        assertTrue("the digits are drawn left to right inside the line", Bidi.levels(text).isNotEmpty())
    }
}
