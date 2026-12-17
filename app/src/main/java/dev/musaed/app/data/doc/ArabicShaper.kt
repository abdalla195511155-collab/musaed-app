package dev.musaed.app.data.doc

/**
 * Arabic joining, done from the font's own presentation forms.
 *
 * A PDF does not shape text. It draws glyphs, one code at a time, in the order they appear in the
 * string. So a string of Arabic letters sent to a PDF as it was typed comes out as isolated,
 * disconnected letters - the "cut letters" that make an Arabic document look broken - and the
 * reader that extracts it back cannot tell it was ever one word.
 *
 * There are two honest ways to fix that: run the font's GSUB table, which is a shaping engine of
 * its own, or write the presentation form of each letter, which is what this does. Every Arabic
 * letter has up to four forms in Unicode's Arabic Presentation Forms-B block - isolated, final,
 * initial, medial - and a joining rule decides which one a letter takes from the letters beside it.
 * The font then has nothing left to decide, and the glyph stream is already correct.
 *
 * What it does not do: it does not place harakat (they are passed through and the renderer nudges
 * them onto their base), and it does not run ligatures other than lam-alef, which are the ones
 * whose absence is visible as a word that cannot be read.
 */
internal object ArabicShaper {

    /**
     * One thing to draw: the code point, and the logical characters it came from.
     *
     * [from] and [to] are indices into the original string, so the bidi pass can reorder units
     * without losing which character a unit belongs to. A lam-alef ligature covers two characters.
     */
    data class Unit(val codePoint: Int, val from: Int, val to: Int)

    private const val LAM = 0x0644

    /** Lam plus one of the alefs is a single glyph: isolated and final are the only forms it has. */
    private val LAM_ALEF = mapOf(
        0x0622 to intArrayOf(0xFEF5, 0xFEF6),
        0x0623 to intArrayOf(0xFEF7, 0xFEF8),
        0x0625 to intArrayOf(0xFEF9, 0xFEFA),
        0x0627 to intArrayOf(0xFEFB, 0xFEFC)
    )

    /**
     * Every letter with a presentation form: isolated, final, initial, medial. A zero means the
     * letter has no such form (a right-joining letter has no initial or medial one).
     */
    private val FORMS: Map<Int, IntArray> = buildMap {
        fun put(base: Int, isolated: Int, final: Int = 0, initial: Int = 0, medial: Int = 0) {
            this[base] = intArrayOf(isolated, final, initial, medial)
        }
        put(0x0621, 0xFE80)
        put(0x0622, 0xFE81, 0xFE82)
        put(0x0623, 0xFE83, 0xFE84)
        put(0x0624, 0xFE85, 0xFE86)
        put(0x0625, 0xFE87, 0xFE88)
        put(0x0626, 0xFE89, 0xFE8A, 0xFE8B, 0xFE8C)
        put(0x0627, 0xFE8D, 0xFE8E)
        put(0x0628, 0xFE8F, 0xFE90, 0xFE91, 0xFE92)
        put(0x0629, 0xFE93, 0xFE94)
        put(0x062A, 0xFE95, 0xFE96, 0xFE97, 0xFE98)
        put(0x062B, 0xFE99, 0xFE9A, 0xFE9B, 0xFE9C)
        put(0x062C, 0xFE9D, 0xFE9E, 0xFE9F, 0xFEA0)
        put(0x062D, 0xFEA1, 0xFEA2, 0xFEA3, 0xFEA4)
        put(0x062E, 0xFEA5, 0xFEA6, 0xFEA7, 0xFEA8)
        put(0x062F, 0xFEA9, 0xFEAA)
        put(0x0630, 0xFEAB, 0xFEAC)
        put(0x0631, 0xFEAD, 0xFEAE)
        put(0x0632, 0xFEAF, 0xFEB0)
        put(0x0633, 0xFEB1, 0xFEB2, 0xFEB3, 0xFEB4)
        put(0x0634, 0xFEB5, 0xFEB6, 0xFEB7, 0xFEB8)
        put(0x0635, 0xFEB9, 0xFEBA, 0xFEBB, 0xFEBC)
        put(0x0636, 0xFEBD, 0xFEBE, 0xFEBF, 0xFEC0)
        put(0x0637, 0xFEC1, 0xFEC2, 0xFEC3, 0xFEC4)
        put(0x0638, 0xFEC5, 0xFEC6, 0xFEC7, 0xFEC8)
        put(0x0639, 0xFEC9, 0xFECA, 0xFECB, 0xFECC)
        put(0x063A, 0xFECD, 0xFECE, 0xFECF, 0xFED0)
        put(0x0641, 0xFED1, 0xFED2, 0xFED3, 0xFED4)
        put(0x0642, 0xFED5, 0xFED6, 0xFED7, 0xFED8)
        put(0x0643, 0xFED9, 0xFEDA, 0xFEDB, 0xFEDC)
        put(0x0644, 0xFEDD, 0xFEDE, 0xFEDF, 0xFEE0)
        put(0x0645, 0xFEE1, 0xFEE2, 0xFEE3, 0xFEE4)
        put(0x0646, 0xFEE5, 0xFEE6, 0xFEE7, 0xFEE8)
        put(0x0647, 0xFEE9, 0xFEEA, 0xFEEB, 0xFEEC)
        put(0x0648, 0xFEED, 0xFEEE)
        put(0x0649, 0xFEEF, 0xFEF0)
        put(0x064A, 0xFEF1, 0xFEF2, 0xFEF3, 0xFEF4)
        // Letters of Persian and Urdu: the same text arrives in an Arabic report.
        put(0x0671, 0xFB50, 0xFB51)
        put(0x067E, 0xFB56, 0xFB57, 0xFB58, 0xFB59)
        put(0x0686, 0xFB7A, 0xFB7B, 0xFB7C, 0xFB7D)
        put(0x0698, 0xFB8A, 0xFB8B)
        put(0x06A9, 0xFB8E, 0xFB8F, 0xFB90, 0xFB91)
        put(0x06AF, 0xFB92, 0xFB93, 0xFB94, 0xFB95)
        put(0x06CC, 0xFBFC, 0xFBFD, 0xFBFE, 0xFBFF)
    }

