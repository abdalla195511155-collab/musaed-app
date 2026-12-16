package dev.musaed.app.data.ocr

/**
 * Whether a page that was read is worth keeping.
 *
 * A recognizer always returns something. On a sharp page that something is the statement; on a
 * blurred photo in bad light it is fifty characters of noise that look like text. Storing the
 * noise is worse than storing nothing: a search then "finds" the file and shows a figure that is
 * not on the page. So a page is kept only when what came back can be a page of a statement at
 * all, and a page that is not kept says so in the user's words.
 *
 * The rule is deliberately simple enough to check by hand: a page is kept when it has enough
 * letters and digits to be a page (not a smear), and either one figure or one date in it, or
 * enough prose to be a page of writing. Measured against the fixtures in `assets/ocr`: the clean
 * scan, the photo and both PDF pages pass, and the blurred photo fails with 50 characters.
 */
object OcrGate {

    /** Below this many letters and digits, what came back is a smear rather than a page. */
    const val MIN_PAGE_CHARACTERS = 40

    /**
     * A page of prose with no figures at all is still a page worth indexing once it has this many
     * words in it. Words, not characters: a smear of noise produces a handful of letter runs, and
     * a page of writing produces twenty.
     */
    const val MIN_WORDS = 12

    data class Page(
        val index: Int,
        /** The reading, unchanged, whether it is kept or not. */
        val text: String,
        val kept: Boolean,
        /** Why it was not kept, in the user's words. Empty when it was kept. */
        val reason: String
    )

    fun judge(index: Int, text: String): Page {
        val characters = text.count { it.isLetterOrDigit() }
        if (characters < MIN_PAGE_CHARACTERS) {
            return Page(index, text, kept = false, reason = UNCLEAR)
        }
        val hasFigures = OcrText.amounts(text).isNotEmpty()
        val hasDates = OcrText.dates(text).isNotEmpty()
        val words = text.split(' ', '\n', '\t', '\r')
            .count { token -> token.count { it.isLetter() } >= 2 }
        if (hasFigures || hasDates || words >= MIN_WORDS) {
            return Page(index, text, kept = true, reason = "")
        }
        return Page(index, text, kept = false, reason = UNCLEAR)
    }

    /** The pages that survived, in order. */
    fun keep(pages: List<OcrPage>): List<Page> = pages.map { judge(it.index, it.text) }

    const val UNCLEAR = "الصفحة دي مش واضحة كفاية: اللي اتقرا منها مش نص ينفع. صوّرها تاني بإضاءة أحسن."
}
