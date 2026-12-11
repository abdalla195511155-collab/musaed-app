package dev.musaed.app.data.extract

/**
 * Reads an image's real format and pixel dimensions straight from its bytes.
 *
 * The point is to stop trusting what a file says it is. A picker can hand over a HEIC named
 * ".jpg", a truncated download, or a text file with an image extension, and a model request built
 * from that either fails at the provider or, worse, sends nothing and looks like it worked. Every
 * format below is identified by its own header, and the dimensions come from the header too, so
 * the caller can label the image honestly before it is sent.
 */
object ImageProbe {

    data class ImageInfo(
        val mime: String,
        val format: String,
        val width: Int,
        val height: Int
    ) {
        val hasDimensions: Boolean get() = width > 0 && height > 0
    }

    sealed class Result {
        data class Supported(val info: ImageInfo) : Result()
        data class Unsupported(val reason: String) : Result()
    }

    /** Formats Android can hand to a model without conversion. */
    val SUPPORTED_MIME_TYPES: Set<String> = setOf(
        "image/png", "image/jpeg", "image/gif", "image/webp", "image/heic", "image/heif", "image/avif", "image/bmp"
    )

    fun probe(bytes: ByteArray): Result {
        if (bytes.size < 12) {
            return Result.Unsupported("the file is too short to be an image (${bytes.size} bytes)")
        }
        return try {
            when {
                isPng(bytes) -> png(bytes)
                isJpeg(bytes) -> jpeg(bytes)
                isGif(bytes) -> gif(bytes)
                isWebp(bytes) -> webp(bytes)
                isIsoBmff(bytes) -> isoBmff(bytes)
                isBmp(bytes) -> bmp(bytes)
                else -> Result.Unsupported(
                    "unrecognised image data: no PNG, JPEG, GIF, WebP, HEIC or BMP header in the first " +
                        "${minOf(bytes.size, 16)} bytes"
                )
            }
        } catch (failure: Exception) {
            Result.Unsupported("the image header is corrupt: ${failure.message ?: failure.javaClass.simpleName}")
        }
    }