    /**
     * The joining type of every letter that matters.
     *
     * D joins on both sides, R only to the letter before it (in reading order), T is transparent
     * (a vowel mark, which never breaks a join), U never joins. Tatweel is C: it joins on both
     * sides but is drawn as itself.
     */
    private val JOINING: Map<Int, Char> = buildMap {
        // Dual-joining.
        for (cp in intArrayOf(
            0x0626, 0x0628, 0x062A, 0x062B, 0x062C, 0x062D, 0x062E, 0x0633, 0x0634, 0x0635,
            0x0636, 0x0637, 0x0638, 0x0639, 0x063A, 0x0641, 0x0642, 0x0643, 0x0644, 0x0645,
            0x0646, 0x0647, 0x064A, 0x0679, 0x067E, 0x0686, 0x0688, 0x0691, 0x06A9, 0x06AF,
            0x06BA, 0x06BE, 0x06C1, 0x06CC, 0x06D2
        )) this[cp] = 'D'
        // Right-joining: joins to what came before it, never to what follows.
        for (cp in intArrayOf(
            0x0622, 0x0623, 0x0624, 0x0625, 0x0627, 0x0629, 0x062F, 0x0630, 0x0631, 0x0632,
            0x0648, 0x0649, 0x0671, 0x06D5
        )) this[cp] = 'R'
        // Non-joining.
        for (cp in intArrayOf(0x0621, 0x0674)) this[cp] = 'U'
        this[0x0640] = 'C'
        this[0x200D] = 'C'
        this[0x200C] = 'U'
        // Transparent: the vowel marks and the Quranic annotation signs.
        for (cp in 0x064B..0x065F) this[cp] = 'T'
        for (cp in intArrayOf(0x0670, 0x06D6, 0x06D7, 0x06D8, 0x06D9, 0x06DA, 0x06DB, 0x06DC,
            0x06DF, 0x06E0, 0x06E1, 0x06E2, 0x06E3, 0x06E4, 0x06E7, 0x06E8, 0x06EA, 0x06EB,
            0x06EC, 0x06ED, 0x08D3, 0x08D4, 0x08D5, 0x08D6, 0x08D7, 0x08D8, 0x08D9, 0x08DA,
            0x08DB, 0x08DC, 0x08DD, 0x08DE, 0x08DF, 0x08E0, 0x08E1, 0x08E3, 0x08E4, 0x08E5,
            0x08E6, 0x08E7, 0x08E8, 0x08E9, 0x08EA, 0x08EB, 0x08EC, 0x08ED, 0x08EE, 0x08EF,
            0x08F0, 0x08F1, 0x08F2, 0x08F3, 0x08F4, 0x08F5, 0x08F6, 0x08F7, 0x08F8, 0x08F9,
            0x08FA, 0x08FB, 0x08FC, 0x08FD, 0x08FE, 0x08FF
        )) this[cp] = 'T'
        // Latin combining marks, which are transparent in the same sense.
        for (cp in 0x0300..0x036F) this[cp] = 'T'
    }

