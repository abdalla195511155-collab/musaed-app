package dev.musaed.app.ui.chat

/**
 * The one muted line under the composer.
 *
 * The map shows two of them: on an empty composer it says where skills and files come from, and
 * with one skill and one file in place it counts them. Both sentences are the map's own words.
 * Every other combination counts what is really there, in Arabic, rather than borrowing the
 * map's sentence and calling two files "one file".
 */
internal object ComposerHint {
    const val EMPTY = "من زر الإضافة تختار مهارة أو ترفق ملف"

    fun line(skills: Int, files: Int): String {
        if (skills <= 0 && files <= 0) return EMPTY
        if (skills == 1 && files == 1) return "مهارة واحدة وملف واحد — باثنين فوق"
        val parts = buildList {
            if (skills > 0) add(skillWord(skills))
            if (files > 0) add(fileWord(files))
        }
        return parts.joinToString(" و") + " فوق"
    }

    private fun skillWord(n: Int): String = when {
        n == 1 -> "مهارة واحدة"
        n == 2 -> "مهارتين"
        n in 3..10 -> "$n مهارات"
        else -> "$n مهارة"
    }

    private fun fileWord(n: Int): String = when {
        n == 1 -> "ملف واحد"
        n == 2 -> "ملفين"
        n in 3..10 -> "$n ملفات"
        else -> "$n ملف"
    }
}
