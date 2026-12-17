package dev.musaed.app.data.search

/**
 * The Arabic a search has to see through, and the words a query is made of.
 *
 * The same word is written several ways in the files people actually have: «فاتورة» and «فأتورة»,
 * «شركه» and «شركة», «مصطفي» and «مصطفى», with or without the short vowels, and with a tatweel
 * stretched between two letters. A plain substring search finds one spelling and misses the rest,
 * which reads to the user as "the search does not work" rather than "the spelling differs".
 *
 * Everything here is pure: no Android, no disk, no clock, so the rules are tested directly.
 */
object ArabicSearchText {

    /** A query is a handful of words; more than this is a paste, not a search. */
    const val MAX_TOKENS = 8

    /** What is left after a prefix has to still be a word, not two letters that mean nothing. */
    const val MIN_STEM = 3

    /**
     * The article, and the article behind a particle. These are what a query is stripped of: a
     * user who types «الفاتورة» and a document that says «فاتورة» are the same search.
     *
     * Longest first, so «وال» is taken as one prefix and not as «و» followed by «ال».
     */
    private val ARTICLE_PREFIXES = listOf("وال", "بال", "كال", "فال", "لل", "ال")

    /**
     * Everything the *index* also strips: the article, plus the one-letter particles that mean
     * and, with, for, as, in and so.
     *
     * Wider than the query side on purpose. Taking a letter off a word that only looks like it
     * carries one («فاتورة» also indexes «اتورة») costs a few bytes and can only ever be found by
     * a query that is that same string, so it is harmless; the reverse, a document word the user
     * cannot find, is not.
     */
    private val ALL_PREFIXES = listOf("وال", "بال", "كال", "فال", "لل", "ال", "و", "ب", "ل", "ك", "ف", "س")

    /** How much of the file's text a result shows around the match. */
    const val SNIPPET_CHARS = 120

    private val SPACE_RUN = Regex("\\s+")

    /**
     * The text as the index and the query both see it: one spelling per word.
     *
     * Letters are folded (أ إ آ ٱ to ا، ة to ه، ى to ي، ؤ to و، ئ to ي، the stand-alone hamza
     * dropped), the short vowels and the tatweel are removed, Arabic-Indic and Persian digits
     * become the digits a keyboard produces, Latin is lower-cased, and everything that is not a
     * letter or a digit becomes a word break.
     */
    fun normalise(text: String): String = normaliseWithMap(text).first

    /**
     * The words of a query, normalised and de-duplicated.
     *
     * Every character that could mean something to the full-text grammar has already been turned
     * into a space by [normalise], so a token is only ever letters and digits.
     */
    fun tokens(query: String): List<String> =
        normalise(query).split(' ')
            .filter { it.isNotEmpty() }
            .map { withoutArticle(it) }
            .distinct()
            .take(MAX_TOKENS)

    /**
     * The word without its article, when what is left is still a word.
     *
     * «الفاتورة» is how a document writes «فاتورة», and a search that only matches the beginning
     * of a word finds neither from the other. «كلب» keeps its ك: what is left would be two
     * letters, and two letters are not a word.
     */
    fun withoutArticle(word: String): String = strip(word, ARTICLE_PREFIXES)

    /** The word without any prefix the index knows about. Only the index side uses this. */
    fun stem(word: String): String = strip(word, ALL_PREFIXES)

    private fun strip(word: String, prefixes: List<String>): String {
        for (prefix in prefixes) {
            if (word.length - prefix.length >= MIN_STEM && word.startsWith(prefix)) {
                return word.substring(prefix.length)
            }
        }
        return word
    }

    /**
     * The text as it goes into the index: every word as written, and every word with its prefix
     * taken off.
     *
     * Both, not one or the other: the user may search either spelling, and the query side strips
     * its own prefixes, so a document that says «الفاتورة» is found by «فاتورة» and a document
     * that says «فاتورة» is found by «الفاتورة».
     */
    fun indexText(text: String): String {
        val normalised = normalise(text)
        if (normalised.isEmpty()) return ""
        val stems = normalised.split(' ').joinToString(" ") { stem(it) }
        return if (stems == normalised) normalised else normalised + " " + stems
    }

    /**
     * The query as the full-text table wants it: every word a prefix, all of them required.
     *
     * Prefixes because Arabic words carry their pronouns and prepositions as suffixes and
     * prefixes («كشف» has to find «الكشف» and «كشوفي»), and required because the user typing two
     * words means both of them.
     */
    fun matchExpression(tokens: List<String>): String =
        tokens.filter { it.isNotEmpty() }.joinToString(" ") { "$it*" }

    /** Whether one normalised document holds every word of the query. */
    fun matches(normalisedText: String, tokens: List<String>): Boolean =
        tokens.isNotEmpty() && tokens.all { normalisedText.contains(it) }

    /**
     * The part of [text] worth showing next to a result: the words around the first match, or the
     * beginning when the match is only in the name. Cut on word boundaries, with «…» where text
     * was left out, so a result never looks like the whole file.
     */
    fun snippet(text: String, tokens: List<String>, width: Int = SNIPPET_CHARS): String {
        val flat = text.replace(SPACE_RUN, " ").trim()
        if (flat.isEmpty()) return ""
        if (tokens.isEmpty()) return flat.take(width)

        val (normalised, map) = normaliseWithMap(flat)
        var first = -1
        for (token in tokens) {
            val at = normalised.indexOf(token)
            if (at >= 0 && (first < 0 || at < first)) first = at
        }
        if (first < 0) return flat.take(width)

        val anchor = map[first]
        var start = (anchor - width / 4).coerceAtLeast(0)
        var end = (start + width).coerceAtMost(flat.length)
        if (end - start < width) start = (end - width).coerceAtLeast(0)
        while (start > 0 && !flat[start - 1].isWhitespace()) start--
        while (end < flat.length && !flat[end].isWhitespace()) end++

        val head = if (start > 0) "…" else ""
        val tail = if (end < flat.length) "…" else ""
        return head + flat.substring(start, end).trim() + tail
    }

