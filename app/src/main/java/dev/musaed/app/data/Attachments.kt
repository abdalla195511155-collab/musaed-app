package dev.musaed.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.ByteArrayInputStream
import java.util.zip.Inflater
import java.util.zip.ZipInputStream

@Serializable
enum class AttachmentKind { TEXT, IMAGE, UNREADABLE }

/**
 * One file the user attached. Everything is read on the device at pick time, so the chat
 * only ever holds what it is going to send.
 */
@Serializable
data class Attachment(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String,
    val mime: String,
    val sizeBytes: Long,
    val kind: AttachmentKind,
    val text: String = "",
    val imageBase64: String = "",
    val note: String = ""
) {
    val readableSize: String get() = humanSize(sizeBytes)
}

internal fun humanSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format("%.1f MB", bytes / 1024.0 / 1024.0)
}

/**
 * Reads any file the user picks and turns it into something a model can use:
 *  - images -> base64 for vision
 *  - text, code, CSV, JSON, Markdown, XML, logs -> text
 *  - PDF -> extracted text
 *  - DOCX / XLSX / PPTX -> extracted text
 *  - anything else, or a file that cannot be read -> an explicit note instead of silence
 */
object AttachmentReader {

    /** Shrinks a large photo to something a vision model can use without blowing up memory. */
    private fun downscale(bytes: ByteArray): ByteArray? = runCatching {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > MAX_IMAGE_DIMENSION || bounds.outHeight / sample > MAX_IMAGE_DIMENSION) {
            sample *= 2
        }
        val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: return@runCatching null
        val out = java.io.ByteArrayOutputStream()
        bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)
        bitmap.recycle()
        out.toByteArray()
    }.getOrNull()

    /**
     * Not an app-imposed limit on what the user may attach: these are the sizes one file can
     * reach before it has to be streamed rather than held in memory for a single request.
     * Files up to 25 MB for images and 2M characters of extracted text are sent whole.
     */
    private const val MAX_TEXT_CHARS = 2_000_000
    private const val DOWNSCALE_ABOVE_BYTES = 4 * 1024 * 1024L
    private const val MAX_IMAGE_DIMENSION = 2048
    private const val MAX_IMAGE_BYTES = 25 * 1024 * 1024L
    private const val MAX_DOC_BYTES = 25 * 1024 * 1024L

    private val textExtensions = setOf(
        "txt", "md", "markdown", "csv", "tsv", "json", "jsonl", "xml", "yaml", "yml", "toml",
        "ini", "log", "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "html", "htm", "css",
        "scss", "sql", "sh", "bash", "zsh", "c", "h", "cpp", "hpp", "cs", "go", "rs", "rb", "php",
        "swift", "dart", "gradle", "properties", "env", "gitignore", "dockerfile", "makefile"
    )

    suspend fun read(context: Context, uri: Uri): Attachment = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var name = "file"
        var size = 0L
        runCatching {
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
                }
            }
        }

        val mime = resolver.getType(uri) ?: guessMime(name)
        val extension = name.substringAfterLast('.', "").lowercase()

        fun unreadable(note: String) = Attachment(
            name = name,
            mime = mime,
            sizeBytes = size,
            kind = AttachmentKind.UNREADABLE,
            note = note
        )

        if (size > MAX_DOC_BYTES) {
            return@withContext unreadable("larger than ${humanSize(MAX_DOC_BYTES)}, not opened")
        }

        val bytes = runCatching {
            resolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull() ?: return@withContext unreadable("could not open this file")

        val realSize = if (size > 0) size else bytes.size.toLong()

        when {
            mime.startsWith("image/") -> {
                if (bytes.size > MAX_IMAGE_BYTES) {
                    return@withContext unreadable("image larger than ${humanSize(MAX_IMAGE_BYTES)}")
                }
                // Large photos are downscaled before they are sent: a 20 MB camera shot would
                // otherwise become a 27 MB base64 string inside the request and risk the process.
                val downscaled = if (bytes.size > DOWNSCALE_ABOVE_BYTES) downscale(bytes) else null
                val sent = downscaled ?: bytes
                val base64 = android.util.Base64.encodeToString(sent, android.util.Base64.NO_WRAP)
                Attachment(
                    name = name,
                    // A downscaled photo is JPEG bytes, so the declared type has to match them.
                    mime = if (downscaled != null) "image/jpeg" else mime,
                    sizeBytes = realSize,
                    kind = AttachmentKind.IMAGE,
                    imageBase64 = base64
                )
            }

            mime == "application/pdf" || extension == "pdf" -> {
                val text = runCatching { PdfText.extract(bytes) }.getOrDefault("")
                if (text.isBlank()) {
                    unreadable("no extractable text in this PDF (it may be scanned)")
                } else {
                    Attachment(
                        name = name,
                        mime = "application/pdf",
                        sizeBytes = realSize,
                        kind = AttachmentKind.TEXT,
                        text = text.take(MAX_TEXT_CHARS)
                    )
                }
            }

            extension in setOf("docx", "xlsx", "pptx") ||
                mime.contains("officedocument") -> {
                val text = runCatching { Ooxml.extract(bytes, extension) }.getOrDefault("")
                if (text.isBlank()) {
                    unreadable("could not read this Office file")
                } else {
                    Attachment(
                        name = name,
                        mime = mime,
                        sizeBytes = realSize,
                        kind = AttachmentKind.TEXT,
                        text = text.take(MAX_TEXT_CHARS)
                    )
                }
            }

            mime.startsWith("text/") || extension in textExtensions -> {
                val decoded = decodeText(bytes)
                if (decoded == null) {
                    unreadable("looks binary, not read")
                } else {
                    Attachment(
                        name = name,
                        mime = if (mime.isBlank()) guessMime(name) else mime,
                        sizeBytes = realSize,
                        kind = AttachmentKind.TEXT,
                        text = decoded.take(MAX_TEXT_CHARS)
                    )
                }
            }

            else -> unreadable("format not readable on device")
        }
    }

    private fun decodeText(bytes: ByteArray): String? {
        val head = bytes.take(4096)
        if (head.any { it == 0.toByte() }) return null
        val utf8 = runCatching { String(bytes, Charsets.UTF_8) }.getOrNull()
        if (utf8 != null && !utf8.contains('\uFFFD')) return utf8
        return String(bytes, Charsets.ISO_8859_1)
    }

    private fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "heic" -> "image/heic"
        "pdf" -> "application/pdf"
        "json" -> "application/json"
        "csv" -> "text/csv"
        "md", "markdown" -> "text/markdown"
        "html", "htm" -> "text/html"
        "xml" -> "application/xml"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "zip" -> "application/zip"
        "kt", "java", "py", "js", "ts", "sh", "sql" -> "text/plain"
        else -> "application/octet-stream"
    }
}

