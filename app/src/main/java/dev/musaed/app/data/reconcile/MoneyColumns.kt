package dev.musaed.app.data.reconcile

/**
 * The words a file uses to label its two money columns, in one place.
 *
 * Both readers need them, and both must agree on what they mean. A statement's مدين is money out of
 * the account; a ledger's مدين against a bank account is money in. The two are the same movement
 * printed on opposite sides, which is why comparing the raw numbers reported 0 pairs on files that
 * carry 1,200 of them.
 */
internal object MoneyColumns {

    val debit = listOf("debit", "withdrawal", "withdrawals", "مدين", "مدينة", "سحب", "مسحوب")
    val credit = listOf("credit", "deposit", "deposits", "دائن", "دائنة", "ايداع", "إيداع")

    /** Whether a header cell names this column, in the word's own direction or reversed. */
    fun says(cell: String, words: List<String>): Boolean {
        val text = cell.trim().lowercase()
        if (text.isEmpty()) return false
        return words.any { word -> text.contains(word) || text.contains(word.reversed()) }
    }

    /** The first column whose header names it, or -1. */
    fun indexOf(header: List<String>, words: List<String>): Int =
        header.indexOfFirst { says(it, words) }
}
