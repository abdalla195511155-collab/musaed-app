package dev.musaed.app.data

/**
 * Counting a noun in Arabic, the way the language counts it.
 *
 * «1 خطوات» is not Arabic: one takes the singular, two take the dual, three to ten take the broken
 * plural, and eleven and up go back to the singular accusative. The app counted with one shape for
 * every number, which reads wrong to the person the app is for on the first screen he opens.
 */
object ArabicCount {

    /** Steps: 0 خطوات، خطوة واحدة، خطوتان، 3 خطوات، 11 خطوة، and the same shape past a hundred. */
    fun steps(count: Int): String = when {
        count <= 0 -> "$count خطوات"
        count == 1 -> "خطوة واحدة"
        count == 2 -> "خطوتان"
        count in 3..10 -> "$count خطوات"
        count % 100 in 11..99 -> "$count خطوة"
        count % 10 == 1 -> "$count خطوة"
        count % 10 == 2 -> "$count خطوتان"
        else -> "$count خطوة"
    }

    /** Tokens, counted the same way: 0 توكن، توكن واحد، توكنان، 3 توكنات، 11 توكن. */
    fun tokens(count: Int): String = when {
        count <= 0 -> "$count توكن"
        count == 1 -> "توكن واحد"
        count == 2 -> "توكنان"
        count in 3..10 -> "$count توكنات"
        count % 100 in 11..99 -> "$count توكن"
        count % 10 == 1 -> "$count توكن"
        count % 10 == 2 -> "$count توكنان"
        else -> "$count توكن"
    }
}