/** Minimal PDF text extractor: inflates content streams and pulls text out of Tj / TJ. */
object PdfText {

    fun extract(bytes: ByteArray): String {
        val output = StringBuilder()
        var index = 0
        while (true) {
            val start = indexOf(bytes, STREAM, index) ?: break
            var contentStart = start + STREAM.size
            if (contentStart < bytes.size && bytes[contentStart] == 13.toByte()) contentStart++
            if (contentStart < bytes.size && bytes[contentStart] == 10.toByte()) contentStart++
            val end = indexOf(bytes, ENDSTREAM, contentStart) ?: break
            val raw = bytes.copyOfRange(contentStart, end)
            val data = runCatching { inflate(raw) }.getOrNull() ?: raw
            output.append(parseContent(String(data, Charsets.ISO_8859_1)))
            output.append('\n')
            index = end + ENDSTREAM.size
        }
        return output.toString().replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun parseContent(content: String): String {
        val out = StringBuilder()
        val literal = Regex("""\((?:\\.|[^\\()])*\)""")
        var cursor = 0
        while (cursor < content.length) {
            val tj = content.indexOf("Tj", cursor)
            val tjArray = content.indexOf("TJ", cursor)
            val next = when {
                tj < 0 && tjArray < 0 -> break
                tj < 0 -> tjArray
                tjArray < 0 -> tj
                else -> minOf(tj, tjArray)
            }
            val segment = content.substring(cursor, next)
            literal.findAll(segment).forEach { match ->
                out.append(unescape(match.value.substring(1, match.value.length - 1)))
            }
            if (content.startsWith("T*", next)) out.append('\n')
            cursor = next + 2
        }
        return out.toString()
    }

    private fun unescape(value: String): String = buildString {
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                when (val next = value[i + 1]) {
                    'n' -> append('\n')
                    'r' -> append('\r')
                    't' -> append('\t')
                    '(', ')', '\\' -> append(next)
                    else -> append(next)
                }
                i += 2
            } else {
                append(c)
                i++
            }
        }
    }

    private fun inflate(raw: ByteArray): ByteArray {
        val inflater = Inflater()
        inflater.setInput(raw)
        val buffer = ByteArray(64 * 1024)
        val out = java.io.ByteArrayOutputStream()
        try {
            while (!inflater.finished()) {
                val read = inflater.inflate(buffer)
                if (read == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    out.write(buffer, 0, read)
                }
            }
        } finally {
            inflater.end()
        }
        return out.toByteArray()
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int): Int? {
        if (needle.isEmpty()) return from
        var i = from
        while (i <= haystack.size - needle.size) {
            var match = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    match = false
                    break
                }
            }
            if (match) return i
            i++
        }
        return null
    }

    private val STREAM = "stream".toByteArray()
    private val ENDSTREAM = "endstream".toByteArray()
}

