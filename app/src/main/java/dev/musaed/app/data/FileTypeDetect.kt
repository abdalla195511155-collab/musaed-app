package dev.musaed.app.data

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile

/** What the bytes of a file turned out to be, or why they cannot be trusted. */
sealed class FileKind {
    data class Ok(val mime: String) : FileKind()

    /** Arabic and user-facing: the reason the file is refused, said plainly. */
    data class Corrupt(val reason: String) : FileKind()
}

/**
 * Reads the first bytes of a file and decides what it is.
 *
 * The extension and the type the provider reported are only a hint: a file called `scan.png` that
 * starts with `%PDF-` is a PDF, and a `.docx` that is not a zip is a broken download. Formats whose
 * structure can be checked cheaply are checked, because a truncated file that is stored as if it
 * were fine is worse than a file that is refused with a reason.
 *
 * Pure file IO, so every branch is unit tested without an Android framework.
 */
object FileTypeDetect {

    const val DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    const val PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation"

    private const val UNKNOWN = "application/octet-stream"
    private const val TEXT = "text/plain"
    private const val HEAD = 4096

    fun detect(file: File): FileKind {
        if (!file.isFile) return FileKind.Corrupt("الملف مش موجود في المخزن.")
        if (file.length() == 0L) return FileKind.Corrupt("الملف فاضي، مفيش أي بايتات فيه.")

        val head = read(file, 0, HEAD)
        val tail = read(file, (file.length() - 2048).coerceAtLeast(0), 2048)

        return when {
            head.startsWith("%PDF-") ->
                if (tail.contains("%%EOF")) FileKind.Ok("application/pdf")
                else FileKind.Corrupt("الملف تالف: PDF ناقص، غالباً التنزيل أو النقل اتقطع.")

            head.startsWith(PNG) ->
                if (head.size >= 16 && head.copyOfRange(12, 16).contentEquals("IHDR".toByteArray()))
                    FileKind.Ok("image/png")
                else FileKind.Corrupt("الملف تالف: صورة PNG ناقصة.")

            head.startsWith(JPEG) ->
                if (tail.contains(JPEG_END)) FileKind.Ok("image/jpeg")
                else FileKind.Corrupt("الملف تالف: صورة JPEG ناقصة.")

            head.startsWith("GIF87a") || head.startsWith("GIF89a") -> FileKind.Ok("image/gif")

            head.startsWith("RIFF") && head.size >= 12 && head.copyOfRange(8, 12).contentEquals("WEBP".toByteArray()) ->
                FileKind.Ok("image/webp")

            head.startsWith(ZIP) || head.startsWith(EMPTY_ZIP) -> detectZip(file)

            looksLikeText(head) -> FileKind.Ok(TEXT)

            else -> FileKind.Ok(UNKNOWN)
        }
    }

    /**
     * A zip is also how DOCX, XLSX and PPTX are stored, so the archive is opened for real: a
     * truncated one throws, and the folder names inside say which Office type it is.
     */
    private fun detectZip(file: File): FileKind = runCatching {
        ZipFile(file).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.take(400).toList()
            when {
                names.any { it.startsWith("word/") } -> FileKind.Ok(DOCX)
                names.any { it.startsWith("xl/") } -> FileKind.Ok(XLSX)
                names.any { it.startsWith("ppt/") } -> FileKind.Ok(PPTX)
                else -> FileKind.Ok("application/zip")
            }
        }
    }.getOrElse {
        FileKind.Corrupt("الملف تالف: الأرشيف المضغوط مش سليم، غالباً النقل اتقطع.")
    }

    /**
     * Text is decided by the bytes: no NUL, and no replacement character when read as UTF-8. The
     * last few bytes are dropped before decoding so a multi-byte letter cut at the 4 KB boundary
     * cannot make a text file look binary.
     */
    private fun looksLikeText(head: ByteArray): Boolean {
        if (head.isEmpty()) return false
        if (head.any { it == 0.toByte() }) return false
        val usable = if (head.size == HEAD) head.copyOf(head.size - 3) else head
        return !String(usable, Charsets.UTF_8).contains('\uFFFD')
    }

    private fun read(file: File, from: Long, count: Int): ByteArray = runCatching {
        RandomAccessFile(file, "r").use { handle ->
            handle.seek(from)
            val buffer = ByteArray(count)
            val read = handle.read(buffer)
            if (read <= 0) ByteArray(0) else buffer.copyOf(read)
        }
    }.getOrDefault(ByteArray(0))

    private fun ByteArray.startsWith(text: String): Boolean = startsWith(text.toByteArray())

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean {
        if (size < prefix.size) return false
        for (i in prefix.indices) if (this[i] != prefix[i]) return false
        return true
    }

    private fun ByteArray.contains(needle: String): Boolean = contains(needle.toByteArray())

    private fun ByteArray.contains(needle: ByteArray): Boolean {
        if (needle.isEmpty() || size < needle.size) return false
        outer@ for (i in 0..size - needle.size) {
            for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }

    private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
    private val JPEG_END = byteArrayOf(0xFF.toByte(), 0xD9.toByte())
    private val ZIP = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val EMPTY_ZIP = byteArrayOf(0x50, 0x4B, 0x05, 0x06)
}
