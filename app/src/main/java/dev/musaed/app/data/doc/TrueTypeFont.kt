package dev.musaed.app.data.doc

/**
 * The parts of a TrueType file a PDF needs: the glyph for a character, how wide it is, and the
 * numbers that describe the font to a reader.
 *
 * A PDF does not carry text, it carries glyph numbers, so the writer has to be able to turn a
 * character into a glyph exactly as the font's own cmap does. Everything here is read out of the
 * font's tables rather than assumed: a font whose numbers are guessed is a document whose Arabic
 * drifts off the baseline or comes out at the wrong width.
 */
internal class TrueTypeFont(val bytes: ByteArray) {

    private val tables: Map<String, IntArray> = readDirectory()

    /** Font units per em: every metric in the file is in these units, and PDF wants 1/1000. */
    val unitsPerEm: Int

    val numGlyphs: Int
    val ascent: Int
    val descent: Int
    val capHeight: Int
    val bbox: IntArray
    val italicAngle: Double
    val isFixedPitch: Boolean
    val postScriptName: String

    /** Glyph numbers of the font's own .notdef, drawn when a character has no glyph. */
    val notDefGlyph: Int = 0

    private val indexToLocFormat: Int
    private val numberOfHMetrics: Int
    private val hmtxOffset: Int
    private val locaOffset: Int
    private val glyfOffset: Int
    private val cmapLookup: (Int) -> Int

    init {
        val head = require("head")
        unitsPerEm = u16(head + 18).takeIf { it > 0 } ?: 1000
        indexToLocFormat = i16(head + 50)
        bbox = intArrayOf(i16(head + 36), i16(head + 38), i16(head + 40), i16(head + 42))

        val hhea = require("hhea")
        ascent = i16(hhea + 4)
        descent = i16(hhea + 6)
        numberOfHMetrics = u16(hhea + 34)

        numGlyphs = u16(require("maxp") + 4)

        val hmtx = require("hmtx")
        hmtxOffset = hmtx

        locaOffset = table("loca")
        glyfOffset = table("glyf")

        val os2 = table("OS/2")
        capHeight = if (os2 > 0 && u16(os2) >= 2) i16(os2 + 88) else (bbox[3] * 7 / 10)

        val post = table("post")
        italicAngle = if (post > 0) {
            // Fixed 16.16.
            val raw = ((u16(post + 4).toLong() shl 16) or u16(post + 6).toLong())
            raw.toDouble() / 65536.0
        } else {
            0.0
        }
        isFixedPitch = post > 0 && u32(post + 12) != 0L
        postScriptName = readPostScriptName() ?: "MusaedDoc"

        cmapLookup = readCmap()
    }

    /** The glyph for a character, or .notdef when the font has none. */
    fun glyphId(codePoint: Int): Int = cmapLookup(codePoint)

    /** A glyph's advance width in font units. */
    fun advance(glyphId: Int): Int {
        if (numberOfHMetrics <= 0) return unitsPerEm / 2
        val index = glyphId.coerceIn(0, numGlyphs - 1)
        val at = if (index < numberOfHMetrics) index else numberOfHMetrics - 1
        return u16(hmtxOffset + at * 4)
    }

    /** True when the character has a real glyph here rather than .notdef. */
    fun covers(codePoint: Int): Boolean = cmapLookup(codePoint) != 0

    // ---- tables ------------------------------------------------------------------------------

    private fun readDirectory(): Map<String, IntArray> {
        val count = u16(4)
        val map = HashMap<String, IntArray>(count * 2)
        for (i in 0 until count) {
            val at = 12 + i * 16
            val tag = String(bytes, at, 4, Charsets.ISO_8859_1)
            val offset = u32(at + 8).toInt()
            val length = u32(at + 12).toInt()
            map[tag] = intArrayOf(offset, length)
        }
        return map
    }

    private fun table(tag: String): Int = tables[tag]?.get(0) ?: 0

    private fun require(tag: String): Int =
        table(tag).also { if (it <= 0) error("the font has no $tag table, so it cannot be embedded") }

    private fun u16(at: Int): Int = ((bytes[at].toInt() and 0xFF) shl 8) or (bytes[at + 1].toInt() and 0xFF)

    private fun i16(at: Int): Int = u16(at).let { if (it >= 0x8000) it - 0x10000 else it }