/** DOCX / XLSX / PPTX are zips of XML; pull the text out without any extra dependency. */
object Ooxml {

    fun extract(bytes: ByteArray, extension: String): String {
        val zip = ZipInputStream(ByteArrayInputStream(bytes))
        val builder = StringBuilder()
        try {
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                val interesting = when (extension) {
                    "docx" -> name == "word/document.xml"
                    "pptx" -> name.startsWith("ppt/slides/slide") && name.endsWith(".xml")
                    "xlsx" -> name == "xl/sharedStrings.xml"
                    else -> false
                }
                if (!interesting) continue
                val xml = zip.readBytes().toString(Charsets.UTF_8)
                if (builder.isNotEmpty()) builder.append("\n\n")
                builder.append(if (extension == "pptx") "--- $name ---\n" else "")
                builder.append(xmlToText(xml, extension))
            }
        } finally {
            runCatching { zip.close() }
        }
        return builder.toString().trim()
    }

    private fun xmlToText(xml: String, extension: String): String {
        val spaced = xml
            .replace("</w:p>", "\n")
            .replace("</a:p>", "\n")
            .replace("</row>", "\n")
            .replace("<w:tab/>", "\t")
            .replace("<w:br/>", "\n")
        val tag = when (extension) {
            "docx" -> "w:t"
            "pptx" -> "a:t"
            else -> "t"
        }
        val texts = Regex("<$tag(?:\\s[^>]*)?>(.*?)</$tag>", RegexOption.DOT_MATCHES_ALL)
            .findAll(spaced)
            .map { unescapeXml(it.groupValues[1]) }
            .toList()
        if (extension == "docx") {
            // keep paragraph breaks roughly where they were
            val lines = spaced.split('\n').map { line ->
                Regex("<$tag(?:\\s[^>]*)?>(.*?)</$tag>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(line)
                    .joinToString("") { unescapeXml(it.groupValues[1]) }
            }.filter { it.isNotBlank() }
            return lines.joinToString("\n")
        }
        return texts.joinToString("\n").ifBlank { "" }
    }

    private fun unescapeXml(value: String): String = value
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
}
