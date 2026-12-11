package dev.musaed.app.data.extract

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Text encoding detection for plain-text and CSV sources.
 *
 * Order matters and is fixed, so the same bytes always decode the same way:
 *  1. A byte-order mark wins outright (UTF-8, UTF-16LE, UTF-16BE).
 *  2. Valid UTF-8 is UTF-8. This is checked strictly: a single invalid sequence disqualifies it.
 *  3. Windows-1256 is chosen when it decodes cleanly and the result actually contains Arabic.
 *  4. Otherwise Latin-1, which decodes any byte sequence, so the caller still gets text.
 */
internal object Encodings {

    data class Decoded(
        val text: String,
        val charset: String,
        val hadBom: Boolean,
        val lossy: Boolean
    )

    private val WINDOWS_1256: Charset? = runCatching { Charset.forName("windows-1256") }
        .recoverCatching { Charset.forName("cp1256") }
        .getOrNull()

    private val LATIN_1: Charset = Charsets.ISO_8859_1

    /** True when the bytes look binary rather than text. */
    fun looksBinary(bytes: ByteArray): Boolean {
        val sample = minOf(bytes.size, 8192)
        var nulls = 0
        var control = 0
        for (index in 0 until sample) {
            val value = bytes[index].toInt() and 0xFF
            if (value == 0) nulls++
            else if (value < 0x09) control++
        }
        return nulls > 0 || control > sample / 50
    }

    fun decode(bytes: ByteArray): Decoded {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            val body = bytes.copyOfRange(3, bytes.size)
            return Decoded(String(body, Charsets.UTF_8), "UTF-8", hadBom = true, lossy = false)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            val body = bytes.copyOfRange(2, bytes.size)
            return Decoded(String(body, Charsets.UTF_16LE), "UTF-16LE", hadBom = true, lossy = false)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            val body = bytes.copyOfRange(2, bytes.size)
            return Decoded(String(body, Charsets.UTF_16BE), "UTF-16BE", hadBom = true, lossy = false)
        }

        strictDecode(bytes, Charsets.UTF_8)?.let { return Decoded(it, "UTF-8", hadBom = false, lossy = false) }

        val windows = WINDOWS_1256
        if (windows != null) {
            val decoded = strictDecode(bytes, windows)
            if (decoded != null && hasArabic(decoded) && !hasSuspectLatin(decoded)) {
                return Decoded(decoded, "windows-1256", hadBom = false, lossy = false)
            }
        }

        return Decoded(String(bytes, LATIN_1), "ISO-8859-1", hadBom = false, lossy = true)
    }

    private fun strictDecode(bytes: ByteArray, charset: Charset): String? = try {
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        decoder.decode(ByteBuffer.wrap(bytes)).toString()
    } catch (failure: CharacterCodingException) {
        null
    }

    private fun hasArabic(text: String): Boolean {
        var arabic = 0
        for (c in text) {
            if (c in '\u0600'..'\u06FF') arabic++
        }
        return arabic > 0
    }

    /**
     * Windows-1256 shares its low half with Latin-1, so a Latin-1 file decoded as 1256 still reads
     * correctly for ASCII. What it does not survive is bytes that become the Latin-1 supplement
     * letters (0xC0-0xFF): those are Arabic letters in 1256. A file with a lot of those and no
     * Arabic letters is far more likely to be Latin-1, and is left to the fallback.
     */
    private fun hasSuspectLatin(text: String): Boolean {
        var supplement = 0
        var arabic = 0
        for (c in text) {
            if (c in '\u00C0'..'\u00FF') supplement++
            if (c in '\u0600'..'\u06FF') arabic++
        }
        return supplement > arabic
    }

    /** The name of the encoding Windows-1256 uses, for reporting. */
    fun windows1256Name(): String = WINDOWS_1256?.name() ?: "windows-1256 (unavailable)"
}
