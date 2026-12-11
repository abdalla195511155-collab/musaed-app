package dev.musaed.app

import dev.musaed.app.data.ArabicDate
import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class ArabicDateTest {

    private fun millis(year: Int, month: Int, day: Int): Long {
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("Asia/Riyadh"))
        calendar.clear()
        calendar.set(year, month - 1, day, 12, 0, 0)
        return calendar.timeInMillis
    }

    @Test
    fun printsWesternDigitsWithAnArabicMonth() {
        assertEquals(
            "11 ديسمبر 2026",
            ArabicDate.dayMonthYear(millis(2026, 12, 11), TimeZone.getTimeZone("Asia/Riyadh"))
        )
    }

    @Test
    fun singleDigitDayHasNoLeadingZero() {
        assertEquals(
            "1 مارس 2027",
            ArabicDate.dayMonthYear(millis(2027, 3, 1), TimeZone.getTimeZone("Asia/Riyadh"))
        )
    }
}
