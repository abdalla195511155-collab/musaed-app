package dev.musaed.app.data.scale

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What a cell means, and the two parsers that decide it.
 *
 * Numbers and dates are parsed once, here, so a column's inferred type, a filter's comparison and a
 * written cell all agree. The parsing is deliberately wider than ISO: bank statements in this
 * market print `1,234.50`, `(1,234.50)` for a debit, `1.234,50` from a European core banking
 * export, and dates as `05/03/2026`, `2026-03-05` or `05 مارس 2026`. A cell that cannot be parsed
 * is text, and a column is only a number column when every non-empty cell in it parses.
 */
enum class ColumnType { INT, DECIMAL, DATE, TEXT, EMPTY }

object Values {

    private val ARABIC_INDIC = charArrayOf(
        '\u0660', '\u0661', '\u0662', '\u0663', '\u0664', '\u0665', '\u0666', '\u0667', '\u0668', '\u0669'
    )
    private val EXTENDED_ARABIC_INDIC = charArrayOf(
        '\u06F0', '\u06F1', '\u06F2', '\u06F3', '\u06F4', '\u06F5', '\u06F6', '\u06F7', '\u06F8', '\u06F9'
    )

    /** Latin digits for the Arabic-Indic ones a Saudi or Egyptian statement may print. */
    fun latinDigits(text: String): String {
        if (text.none { it in ARABIC_INDIC || it in EXTENDED_ARABIC_INDIC }) return text
        val out = StringBuilder(text.length)
        for (ch in text) {
            val index = ARABIC_INDIC.indexOf(ch)
            val extended = EXTENDED_ARABIC_INDIC.indexOf(ch)
            when {
                index >= 0 -> out.append(('0' + index))
                extended >= 0 -> out.append(('0' + extended))
                ch == '\u066B' -> out.append('.')
                ch == '\u066C' -> out.append(',')
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    /**
     * A number, or null. Handles thousands separators, a currency code or symbol on either side,
     * a trailing minus, and parentheses for a negative: the four ways a ledger prints a debit.
     */
    fun number(raw: String?): BigDecimal? {
        if (raw == null) return null
        var text = latinDigits(raw).trim()
        if (text.isEmpty()) return null
        var negative = false
        if (text.startsWith("(") && text.endsWith(")")) {
            negative = true
            text = text.substring(1, text.length - 1).trim()
        }
        if (text.endsWith("-")) {
            negative = true
            text = text.dropLast(1).trim()
        }
        if (text.startsWith("-")) {
            negative = true
            text = text.substring(1).trim()
        } else if (text.startsWith("+")) {
            text = text.substring(1).trim()
        }
        // Currency codes and symbols sit on either side of the digits; strip anything not numeric.
        val cleaned = StringBuilder(text.length)
        var separators = 0
        var digits = 0
        for (ch in text) {
            when {
                ch.isDigit() -> {
                    cleaned.append(ch)
                    digits++
                }
                ch == '.' || ch == ',' || ch == '\u00A0' || ch == ' ' || ch == '\'' -> {
                    cleaned.append(ch)
                    if (ch == '.' || ch == ',') separators++
                }
                ch.isLetter() || ch == '\u0631' || ch == '\u062C' || ch == '\u0645' || ch == '$' ||
                    ch == '\u20AC' || ch == '\u00A3' || ch == '\u00A5' || ch == '\u066B' -> Unit
                else -> return null
            }
        }
        if (digits == 0) return null
        if (separators == 0 && cleaned.length == digits) {
            val value = cleaned.toString().toBigDecimalOrNull() ?: return null
            return if (negative) value.negate() else value
        }
        val resolved = resolveSeparators(cleaned.toString(), separators) ?: return null
        val value = resolved.toBigDecimalOrNull() ?: return null
        return if (negative) value.negate() else value
    }

    /**
     * Decides whether `,` and `.` are group separators or a decimal point.
     *
     * The rule that covers real exports: the last separator is a decimal point when it has one or
     * two digits after it and either it is the only separator or the other kind appears before it.
     * `1,234` and `1.234` with three trailing digits are thousands; `1.234,56` and `1,234.56` are
     * decimals.
     */
    private fun resolveSeparators(text: String, separators: Int): String? {
        val lastDot = text.lastIndexOf('.')
        val lastComma = text.lastIndexOf(',')
        val decimalAt = when {
            lastDot >= 0 && lastComma >= 0 -> maxOf(lastDot, lastComma)
            lastDot >= 0 -> if (trailingDigits(text, lastDot) in 1..2) lastDot else -1
            lastComma >= 0 -> if (trailingDigits(text, lastComma) in 1..2) lastComma else -1
            else -> -1
        }
        val out = StringBuilder(text.length)
        for ((index, ch) in text.withIndex()) {
            when {
                index == decimalAt -> out.append('.')
                ch == '.' || ch == ',' || ch == ' ' || ch == '\u00A0' || ch == '\'' -> Unit
                else -> out.append(ch)
            }
        }
        if (out.isEmpty()) return null
        if (out.count { it == '.' } > 1) return null
        return out.toString()
    }

    private fun trailingDigits(text: String, at: Int): Int {
        var count = 0
        for (index in at + 1 until text.length) {
            if (text[index].isDigit()) count++ else return -1
        }
        return count
    }

    private val MONTHS: Map<String, Int> = buildMap {
        listOf(
            "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
            "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12
        ).forEach { (name, month) -> put(name, month) }
        listOf(
            "يناير" to 1, "فبراير" to 2, "مارس" to 3, "أبريل" to 4, "ابريل" to 4, "مايو" to 5,
            "يونيو" to 6, "يونيه" to 6, "يوليو" to 7, "يوليه" to 7, "أغسطس" to 8, "اغسطس" to 8,
            "سبتمبر" to 9, "أكتوبر" to 10, "اكتوبر" to 10, "نوفمبر" to 11, "ديسمبر" to 12
        ).forEach { (name, month) -> put(name, month) }
    }

    /**
     * A date, or null. Day-first is the default because that is what `05/03/2026` means in every
     * document this app is pointed at; a value whose first part cannot be a day falls back to
     * month-first, and a four-digit leading part is ISO.
     */
    fun date(raw: String?): LocalDate? {
        if (raw == null) return null
        val text = latinDigits(raw).trim()
        if (text.isEmpty()) return null
        if (text.length < 6 || text.length > 32) return null
        isoDate(text)?.let { return it }
        val parts = text.split(Regex("[/.\\-\\s]+")).filter { it.isNotBlank() }
        if (parts.size == 3) {
            val first = parts[0]
            val second = parts[1]
            val third = parts[2]
            if (first.length == 4) {
                val year = first.toIntOrNull() ?: return null
                val month = monthOf(second) ?: return null
                val day = third.toIntOrNull() ?: return null
                return safe(year, month, day)
            }
            val day = first.toIntOrNull()
            val month = monthOf(second)
            val year = yearOf(third)
            if (day != null && month != null && year != null) {
                // Day-first, unless the second field cannot be a month and the first can.
                if (day in 1..31 && month in 1..12) return safe(year, month, day)
            }
            val monthFirst = first.toIntOrNull() ?: return null
            val daySecond = second.toIntOrNull() ?: return null
            val yearLast = yearOf(third) ?: return null
            if (monthFirst in 1..12 && daySecond in 1..31) return safe(yearLast, monthFirst, daySecond)
        }
        return null
    }

    private fun isoDate(text: String): LocalDate? {
        if (text.length < 8 || text[4] != '-') return null
        return runCatching { LocalDate.parse(text, DateTimeFormatter.ISO_LOCAL_DATE) }.getOrNull()
    }

    private fun monthOf(part: String): Int? {
        part.toIntOrNull()?.let { return if (it in 1..12) it else null }
        val key = part.lowercase(Locale.ROOT).trim('.')
        MONTHS[key]?.let { return it }
        if (key.length >= 3) MONTHS[key.substring(0, 3)]?.let { return it }
        return null
    }

    private fun yearOf(part: String): Int? {
        val value = part.toIntOrNull() ?: return null
        return when {
            value in 1900..2999 -> value
            value in 0..99 -> if (value < 70) 2000 + value else 1900 + value
            else -> null
        }
    }

    private fun safe(year: Int, month: Int, day: Int): LocalDate? =
        runCatching { LocalDate.of(year, month, day) }.getOrNull()

    /**
     * Whether a number was written with a fractional part. `100.00` is a money column even though
     * its value is whole: the scale is part of what the column is, and a sum of it is money.
     */
    fun looksFractional(raw: String): Boolean {
        val text = latinDigits(raw).trim()
        val match = Regex(".*[.,](\\d{1,2})$").find(text) ?: return false
        return match.groupValues[1].isNotEmpty()
    }

    /** The type one column's values agree on, from a sample of every non-empty value. */
    fun typeOf(column: Sequence<String>): ColumnType {
        var sawValue = false
        var sawDecimal = false
        var sawDate = false
        var sawText = false
        for (value in column) {
            if (value.isBlank()) continue
            sawValue = true
            val asNumber = number(value)
            when {
                asNumber != null -> if (looksFractional(value)) sawDecimal = true
                date(value) != null -> sawDate = true
                else -> {
                    sawText = true
                    break
                }
            }
        }
        return when {
            !sawValue -> ColumnType.EMPTY
            sawText -> ColumnType.TEXT
            sawDate -> ColumnType.DATE
            sawDecimal -> ColumnType.DECIMAL
            else -> ColumnType.INT
        }
    }

    /** A number written the way a workbook writes it: no thousands separators, two decimals. */
    fun money(value: BigDecimal): String =
        value.setScale(2, RoundingMode.HALF_UP).toPlainString()

    fun plain(value: BigDecimal): String =
        if (value.stripTrailingZeros().scale() <= 0) value.toBigInteger().toString()
        else value.stripTrailingZeros().toPlainString()

    /** Excel's 1900 date system: serial 1 is 1900-01-01, and 60 is the phantom 1900-02-29. */
    fun fromSerial(serial: Double): LocalDate? {
        if (serial <= 0 || serial > 2_958_465) return null
        val days = if (serial >= 60) serial.toLong() - 1 else serial.toLong()
        return runCatching { LocalDate.of(1899, 12, 31).plusDays(days) }.getOrNull()
    }
}