    /**
     * One place in a file where the query matched, and where in the file it is.
     *
     * A snippet on its own tells the model what the words are but not where they came from, and a
     * passage it cannot place is one it cannot go back to: a tool answer that says "line 412" is
     * what lets a second read ask for the rows around it.
     */
    data class Passage(
        /** The words around the match, cut on word boundaries with «…» where text was left out. */
        val text: String,
        /** Where the first matched word starts in the original text. */
        val offset: Int,
        /** The 1-based line the match starts on, counted on the original text. */
        val line: Int
    )

    /**
     * Up to [limit] places in [text] where the query matched, each with its line.
     *
     * The matches are found on the normalised text and then mapped back, because normalising
     * removes the diacritics and unifies the letter forms: searching the original would miss a
     * match the index itself counted. Two passages on the same line are one passage, so a line
     * that repeats a word does not fill the answer with itself.
     */
    fun passages(
        text: String,
        tokens: List<String>,
        limit: Int = 3,
        width: Int = SNIPPET_CHARS
    ): List<Passage> {
        if (text.isEmpty() || tokens.isEmpty() || limit <= 0) return emptyList()
        val (normalised, map) = normaliseWithMap(text)
        if (normalised.isEmpty()) return emptyList()
        val seenLines = LinkedHashSet<Int>()
        val found = ArrayList<Passage>()
        for (token in tokens) {
            var at = normalised.indexOf(token)
            while (at >= 0 && found.size < limit) {
                val anchor = map.getOrElse(at) { at }
                val line = lineAt(text, anchor)
                if (seenLines.add(line)) {
                    found += Passage(text = window(text, anchor, width), offset = anchor, line = line)
                }
                at = normalised.indexOf(token, at + token.length)
            }
            if (found.size >= limit) break
        }
        return found.sortedBy { it.offset }
    }

    /** The 1-based line [offset] falls on, counted from the start of [text]. */
    fun lineAt(text: String, offset: Int): Int {
        val end = offset.coerceIn(0, text.length)
        var line = 1
        var index = 0
        while (index < end) {
            if (text[index] == '\n') line++
            index++
        }
        return line
    }

    /** The words around [anchor], cut on word boundaries with «…» where text was left out. */
    private fun window(text: String, anchor: Int, width: Int): String {
        var start = (anchor - width / 4).coerceAtLeast(0)
        var end = (start + width).coerceAtMost(text.length)
        if (end - start < width) start = (end - width).coerceAtLeast(0)
        while (start > 0 && !text[start - 1].isWhitespace()) start--
        while (end < text.length && !text[end].isWhitespace()) end++
        val head = if (start > 0) "…" else ""
        val tail = if (end < text.length) "…" else ""
        return head + text.substring(start, end).trim().replace(SPACE_RUN, " ") + tail
    }

    /**
     * The normalised text and, for every character of it, the position it came from in the
     * original. [snippet] needs the map because normalising removes characters, so an offset in
     * the normalised text is not an offset in the text the user will read.
     */
    private fun normaliseWithMap(text: String): Pair<String, IntArray> {
        if (text.isEmpty()) return "" to IntArray(0)
        val out = StringBuilder(text.length)
        val map = ArrayList<Int>(text.length)
        var lastWasSpace = true
        for (index in text.indices) {
            val folded = fold(text[index]) ?: continue
            if (folded == ' ') {
                if (!lastWasSpace) {
                    out.append(' ')
                    map.add(index)
                    lastWasSpace = true
                }
                continue
            }
            out.append(folded)
            map.add(index)
            lastWasSpace = false
        }
        var length = out.length
        while (length > 0 && out[length - 1] == ' ') length--
        return out.substring(0, length) to map.take(length).toIntArray()
    }

    /** One character as the index sees it: null to drop it, a space for a word break. */
    private fun fold(c: Char): Char? = when {
        c == '\u0640' -> null                                  // tatweel
        c.code in 0x064B..0x065F -> null                       // the short vowels and tanween
        c.code == 0x0670 -> null                               // a superscript alef
        c.code in 0x0610..0x061A -> null                       // Arabic tone and vowel signs
        c.code in 0x06D6..0x06ED -> null                       // the Quranic marks
        c.code in 0x200B..0x200F -> null                       // zero width and bidi marks
        c.code in 0x202A..0x202E -> null
        c.code in 0x2066..0x2069 -> null
        c == '\uFEFF' -> null
        c == 'أ' || c == 'إ' || c == 'آ' || c == 'ٱ' || c == 'ٲ' || c == 'ٳ' -> 'ا'
        c == 'ة' -> 'ه'
        c == 'ى' -> 'ي'
        c == 'ؤ' -> 'و'
        c == 'ئ' -> 'ي'
        c == 'ء' -> null
        c in '٠'..'٩' -> '0' + (c - '٠')
        c in '۰'..'۹' -> '0' + (c - '۰')
        c.isLetterOrDigit() -> c.lowercaseChar()
        else -> ' '
    }
}