    private fun u32(at: Int): Long =
        ((bytes[at].toLong() and 0xFF) shl 24) or ((bytes[at + 1].toLong() and 0xFF) shl 16) or
            ((bytes[at + 2].toLong() and 0xFF) shl 8) or (bytes[at + 3].toLong() and 0xFF)

    private fun readPostScriptName(): String? = runCatching {
        val name = table("name")
        if (name <= 0) return@runCatching null
        val count = u16(name + 2)
        val stringOffset = u16(name + 4)
        for (i in 0 until count) {
            val at = name + 6 + i * 12
            val platformId = u16(at)
            val nameId = u16(at + 6)
            if (nameId != 6) continue
            val length = u16(at + 8)
            val offset = name + stringOffset + u16(at + 10)
            val text = if (platformId == 3 || platformId == 0) {
                String(bytes, offset, length, Charsets.UTF_16BE)
            } else {
                String(bytes, offset, length, Charsets.ISO_8859_1)
            }
            return@runCatching text.filter { it.code in 0x20..0x7E }.ifBlank { null }
        }
        null
    }.getOrNull()

    /**
     * A character-to-glyph map from the font's Unicode cmap.
     *
     * Format 12 is preferred because it is the one that reaches past the basic plane, and format 4
     * is the fallback that every font of this age carries.
     */
    private fun readCmap(): (Int) -> Int {
        val cmap = table("cmap")
        if (cmap <= 0) return { 0 }
        val count = u16(cmap + 2)
        var bestFormat = 0
        var bestOffset = 0
        for (i in 0 until count) {
            val at = cmap + 4 + i * 8
            val platformId = u16(at)
            val encodingId = u16(at + 2)
            val subtable = cmap + u32(at + 4).toInt()
            val format = u16(subtable)
            val unicode = platformId == 0 || (platformId == 3 && (encodingId == 1 || encodingId == 10))
            if (!unicode) continue
            if (format == 12) {
                bestFormat = 12
                bestOffset = subtable
                break
            }
            if (format == 4 && bestFormat == 0) {
                bestFormat = 4
                bestOffset = subtable
            }
        }
        return when (bestFormat) {
            4 -> format4(bestOffset)
            12 -> format12(bestOffset)
            else -> { _ -> 0 }
        }
    }

    private fun format4(at: Int): (Int) -> Int {
        val segCount = u16(at + 6) / 2
        val endBase = at + 14
        val startBase = endBase + segCount * 2 + 2
        val deltaBase = startBase + segCount * 2
        val rangeBase = deltaBase + segCount * 2
        return { cp ->
            if (cp > 0xFFFF) {
                0
            } else {
                var result = 0
                var low = 0
                var high = segCount - 1
                while (low <= high) {
                    val mid = (low + high) / 2
                    val end = u16(endBase + mid * 2)
                    val start = u16(startBase + mid * 2)
                    when {
                        cp > end -> low = mid + 1
                        cp < start -> high = mid - 1
                        else -> {
                            val delta = i16(deltaBase + mid * 2)
                            val rangeOffset = u16(rangeBase + mid * 2)
                            result = if (rangeOffset == 0) {
                                (cp + delta) and 0xFFFF
                            } else {
                                val glyphAt = rangeBase + mid * 2 + rangeOffset + (cp - start) * 2
                                if (glyphAt + 1 >= bytes.size) 0 else {
                                    val glyph = u16(glyphAt)
                                    if (glyph == 0) 0 else (glyph + delta) and 0xFFFF
                                }
                            }
                            break
                        }
                    }
                }
                result
            }
        }
    }

    private fun format12(at: Int): (Int) -> Int {
        val groups = u32(at + 12).toInt()
        return { cp ->
            var result = 0
            var low = 0
            var high = groups - 1
            while (low <= high) {
                val mid = (low + high) / 2
                val groupAt = at + 16 + mid * 12
                val start = u32(groupAt).toInt()
                val end = u32(groupAt + 4).toInt()
                when {
                    cp < start -> high = mid - 1
                    cp > end -> low = mid + 1
                    else -> {
                        result = (u32(groupAt + 8) + (cp - start)).toInt()
                        break
                    }
                }
            }
            result
        }
    }
}
