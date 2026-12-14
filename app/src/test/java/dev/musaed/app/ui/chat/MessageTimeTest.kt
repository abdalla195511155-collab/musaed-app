package dev.musaed.app.ui.chat

import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

/** The time on an answer, in the smallest unit that is still true. */
class MessageTimeTest {

    private val zone = TimeZone.getTimeZone("Asia/Riyadh")
    private val now = 1_767_000_000_000L // a fixed instant, so the test does not depend on today

    @Test
    fun aMessageFromTheLastMinuteSaysNow() {
        assertEquals("الآن", MessageTime.label(now - 5_000L, now, zone))
        assertEquals("الآن", MessageTime.label(now, now, zone))
    }

    @Test
    fun theLastHourIsCountedInMinutes() {
        assertEquals("قبل دقيقة", MessageTime.label(now - 60_000L, now, zone))
        assertEquals("قبل دقيقتين", MessageTime.label(now - 2 * 60_000L, now, zone))
        assertEquals("قبل 5 دقايق", MessageTime.label(now - 5 * 60_000L, now, zone))
        assertEquals("قبل 40 دقيقة", MessageTime.label(now - 40 * 60_000L, now, zone))
    }

    @Test
    fun anOlderMessageFromTodayShowsTheClock() {
        val label = MessageTime.label(now - 5 * 60 * 60_000L, now, zone)
        assertEquals(5, label.length)
        assertEquals(':', label[2])
    }

    @Test
    fun aMessageFromAnotherDayShowsTheDate() {
        val label = MessageTime.label(now - 3 * 24 * 60 * 60_000L, now, zone)
        assertEquals(5, label.length)
        assertEquals('/', label[2])
    }

    @Test
    fun aMessageWithNoTimeSaysNothing() {
        assertEquals("", MessageTime.label(0L, now, zone))
    }
}
