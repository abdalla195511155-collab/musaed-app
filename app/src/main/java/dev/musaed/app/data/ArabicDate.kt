package dev.musaed.app.data

import java.util.Calendar

/**
 * Dates in Arabic with the digits everyone actually reads in the app.
 *
 * SimpleDateFormat with an Arabic locale prints Arabic-Indic digits (١١ ديسمبر ٢٠٢٦) while the
 * rest of the app shows 1.4.0 and 76, so the two disagreed inside one card.
 */
object ArabicDate {

    private val months = listOf(
        "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
        "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"
    )

    fun dayMonthYear(millis: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
        val calendar = Calendar.getInstance(zone).apply { timeInMillis = millis }
        val day = calendar.get(Calendar.DAY_OF_MONTH)
        val month = months[calendar.get(Calendar.MONTH)]
        return "$day $month ${calendar.get(Calendar.YEAR)}"
    }
}
