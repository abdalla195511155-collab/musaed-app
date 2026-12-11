package dev.musaed.app.data.reconcile

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The numbers and dates a bank statement and a ledger print, read the same way in both places.
 *
 * Statements are printed for people, not for parsers: thousands separators differ by bank, a
 * debit is sometimes shown as `(1,234.56)`, a trailing minus appears in some exports, and an
 * Arabic statement may print Arabic-Indic digits. Everything here is a pure function of its input
 * so the reconciliation is deterministic: the same two files always give the same answer.
 */
internal object Money {

    /** Arabic-Indic (U+0660-U+0669) and Extended Arabic-Indic (U+06F0-U+06F9) to ASCII. */
    fun asciiDigits(text: String): String {
        var needs = false
        for (c in text) {
            if (c in '\u0660'..'\u0669' || c in '\u06F0'..'\u06F9') {
                needs = true
                break
            }
        }
        if (!needs) return text
        val out = StringBuilder(text.length)
        for (c in text) {
            out.append(
                when (c) {
                    in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                    in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                    else -> c
                }
            )
        }
        return out.toString()
    }

    /**
     * A printed amount, or null when the text is not one. Accepts `1,234.56`, `-1,234.56`,
     * `(1,234.56)`, `1 234.56`, `1234.56-` and the Arabic decimal separator. A bare integer is an
     * amount too, so a statement that prints `250` is not silently dropped.
     */
    fun parse(text: String?): Double? {
        if (text == null) return null
        var body = asciiDigits(text).trim()
        if (body.isEmpty()) return null
        var negative = false
        if (body.length > 2 && body.startsWith("(") && body.endsWith(")")) {
            negative = true
            body = body.substring(1, body.length - 1).trim()
        }
        if (body.endsWith("-")) {
            negative = !negative
            body = body.dropLast(1).trim()
        }
        if (body.startsWith("-")) {
            negative = !negative
            body = body.drop(1).trim()
        } else if (body.startsWith("+")) {
            body = body.drop(1).trim()
        }
        body = body
            .replace(",", "")
            .replace("\u00A0", "")
            .replace("\u202F", "")
            .replace(" ", "")
            .replace("\u066C", "")
            .replace('\u066B', '.')
        if (body.isEmpty()) return null
        // Digits only, with at most one decimal point: anything else (a date, a reference, a word)
        // is not an amount, and guessing here would put a wrong number into the reconciliation.
        var dots = 0
        for (c in body) {
            when {
                c == '.' -> dots++
                c.isDigit() -> Unit
                else -> return null
            }
        }
        if (dots > 1) return null
        val value = body.toDoubleOrNull() ?: return null
        return if (negative) -value else value
    }

    /**
     * A cell of a statement table, where a bare digit string is usually a reference or an account
     * number rather than money: `920 004 550` and `562000010006080234961` are not amounts, while
     * `1,234.56`, `-1.15` and `250` are. Reading a footer phone number as money is how a page's
     * furniture becomes a phantom transaction, so the test is strict on purpose.
     */
    fun parseCell(text: String?): Double? {
        if (text == null) return null
        val clean = asciiDigits(text).trim()
        if (clean.isEmpty()) return null
        if (clean.any { it == ' ' || it == '\u00A0' || it == '\u202F' }) return null
        val digitsOnly = clean.all { it.isDigit() }
        if (digitsOnly && clean.length > 9) return null
        return parse(clean)
    }

    /** Two decimals, no grouping, and never `-0.00`: the form a spreadsheet reads as a number. */
    fun format(value: Double): String {
        val rounded = round2(value)
        val text = String.format(Locale.ROOT, "%.2f", rounded)
        return if (text == "-0.00") "0.00" else text
    }

    fun round2(value: Double): Double = Math.round(value * 100.0) / 100.0

    /** Whole cents, so equality is exact instead of `1.15 != 1.1499999999`. */
    fun cents(value: Double): Long = Math.round(value * 100.0)
}

/** Dates as statements and ledgers print them, normalised to ISO so they can be compared. */
internal object Dates {

    private val isoShape = Regex("""^\d{4}-\d{2}-\d{2}$""")
    private val slashShape = Regex("""^\d{1,2}/\d{1,2}/\d{4}$""")
    private val dashShape = Regex("""^\d{1,2}-\d{1,2}-\d{4}$""")

    /** True for text that is a calendar date in one of the shapes above. */
    fun looksLikeDate(text: String): Boolean {
        val clean = Money.asciiDigits(text).trim()
        return isoShape.matches(clean) || slashShape.matches(clean) || dashShape.matches(clean)
    }

    /** The date as `yyyy-MM-dd`, or null when it is not a date or not a real one (31/02/2026). */
    fun iso(text: String?): String? {
        if (text == null) return null
        val clean = Money.asciiDigits(text).trim()
        if (clean.isEmpty()) return null
        return runCatching {
            when {
                isoShape.matches(clean) -> LocalDate.parse(clean).toString()
                slashShape.matches(clean) -> {
                    val parts = clean.split('/')
                    LocalDate.of(parts[2].toInt(), parts[1].toInt(), parts[0].toInt()).toString()
                }
                dashShape.matches(clean) -> {
                    val parts = clean.split('-')
                    LocalDate.of(parts[2].toInt(), parts[1].toInt(), parts[0].toInt()).toString()
                }
                else -> null
            }
        }.getOrNull()
    }

    /** `dd/MM/yyyy` for the report, so an Arabic statement reads back the way it was printed. */
    fun printed(iso: String): String = runCatching {
        LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT))
    }.getOrDefault(iso)

    /** How many days apart two ISO dates are, or null when either is not a date. */
    fun daysBetween(a: String, b: String): Int? = runCatching {
        Math.abs(java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(a), LocalDate.parse(b)).toInt())
    }.getOrNull()
}

/**
 * How alike two descriptions are, for the one job descriptions have in a reconciliation: telling
 * apart two rows that carry the same amount on the same day. It never decides a match on its own.
 *
 * Arabic is normalised the way a reader would (alef forms, ya/alef maqsura, ta marbuta, diacritics,
 * tatweel), then compared as sets of words. A score of 0 means nothing in common.
 */
internal object Descriptions {

    private val diacritics = Regex("[\u064B-\u0652\u0670\u0640]")
    private val stopWords = setOf(
        "من", "في", "على", "الى", "إلى", "عن", "مع", "الى", "رقم", "طلب", "صرف", "the", "and", "for"
    )

    fun normalise(text: String): String = text
        .replace(diacritics, "")
        .replace('\u0623', '\u0627')
        .replace('\u0625', '\u0627')
        .replace('\u0622', '\u0627')
        .replace('\u0649', '\u064A')
        .replace('\u0629', '\u0647')
        .replace('\u0626', '\u064A')
        .replace('\u0624', '\u0648')
        .replace(Regex("""[\u200E\u200F\u061C]"""), "")
        .lowercase(Locale.ROOT)

    fun words(text: String): Set<String> = normalise(text)
        .split(Regex("""[^\p{L}\p{N}]+"""))
        .filter { it.length > 1 && it !in stopWords }
        .toSet()

    /** Overlap of the two word sets, 0.0 to 1.0. */
    fun similarity(a: String, b: String): Double {
        val left = words(a)
        val right = words(b)
        if (left.isEmpty() || right.isEmpty()) return 0.0
        val shared = left.count { it in right }
        if (shared == 0) return 0.0
        return shared.toDouble() / (left.size + right.size - shared).toDouble()
    }
}
