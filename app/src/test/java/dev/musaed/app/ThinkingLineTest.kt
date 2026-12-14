package dev.musaed.app

import dev.musaed.app.ui.chat.thinkingLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one line a settled turn shows.
 *
 * Arabic counts its seconds in three shapes, and the panel is read by a person, not parsed: a line
 * that says «1 ثوان» or «11 ثوان» reads like a machine wrote it. These are the shapes the design
 * uses, checked here so a later edit cannot quietly flatten them to one.
 */
class ThinkingLineTest {

    @Test
    fun oneSecondIsSingular() {
        assertEquals("تم التفكير في ثانية واحدة", thinkingLine(1))
    }

    @Test
    fun twoSecondsIsTheDual() {
        assertEquals("تم التفكير في ثانيتين", thinkingLine(2))
    }

    @Test
    fun threeToTenTakeThePlural() {
        assertEquals("تم التفكير في 3 ثوان", thinkingLine(3))
        assertEquals("تم التفكير في 9 ثوان", thinkingLine(9))
        assertEquals("تم التفكير في 10 ثوان", thinkingLine(10))
    }

    @Test
    fun elevenAndUpTakeTheSingularAccusative() {
        assertEquals("تم التفكير في 11 ثانية", thinkingLine(11))
        assertEquals("تم التفكير في 90 ثانية", thinkingLine(90))
    }

    @Test
    fun noMeasuredTimeStillSaysSomething() {
        assertEquals("تم التفكير", thinkingLine(0))
    }

    @Test
    fun theLineNeverComesBackEmpty() {
        // The failure is carried by the block under the line, never by softening the line, but the
        // line itself is always something a person can read.
        assertTrue(thinkingLine(9).isNotBlank())
        assertTrue(thinkingLine(0).isNotBlank())
    }
}
