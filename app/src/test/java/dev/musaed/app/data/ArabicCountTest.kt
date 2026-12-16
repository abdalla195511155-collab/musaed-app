package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Arabic counts its nouns by number, not by adding an "s".
 *
 * «1 خطوات» was on screen in the first screenshot the owner saw. Each form below is the one the
 * language uses for that number.
 */
class ArabicCountTest {

    @Test
    fun `steps take the form their number asks for`() {
        assertEquals("0 خطوات", ArabicCount.steps(0))
        assertEquals("خطوة واحدة", ArabicCount.steps(1))
        assertEquals("خطوتان", ArabicCount.steps(2))
        assertEquals("3 خطوات", ArabicCount.steps(3))
        assertEquals("10 خطوات", ArabicCount.steps(10))
        assertEquals("11 خطوة", ArabicCount.steps(11))
        assertEquals("21 خطوة", ArabicCount.steps(21))
        // 22 is one of the compound numbers: the noun after it is the singular accusative, the
        // same shape as 11, not the dual that belongs to exactly two.
        assertEquals("22 خطوة", ArabicCount.steps(22))
        assertEquals("100 خطوة", ArabicCount.steps(100))
        assertEquals("101 خطوة", ArabicCount.steps(101))
    }

    @Test
    fun `tokens take the same shapes`() {
        assertEquals("0 توكن", ArabicCount.tokens(0))
        assertEquals("توكن واحد", ArabicCount.tokens(1))
        assertEquals("توكنان", ArabicCount.tokens(2))
        assertEquals("5 توكنات", ArabicCount.tokens(5))
        assertEquals("1152 توكن", ArabicCount.tokens(1152))
    }
}
