package dev.musaed.app.data.doc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The letters of an Arabic word, in the shapes they are actually drawn in.
 *
 * This is the difference between a PDF a reader can read and one that prints every letter of every
 * word on its own: a PDF draws glyphs, so the form of each letter has to be chosen before the file
 * is written. The expectations here are Unicode's Arabic Presentation Forms-B, which is what the
 * embedded font has glyphs for.
 */
class ArabicShaperTest {

    private fun shaped(text: String): String =
        ArabicShaper.shape(text).joinToString("") { String(Character.toChars(it.codePoint)) }

    private fun codes(text: String): List<String> =
        ArabicShaper.shape(text).map { Integer.toHexString(it.codePoint).uppercase() }

    @Test
    fun `a word joins its letters instead of printing them apart`() {
        // س initial, then lam-alef as the one glyph it is, then م on its own: "سلام".
        assertEquals(listOf("FEB3", "FEFC", "FEE1"), codes("سلام"))
    }

    @Test
    fun `lam followed by an alef is one glyph`() {
        assertEquals(listOf("FEFB"), codes("لا"))
        assertEquals("the ligature covers both characters", 2, ArabicShaper.shape("لا").single().to - ArabicShaper.shape("لا").single().from)
    }

    @Test
    fun `a ligature at the end of a word takes its final form`() {
        // "سلام" - the lam-alef at the end of the join, so final.
        assertEquals("FEFC", codes("سلام")[1])
    }

    @Test
    fun `letters that do not join stay on their own`() {
        // ا is right-joining: it takes the final form after a joining letter and never joins forward.
        assertEquals(listOf("FE8D", "FEDF", "FEE0", "FEEA"), codes("الله"))
    }

    @Test
    fun `latin and digits are left exactly as they were`() {
        val text = "SAR 2026"
        assertEquals(text, shaped(text))
        assertTrue("nothing in it to shape", !ArabicShaper.hasArabic(text))
    }

    @Test
    fun `tatweel joins on both sides and is drawn as itself`() {
        assertEquals(listOf("FE91", "640", "FE90"), codes("بـب"))
    }

    @Test
    fun `a vowel mark never breaks a join`() {
        // ب + fatha + ب: the mark is transparent, so the two letters still join.
        assertEquals(listOf("FE91", "64E", "FE90"), codes("بَب"))
    }

    @Test
    fun `an arabic-indic digit is not a letter`() {
        assertEquals(listOf("660", "661", "662"), codes("٠١٢"))
    }
}