    /** True when the text holds anything that has to be shaped. */
    fun hasArabic(text: String): Boolean = text.any { it.code in 0x0600..0x06FF || it.code in 0x0750..0x077F || it.code in 0x08A0..0x08FF }

    /**
     * The units to draw, in logical order.
     *
     * A character with no presentation form (a space, a digit, a Latin letter) is a unit of its
     * own: it never joins, and it is never rewritten.
     */
    fun shape(text: String): List<Unit> {
        if (text.isEmpty()) return emptyList()
        val codePoints = ArrayList<Int>(text.length)
        val starts = ArrayList<Int>(text.length)
        var index = 0
        while (index < text.length) {
            val cp = text.codePointAt(index)
            codePoints += cp
            starts += index
            index += Character.charCount(cp)
        }
        val units = ArrayList<Unit>(codePoints.size)

        fun nextJoining(from: Int): Char {
            var i = from
            while (i < codePoints.size) {
                val type = JOINING[codePoints[i]]
                if (type != 'T') return type ?: 'U'
                i++
            }
            return 'U'
        }

        fun previousJoining(from: Int): Char {
            var i = from
            while (i >= 0) {
                val type = JOINING[codePoints[i]]
                if (type != 'T') return type ?: 'U'
                i--
            }
            return 'U'
        }

        var i = 0
        while (i < codePoints.size) {
            val cp = codePoints[i]
            val end = starts[i] + Character.charCount(cp)
            val joining = JOINING[cp]
            if (joining == null || joining == 'U' || joining == 'T' || joining == 'C') {
                // Not a letter that takes a form: passed through exactly as it was.
                units += Unit(cp, starts[i], end)
                i++
                continue
            }
            // Lam followed by an alef is one glyph. The alef must be the next character: a mark
            // between them would have to be placed on a glyph that no longer exists.
            if (cp == LAM && i + 1 < codePoints.size) {
                val ligature = LAM_ALEF[codePoints[i + 1]]
                if (ligature != null) {
                    val previous = previousJoining(i - 1)
                    val connectsBefore = previous == 'D' || previous == 'L'
                    val ligatureCode = if (connectsBefore) ligature[1] else ligature[0]
                    units += Unit(ligatureCode, starts[i], starts[i + 1] + Character.charCount(codePoints[i + 1]))
                    i += 2
                    continue
                }
            }
            val previous = previousJoining(i - 1)
            val next = nextJoining(i + 1)
            val connectsBefore = previous == 'D' || previous == 'L' || previous == 'C'
            val connectsAfter = next == 'D' || next == 'R' || next == 'C'
            val forms = FORMS[cp]
            val codePoint = when {
                forms == null -> cp
                connectsBefore && connectsAfter && forms[3] != 0 -> forms[3]
                connectsBefore && forms[1] != 0 -> forms[1]
                connectsAfter && forms[2] != 0 -> forms[2]
                else -> forms[0]
            }
            units += Unit(codePoint, starts[i], end)
            i++
        }
        return units
    }

    /** A character that carries a vowel mark and is drawn on top of the letter before it. */
    fun isMark(codePoint: Int): Boolean = JOINING[codePoint] == 'T'
}
