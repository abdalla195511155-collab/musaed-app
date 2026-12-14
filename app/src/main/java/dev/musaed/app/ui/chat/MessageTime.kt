package dev.musaed.app.ui.chat

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * The time on an answer, in the smallest unit that is still true.
 *
 * "الآن" for something written in the last minute, minutes for the last hour, the clock for
 * anything from today, and the date before that. Pure, so the wording is testable without a clock,
 * and the hour is passed in rather than read inside, so a test does not depend on when it runs.
 */
object MessageTime {

    fun label(createdAt: Long, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
        if (createdAt <= 0L) return ""
        val delta = (now - createdAt).coerceAtLeast(0L)
        if (delta < 60_000L) return "الآن"
        if (delta < 60L * 60_000L) {
            val minutes = (delta / 60_000L).toInt()
            return when (minutes) {
                1 -> "قبل دقيقة"
                2 -> "قبل دقيقتين"
                in 3..10 -> "قبل $minutes دقايق"
                else -> "قبل $minutes دقيقة"
            }
        }
        val written = Calendar.getInstance(zone).apply { timeInMillis = createdAt }
        val today = Calendar.getInstance(zone).apply { timeInMillis = now }
        val sameDay = written.get(Calendar.YEAR) == today.get(Calendar.YEAR) &&
            written.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
        return if (sameDay) {
            String.format(
                Locale.US,
                "%02d:%02d",
                written.get(Calendar.HOUR_OF_DAY),
                written.get(Calendar.MINUTE)
            )
        } else {
            String.format(
                Locale.US,
                "%02d/%02d",
                written.get(Calendar.DAY_OF_MONTH),
                written.get(Calendar.MONTH) + 1
            )
        }
    }
}