    // ------------------------------------------------------------------ PNG

    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    )

    private fun isPng(bytes: ByteArray): Boolean =
        bytes.size >= 8 && PNG_SIGNATURE.indices.all { bytes[it] == PNG_SIGNATURE[it] }

    private fun png(bytes: ByteArray): Result {
        if (bytes.size < 24 || bytes[12] != 'I'.code.toByte() || bytes[13] != 'H'.code.toByte() ||
            bytes[14] != 'D'.code.toByte() || bytes[15] != 'R'.code.toByte()
        ) {
            return Result.Unsupported("this PNG has no IHDR header, so it is truncated or corrupt")
        }
        val width = readIntBigEndian(bytes, 16)
        val height = readIntBigEndian(bytes, 20)
        return build("image/png", "PNG", width, height)
    }

    // ------------------------------------------------------------------ JPEG

    private fun isJpeg(bytes: ByteArray): Boolean =
        bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()

    private fun jpeg(bytes: ByteArray): Result {
        var index = 2
        var width = 0
        var height = 0
        var orientation = 1
        while (index + 3 < bytes.size) {
            if (bytes[index] != 0xFF.toByte()) {
                index++
                continue
            }
            val marker = bytes[index + 1].toInt() and 0xFF
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) {
                index += 2
                continue
            }
            if (marker == 0xD9 || marker == 0xDA) break
            val length = readShortBigEndian(bytes, index + 2)
            if (length < 2) break
            val payload = index + 4
            val isFrameHeader = marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
            if (isFrameHeader && payload + 5 < bytes.size) {
                height = readShortBigEndian(bytes, payload + 1)
                width = readShortBigEndian(bytes, payload + 3)
            }
            if (marker == 0xE1 && payload + 6 < bytes.size &&
                bytes[payload] == 'E'.code.toByte() && bytes[payload + 1] == 'x'.code.toByte() &&
                bytes[payload + 2] == 'i'.code.toByte() && bytes[payload + 3] == 'f'.code.toByte()
            ) {
                orientation = exifOrientation(bytes, payload + 6, minOf(bytes.size, payload + length))
            }
            if (width > 0 && height > 0) break
            index += 2 + length
        }
        if (width <= 0 || height <= 0) {
            return Result.Unsupported("this JPEG has no frame header, so it is truncated or corrupt")
        }
        // A phone photo is usually stored sideways and marked with an orientation. Report the
        // dimensions as the picture is meant to be seen, not as the pixels are stored.
        return if (orientation in 5..8) {
            build("image/jpeg", "JPEG", height, width)
        } else {
            build("image/jpeg", "JPEG", width, height)
        }
    }

    /** EXIF orientation from an APP1 payload that starts after "Exif\0\0". */
    private fun exifOrientation(bytes: ByteArray, start: Int, end: Int): Int {
        if (start + 8 > end) return 1
        val littleEndian = bytes[start] == 'I'.code.toByte()
        val ifdOffset = readInt(bytes, start + 4, littleEndian)
        val ifd = start + ifdOffset
        if (ifd + 2 > end) return 1
        val count = readShort(bytes, ifd, littleEndian)
        for (entry in 0 until minOf(count, 512)) {
            val base = ifd + 2 + entry * 12
            if (base + 12 > end) return 1
            val tag = readShort(bytes, base, littleEndian)
            if (tag == 0x0112) return readShort(bytes, base + 8, littleEndian)
        }
        return 1
    }

    // ------------------------------------------------------------------ GIF

    private fun isGif(bytes: ByteArray): Boolean =
        bytes.size >= 10 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == '8'.code.toByte()

    private fun gif(bytes: ByteArray): Result {
        val width = readShortLittleEndian(bytes, 6)
        val height = readShortLittleEndian(bytes, 8)
        return build("image/gif", "GIF", width, height)
    }

    // ------------------------------------------------------------------ WebP

    private fun isWebp(bytes: ByteArray): Boolean =
        bytes.size >= 16 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()

    private fun webp(bytes: ByteArray): Result {
        var index = 12
        while (index + 8 <= bytes.size) {
            val chunk = String(bytes, index, 4, Charsets.ISO_8859_1)
            val size = readIntLittleEndian(bytes, index + 4)
            val data = index + 8
            when (chunk) {
                "VP8X" -> if (data + 10 <= bytes.size) {
                    val width = readIntLittleEndian24(bytes, data + 4) + 1
                    val height = readIntLittleEndian24(bytes, data + 7) + 1
                    return build("image/webp", "WebP", width, height)
                }
                "VP8 " -> if (data + 10 <= bytes.size) {
                    val width = readShortLittleEndian(bytes, data + 6) and 0x3FFF
                    val height = readShortLittleEndian(bytes, data + 8) and 0x3FFF
                    return build("image/webp", "WebP", width, height)
                }
                "VP8L" -> if (data + 5 <= bytes.size && bytes[data] == 0x2F.toByte()) {
                    val bits = readIntLittleEndian(bytes, data + 1)
                    val width = (bits and 0x3FFF) + 1
                    val height = ((bits shr 14) and 0x3FFF) + 1
                    return build("image/webp", "WebP", width, height)
                }
            }
            if (size <= 0) break
            index = data + size + (size and 1)
        }
        return Result.Unsupported("this WebP has no readable image header")
    }

    // ------------------------------------------------------------------ HEIC / HEIF / AVIF

    private fun isIsoBmff(bytes: ByteArray): Boolean =
        bytes.size >= 12 && bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() &&
            bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()

    private fun isoBmff(bytes: ByteArray): Result {
        val brand = String(bytes, 8, 4, Charsets.ISO_8859_1).lowercase()
        val mime = when (brand) {
            "avif", "avis" -> "image/avif"
            "heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs" -> "image/heic"
            "mif1", "msf1" -> "image/heif"
            else -> return Result.Unsupported("this is an ISO media file ('$brand'), not a still image Android can display")
        }
        val dimensions = ispeDimensions(bytes)
        return build(mime, brand.uppercase(), dimensions.first, dimensions.second)
    }

    /** The "ispe" box carries the stored pixel size of a HEIC/AVIF image. */
    private fun ispeDimensions(bytes: ByteArray): Pair<Int, Int> {
        var index = 0
        while (index + 12 <= bytes.size) {
            if (bytes[index] == 'i'.code.toByte() && bytes[index + 1] == 's'.code.toByte() &&
                bytes[index + 2] == 'p'.code.toByte() && bytes[index + 3] == 'e'.code.toByte()
            ) {
                val width = readIntBigEndian(bytes, index + 8)
                val height = readIntBigEndian(bytes, index + 12)
                if (width in 1..100_000 && height in 1..100_000) return width to height
            }
            index++
        }
        return 0 to 0
    }

    // ------------------------------------------------------------------ BMP

    private fun isBmp(bytes: ByteArray): Boolean =
        bytes.size >= 26 && bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte()

    private fun bmp(bytes: ByteArray): Result {
        val width = readIntLittleEndian(bytes, 18)
        val height = kotlin.math.abs(readIntLittleEndian(bytes, 22))
        return build("image/bmp", "BMP", width, height)
    }

    // ------------------------------------------------------------------ helpers

    private fun build(mime: String, format: String, width: Int, height: Int): Result {
        if (width <= 0 || height <= 0) {
            return Result.Unsupported("$format header reports ${width}x$height pixels, so the file is corrupt")
        }
        if (width > 100_000 || height > 100_000) {
            return Result.Unsupported("$format header reports ${width}x$height pixels, which is not a real image")
        }
        return Result.Supported(ImageInfo(mime, format, width, height))
    }

    private fun readIntBigEndian(bytes: ByteArray, at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 24) or
            ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or
            (bytes[at + 3].toInt() and 0xFF)

    private fun readIntLittleEndian(bytes: ByteArray, at: Int): Int =
        ((bytes[at + 3].toInt() and 0xFF) shl 24) or
            ((bytes[at + 2].toInt() and 0xFF) shl 16) or
            ((bytes[at + 1].toInt() and 0xFF) shl 8) or
            (bytes[at].toInt() and 0xFF)

    private fun readIntLittleEndian24(bytes: ByteArray, at: Int): Int =
        ((bytes[at + 2].toInt() and 0xFF) shl 16) or
            ((bytes[at + 1].toInt() and 0xFF) shl 8) or
            (bytes[at].toInt() and 0xFF)

    private fun readShortBigEndian(bytes: ByteArray, at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 8) or (bytes[at + 1].toInt() and 0xFF)

    private fun readShortLittleEndian(bytes: ByteArray, at: Int): Int =
        ((bytes[at + 1].toInt() and 0xFF) shl 8) or (bytes[at].toInt() and 0xFF)

    private fun readShort(bytes: ByteArray, at: Int, littleEndian: Boolean): Int =
        if (littleEndian) readShortLittleEndian(bytes, at) else readShortBigEndian(bytes, at)

    private fun readInt(bytes: ByteArray, at: Int, littleEndian: Boolean): Int =
        if (littleEndian) readIntLittleEndian(bytes, at) else readIntBigEndian(bytes, at)
}
