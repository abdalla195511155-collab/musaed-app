package dev.musaed.app.data.doc

/**
 * The Unicode bidirectional algorithm, enough of it to lay Arabic and Latin out in one line.
 *
 * A PDF draws glyphs left to right in the order they are given. Arabic is written right to left, so
 * a mixed line - «إجمالي الإيرادات 12,450.75 ريال في Q4» - has to be reordered into the visual
 * sequence a reader's eye follows, and the numbers inside it must keep their own order. That is
 * what UAX #9 is for, and this is a faithful implementation of its rules W1-W7, N1-N2, I1-I2, L1
 * and L2 for the character classes an Arabic report actually contains.
 *
 * Deliberate limits, so nobody assumes more than is here:
 *  - explicit embeddings and overrides (LRE/RLE/PDF/LRO/RLO) and isolates (LRI/RLI/FSI/PDI) are
 *    treated as invisible and removed; the paragraph direction is the paragraph's own,
 *  - the paired-bracket rule N0 is not run; brackets are mirrored by their own resolved level,
 *    which is what makes «(المبلغ)» and «(amount)» both come out right in practice.
 */
internal object Bidi {

    enum class Type { L, R, AL, EN, AN, ES, ET, CS, NSM, BN, WS, ON, B, S }

    /** The level of every UTF-16 index of [text]; 0 is left-to-right, 1 is right-to-left. */
    fun levels(text: String): IntArray {
        if (text.isEmpty()) return IntArray(0)
        val codePoints = ArrayList<Int>(text.length)
        val utf16 = ArrayList<Int>(text.length)
        var index = 0
        while (index < text.length) {
            val cp = text.codePointAt(index)
            codePoints += cp
            utf16 += index
            index += Character.charCount(cp)
        }
        val types = codePoints.map { typeOf(it) }.toMutableList()
        val paragraphLevel = paragraphLevel(types)

        // W1: a combining mark takes the class of what it sits on.
        for (i in types.indices) {
            if (types[i] == Type.NSM) {
                types[i] = if (i == 0) Type.ON else types[i - 1]
            }
        }
        // W2: a European number after an Arabic letter is an Arabic number.
        var lastStrong = paragraphLevel == 1
        var lastStrongIsArabic = paragraphLevel == 1
        for (i in types.indices) {
            when (types[i]) {
                Type.L -> { lastStrong = false; lastStrongIsArabic = false }
                Type.R, Type.AL -> { lastStrong = true; lastStrongIsArabic = types[i] == Type.AL }
                else -> Unit
            }
            if (types[i] == Type.EN && lastStrongIsArabic) types[i] = Type.AN
        }
        // W3: an Arabic letter is a right-to-left character from here on.
        for (i in types.indices) if (types[i] == Type.AL) types[i] = Type.R

        // W4: a separator between two numbers of the same kind joins them.
        for (i in 1 until types.size - 1) {
            val before = types[i - 1]
            val after = types[i + 1]
            when (types[i]) {
                Type.ES -> if (before == Type.EN && after == Type.EN) types[i] = Type.EN
                Type.CS -> if (before == Type.EN && after == Type.EN) {
                    types[i] = Type.EN
                } else if (before == Type.AN && after == Type.AN) {
                    types[i] = Type.AN
                }
                else -> Unit
            }
        }
        // W5: a currency or percent sign next to a number is part of the number.
        var i = 0
        while (i < types.size) {
            if (types[i] == Type.ET) {
                var start = i
                while (start > 0 && types[start - 1] == Type.ET) start--
                var end = i
                while (end + 1 < types.size && types[end + 1] == Type.ET) end++
                val before = if (start > 0) types[start - 1] else null
                val after = if (end + 1 < types.size) types[end + 1] else null
                if (before == Type.EN || after == Type.EN) {
                    for (k in start..end) types[k] = Type.EN
                }
                i = end + 1
            } else {
                i++
            }
        }
        // W6: what is left of the separators is neutral.
        for (k in types.indices) {
            if (types[k] == Type.ES || types[k] == Type.ET || types[k] == Type.CS) types[k] = Type.ON
        }
        // W7: a European number after a Latin letter is a Latin number.
        lastStrong = paragraphLevel == 0
        lastStrongIsArabic = false
        for (k in types.indices) {
            when (types[k]) {
                Type.L -> { lastStrong = true; lastStrongIsArabic = false }
                Type.R -> { lastStrong = false; lastStrongIsArabic = true }
                else -> Unit
            }
            if (types[k] == Type.EN && lastStrong && !lastStrongIsArabic) types[k] = Type.L
        }

        // N1, N2: neutrals take the direction of their neighbours, or the paragraph's.
        val embedding = if (paragraphLevel == 1) Type.R else Type.L
        var k = 0
        while (k < types.size) {
            if (!isNeutral(types[k])) { k++; continue }
            var end = k
            while (end + 1 < types.size && isNeutral(types[end + 1])) end++
            val before = if (k == 0) embedding else strongOf(types[k - 1], embedding)
            val after = if (end + 1 >= types.size) embedding else strongOf(types[end + 1], embedding)
            val resolved = if (before == after) before else embedding
            for (n in k..end) types[n] = resolved
            k = end + 1
        }

        // I1, I2: the level each character is drawn at.
        val levels = IntArray(types.size) { paragraphLevel }
        for (n in types.indices) {
            val level = paragraphLevel
            levels[n] = when {
                level % 2 == 0 -> when (types[n]) {
                    Type.R -> level + 1
                    Type.AN, Type.EN -> level + 2
                    else -> level
                }
                else -> when (types[n]) {
                    Type.L, Type.EN, Type.AN -> level + 1
                    else -> level
                }
            }
        }
        // L1: whitespace and separators at the end of the paragraph fall back to the paragraph's
        // own level, and a paragraph separator does too.
        for (n in types.indices.reversed()) {
            if (types[n] == Type.WS || types[n] == Type.S || types[n] == Type.B || types[n] == Type.BN) {
                levels[n] = paragraphLevel
            } else {
                break
            }
        }

        // Back to one level per UTF-16 index, so a shaped unit can ask for its own.
        val byUtf16 = IntArray(text.length)
        for (n in codePoints.indices) {
            val cp = codePoints[n]
            val at = utf16[n]
            for (offset in 0 until Character.charCount(cp)) byUtf16[at + offset] = levels[n]
        }
        // A date or a time is one left-to-right island: the algorithm on its own would swap the
        // groups around the hyphens and print 01-12-2026 for 2026-12-01. An even level keeps the
        // island together and in its own order, while its place in the sentence stays right.
        if (paragraphLevel == 1) {
            for (range in NumericRuns.ranges(text)) {
                for (index in range) if (index < byUtf16.size) byUtf16[index] = 2
            }
        }
        return byUtf16
    }

