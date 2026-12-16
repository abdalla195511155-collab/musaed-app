package dev.musaed.app.data.ocr

/**
 * The text arithmetic an OCR result needs before anything else can use it.
 *
 * Kept pure and free of Android types so the fast JVM gate covers it: what a recognizer returns is
 * a string with Arabic-Indic digits, bidi marks, and numbers broken across cells, and every one of
 * those turns a correct reading into a wrong comparison if it is not folded first.
 */
object OcrText {

    private const val ARABIC_INDIC = "٠١٢٣٤٥٦٧٨٩"
    private const val PERSIAN = "۰۱۲۳۴۵۶۷۸۹"

    /** LRM, RLM, ALM, the embeddings, overrides and isolates. Invisible, and they break matching. */
    private val BIDI_MARKS = intArrayOf(
        0x200E, 0x200F, 0x202A, 0x202B, 0x202C, 0x202D, 0x202E,
        0x2066, 0x2067, 0x2068, 0x2069, 0x061C
    )

    /** A page with less text than this in its own text layer is a scan, not a document. */
    const val SCAN_TEXT_THRESHOLD = 40

    /** Arabic-Indic and Persian digits mean the same number as ASCII ones. */
    fun foldDigits(text: String): String {
        val out = StringBuilder(text.length)
        for (ch in text) {
            val arabic = ARABIC_INDIC.indexOf(ch)
            val persian = PERSIAN.indexOf(ch)
            when {
                arabic >= 0 -> out.append('0' + arabic)
                persian >= 0 -> out.append('0' + persian)
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    fun stripBidi(text: String): String = text.filterNot { it.code in BIDI_MARKS }

    /** Folded digits, no bidi marks, one space between words. */
    fun normalize(text: String): String =
        stripBidi(foldDigits(text))
            .replace('\u00a0', ' ')
            .replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .trim()

    /**
     * Whether a file that arrived as a PDF has no usable text of its own.
     *
     * A scanned statement still carries a header or a stamp now and then, so the test is not
     * "empty" but "not enough to work with": below [SCAN_TEXT_THRESHOLD] letters and digits, the
     * page has to be read from its pixels.
     */
    fun looksLikeScan(embeddedText: String?): Boolean {
        if (embeddedText.isNullOrBlank()) return true
        var counted = 0
        for (ch in embeddedText) {
            if (ch.isLetterOrDigit()) {
                counted++
                if (counted >= SCAN_TEXT_THRESHOLD) return false
            }
        }
        return true
    }

    /** Amounts with two decimals, folded and with the thousands separator removed: 1,250.75 → 1250.75. */
    fun amounts(text: String): List<String> {
        val normalized = normalize(text)
        return AMOUNT.findAll(normalized)
            .map { it.value.replace(" ", "").replace(",", "") }
            .toList()
    }

    /** Dates written d/m/yyyy or dd/mm/yyyy, the day padded so the same date always matches. */
    fun dates(text: String): List<String> {
        val normalized = normalize(text)
        return DATE.findAll(normalized).map { match ->
            val (day, month, year) = match.destructured
            "${day.padStart(2, '0')}/${month.padStart(2, '0')}/$year"
        }.toList()
    }

    /** Digit runs at least [minLength] long: account numbers, IBAN digits, statement ids. */
    fun digitRuns(text: String, minLength: Int = 8): List<String> {
        val normalized = normalize(text)
        return Regex("\\d{$minLength,}").findAll(normalized).map { it.value }.toList()
    }

    /** The same digits with every separator removed, for comparing a run broken across cells. */
    fun digitsOnly(text: String): String = normalize(text).filter { it.isDigit() }

    private val AMOUNT = Regex("""\d{1,3}(?:[ ,]\d{3})*[.,]\d{2}""")
    private val DATE = Regex("""(\d{1,2})/(\d{1,2})/(\d{4})""")
}
