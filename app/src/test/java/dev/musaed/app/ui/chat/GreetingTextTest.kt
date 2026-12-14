package dev.musaed.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/** The empty chat's greeting, by the hour the phone says it is. */
class GreetingTextTest {

    @Test
    fun theMorningSaysGoodMorning() {
        assertEquals("صباح الخير", GreetingText.forHour(4))
        assertEquals("صباح الخير", GreetingText.forHour(8))
        assertEquals("صباح الخير", GreetingText.forHour(11))
    }

    @Test
    fun theRestOfTheDaySaysGoodEvening() {
        assertEquals("مساء الخير", GreetingText.forHour(12))
        assertEquals("مساء الخير", GreetingText.forHour(19))
        assertEquals("مساء الخير", GreetingText.forHour(23))
        assertEquals("مساء الخير", GreetingText.forHour(3))
    }

    /** An hour outside 0..23 - a clock read wrongly somewhere - still gets an answer, not a crash. */
    @Test
    fun anHourOutsideTheClockIsWrapped() {
        assertEquals("صباح الخير", GreetingText.forHour(28))
        assertEquals("مساء الخير", GreetingText.forHour(-1))
        assertEquals("مساء الخير", GreetingText.forHour(24))
    }
}