    /** The paragraph's own direction: the first strong character decides, and nothing decides L. */
    fun paragraphLevel(text: String): Int {
        var index = 0
        while (index < text.length) {
            val cp = text.codePointAt(index)
            when (typeOf(cp)) {
                Type.R, Type.AL -> return 1
                Type.L -> return 0
                else -> Unit
            }
            index += Character.charCount(cp)
        }
        return 0
    }

    private fun paragraphLevel(types: List<Type>): Int =
        when (types.firstOrNull { it == Type.R || it == Type.AL || it == Type.L }) {
            Type.R, Type.AL -> 1
            else -> 0
        }

    private fun isNeutral(type: Type): Boolean =
        type == Type.ON || type == Type.WS || type == Type.S || type == Type.B || type == Type.BN

    /** The direction a neighbour imposes on a neutral run: a number counts as right-to-left. */
    private fun strongOf(type: Type, embedding: Type): Type = when (type) {
        Type.L -> Type.L
        Type.R, Type.EN, Type.AN -> Type.R
        else -> embedding
    }

    /**
     * L2: the visual order of a line.
     *
     * [levels] is one level per unit of the line, in logical order. The answer is the order the
     * units are drawn in, left to right on the page.
     */
    fun reorder(levels: IntArray): IntArray {
        if (levels.isEmpty()) return IntArray(0)
        val order = IntArray(levels.size) { it }
        val highest = levels.maxOrNull() ?: 0
        var level = highest
        while (level >= 1) {
            var start = 0
            while (start < order.size) {
                if (levels[order[start]] >= level) {
                    var end = start
                    while (end + 1 < order.size && levels[order[end + 1]] >= level) end++
                    var left = start
                    var right = end
                    while (left < right) {
                        val swap = order[left]
                        order[left] = order[right]
                        order[right] = swap
                        left++
                        right--
                    }
                    start = end + 1
                } else {
                    start++
                }
            }
            level--
        }
        return order
    }

    /** True when this character is drawn as its mirror image at an odd level. */
    fun mirror(codePoint: Int): Int = MIRROR[codePoint] ?: codePoint

    private val MIRROR: Map<Int, Int> = buildMap {
        val pairs = intArrayOf(
            '('.code, ')'.code, '['.code, ']'.code, '{'.code, '}'.code, '<'.code, '>'.code,
            0x00AB, 0x00BB, 0x2039, 0x203A, 0x2045, 0x2046, 0x2264, 0x2265, 0x226A, 0x226B
        )
        var i = 0
        while (i < pairs.size) {
            this[pairs[i]] = pairs[i + 1]
            this[pairs[i + 1]] = pairs[i]
            i += 2
        }
    }

    /** The bidi class of one code point. */
    fun typeOf(codePoint: Int): Type {
        val cp = codePoint
        return when {
            cp == 0x000A || cp == 0x000D || cp == 0x0085 || cp == 0x2029 -> Type.B
            cp == 0x0009 || cp == 0x000B || cp == 0x001F -> Type.S
            cp == 0x000C || cp == 0x0020 || cp == 0x1680 || (cp in 0x2000..0x200A) ||
                cp == 0x2028 || cp == 0x205F || cp == 0x3000 -> Type.WS
            cp == 0x00AD || cp == 0x200B || cp == 0x200C || cp == 0x200D ||
                (cp in 0x2060..0x2064) || cp == 0xFEFF ||
                (cp in 0x202A..0x202E) || (cp in 0x2066..0x2069) -> Type.BN

            cp in 0x0041..0x005A || cp in 0x0061..0x007A -> Type.L
            cp == 0x00AA || cp == 0x00B5 || cp == 0x00BA -> Type.L
            cp in 0x00C0..0x00D6 || cp in 0x00D8..0x00F6 || cp in 0x00F8..0x02B8 -> Type.L
            cp in 0x0370..0x058F -> Type.L
            cp in 0x0900..0x1FFF -> Type.L
            cp in 0x2E80..0x9FFF -> Type.L
            cp in 0xA000..0xFB1C -> Type.L
            cp in 0xFB4F..0xFB4F -> Type.L
            cp in 0xFF21..0xFF3A || cp in 0xFF41..0xFF5A || cp in 0xFF66..0xFFDC -> Type.L
            cp in 0x1F300..0x1FAFF -> Type.ON

            cp in 0x0591..0x05F4 || cp in 0x07C0..0x07EA || cp == 0x200F -> Type.R
            cp in 0xFB1D..0xFB4E -> Type.R

            cp in 0x0600..0x0605 || cp == 0x06DD || cp == 0x08E2 -> Type.AN
            cp in 0x0660..0x0669 || cp == 0x066B || cp == 0x066C -> Type.AN
            cp == 0x060C -> Type.CS
            cp == 0x066A -> Type.ET
            cp == 0x061B || cp == 0x061F || cp == 0x066D || cp == 0x06D4 -> Type.ON
            cp == 0x061C -> Type.AL
            cp in 0x0606..0x0608 || cp in 0x060B..0x060B || cp in 0x060D..0x061A -> Type.AL
            cp in 0x061D..0x064A -> Type.AL
            cp in 0x0656..0x065F -> Type.NSM
            cp == 0x0670 -> Type.NSM
            cp in 0x064B..0x0655 -> Type.NSM
            cp in 0x066E..0x06EF -> Type.AL
            cp in 0x06F0..0x06F9 -> Type.EN
            cp in 0x06FA..0x07BF -> Type.AL
            cp in 0x0750..0x077F -> Type.AL
            cp in 0x08A0..0x08FF -> Type.AL
            cp in 0xFB50..0xFDFF -> Type.AL
            cp in 0xFE70..0xFEFF -> Type.AL
            cp in 0x1EE00..0x1EEFF -> Type.AL

            cp in 0x0030..0x0039 -> Type.EN
            cp == 0x00B2 || cp == 0x00B3 || cp == 0x00B9 -> Type.EN
            cp in 0x2070..0x2079 || cp in 0x2080..0x2089 -> Type.EN

            cp == 0x002B || cp == 0x002D || cp == 0x2212 || cp in 0x207A..0x207B ||
                cp in 0x208A..0x208B -> Type.ES
            cp == 0x0023 || cp == 0x0024 || cp == 0x0025 || cp in 0x00A2..0x00A5 ||
                cp == 0x00B0 || cp == 0x00B1 || cp in 0x2030..0x2034 ||
                cp in 0x20A0..0x20CF || cp in 0xFE69..0xFE6B -> Type.ET
            cp == 0x002C || cp == 0x002E || cp == 0x002F || cp == 0x003A || cp == 0x00A0 ||
                cp == 0x202F || cp == 0x2044 || cp == 0xFE50 || cp == 0xFE52 || cp == 0xFE55 ||
                cp == 0xFF0C || cp == 0xFF0E || cp == 0xFF0F || cp == 0xFF1A -> Type.CS

            cp in 0x0300..0x036F || cp in 0x0483..0x0489 || cp in 0x1AB0..0x1AFF ||
                cp in 0x1DC0..0x1DFF || cp in 0x20D0..0x20F0 || cp in 0xFE20..0xFE2F -> Type.NSM

            cp < 0x0020 -> Type.ON
            else -> Type.ON
        }
    }
}
