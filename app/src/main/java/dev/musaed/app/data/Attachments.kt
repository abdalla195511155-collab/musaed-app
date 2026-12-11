package dev.musaed.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dev.musaed.app.data.extract.DocumentType
import dev.musaed.app.data.extract.ExtractionResult
import dev.musaed.app.data.extract.ExtractionStatus
import dev.musaed.app.data.extract.PdfExtractor
import dev.musaed.app.data.extract.DocxExtractor
import dev.musaed.app.data.extract.XlsxExtractor
import dev.musaed.app.data.extract.TextExtraction
import dev.musaed.app.data.extract.ImageProbe
import dev.musaed.app.data.extract.TinyXml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.ByteArrayInputStream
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
    val note: String = "",
    /** Pixel size read from the image header; 0 for anything that is not an image. */
    val width: Int = 0,
    val height: Int = 0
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

    private val imageExtensions = setOf("png", "jpg", "jpeg", "gif", "webp", "heic", "heif", "avif", "bmp")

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

        if (size > MAX_DOC_BYTES) {
            return@withContext Attachment(
                name = name,
                mime = mime,
                sizeBytes = size,
                kind = AttachmentKind.UNREADABLE,
                note = "larger than ${humanSize(MAX_DOC_BYTES)}, not opened"
            )
        }

        val bytes = runCatching {
            resolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull() ?: return@withContext Attachment(
            name = name,
            mime = mime,
            sizeBytes = size,
            kind = AttachmentKind.UNREADABLE,
            note = "could not open this file"
        )

        read(name = name, mime = mime, sizeBytes = size, bytes = bytes)
    }

    /**
     * The attachment for a file the app has already stored.
     *
     * This is the join between the two halves of a file: the record the tools read (the statement
     * and the ledger, mounted by name) and the attachment the model reads. The bytes come from the
     * record's stored copy, never from the picker a second time, so what the model is told about
     * the file and what a tool computes from it are the same bytes.
     */
    fun from(record: FileRecord): Attachment {
        if (record.status != FileStatus.READY || record.storagePath.isBlank()) {
            return Attachment(
                name = record.originalName.ifBlank { "file" },
                mime = record.mime,
                sizeBytes = record.sizeBytes,
                kind = AttachmentKind.UNREADABLE,
                note = record.failureReason.ifBlank { "the file was not stored" }
            )
        }
        val bytes = runCatching { java.io.File(record.storagePath).readBytes() }.getOrNull()
            ?: return Attachment(
                name = record.originalName.ifBlank { "file" },
                mime = record.mime,
                sizeBytes = record.sizeBytes,
                kind = AttachmentKind.UNREADABLE,
                note = "the stored copy of this file could not be read"
            )
        return read(
            name = record.originalName.ifBlank { "file" },
            mime = record.mime,
            sizeBytes = record.sizeBytes,
            bytes = bytes
        )
    }

    /**
     * Turns the bytes of one file into what the model gets: extracted text, an image, or a note
     * saying plainly why it could not be read. Everything that reads a file ends up here.
     */
    fun read(name: String, mime: String, sizeBytes: Long, bytes: ByteArray): Attachment {
        val extension = name.substringAfterLast('.', "").lowercase()
        val realSize = if (sizeBytes > 0) sizeBytes else bytes.size.toLong()

        fun unreadable(note: String) = Attachment(
            name = name,
            mime = mime,
            sizeBytes = realSize,
            kind = AttachmentKind.UNREADABLE,
            note = note
        )

        if (bytes.size > MAX_DOC_BYTES) {
            return unreadable("larger than ${humanSize(MAX_DOC_BYTES)}, not opened")
        }

        return when {
            mime.startsWith("image/") || extension in imageExtensions -> {
                if (bytes.size > MAX_IMAGE_BYTES) {
                    return unreadable("image larger than ${humanSize(MAX_IMAGE_BYTES)}")
                }
                // The declared type is only a hint. The header decides the format and the size, so a
                // HEIC named .jpg is described correctly and a truncated file is refused here
                // instead of failing at the provider.
                val detected = when (val probed = ImageProbe.probe(bytes)) {
                    is ImageProbe.Result.Unsupported -> return unreadable(probed.reason)
                    is ImageProbe.Result.Supported -> probed.info
                }
                // Large photos are downscaled before they are sent: a 20 MB camera shot would
                // otherwise become a 27 MB base64 string inside the request and risk the process.
                val downscaled = if (bytes.size > DOWNSCALE_ABOVE_BYTES) downscale(bytes) else null
                val sent = downscaled ?: bytes
                // After a downscale the bytes are a new JPEG, so the type and size are read again
                // from what is actually sent rather than from what came in.
                val sentInfo = if (downscaled != null) {
                    (ImageProbe.probe(sent) as? ImageProbe.Result.Supported)?.info ?: detected
                } else {
                    detected
                }
                val base64 = android.util.Base64.encodeToString(sent, android.util.Base64.NO_WRAP)
                Attachment(
                    name = name,
                    mime = sentInfo.mime,
                    sizeBytes = realSize,
                    kind = AttachmentKind.IMAGE,
                    imageBase64 = base64,
                    width = sentInfo.width,
                    height = sentInfo.height
                )
            }

            mime == "application/pdf" || extension == "pdf" -> {
                val result = TextExtraction.extract(bytes, "application/pdf", name)
                if (!result.isUsable) {
                    unreadable(result.reason ?: "could not read this PDF")
                } else {
                    Attachment(
                        name = name,
                        mime = "application/pdf",
                        sizeBytes = realSize,
                        kind = AttachmentKind.TEXT,
                        text = result.text.take(MAX_TEXT_CHARS),
                        note = result.noteForModel()
                    )
                }
            }

            extension in setOf("docx", "xlsx", "pptx") ||
                mime.contains("officedocument") -> {
                // Slides still go through the simple slide reader; documents and workbooks go
                // through the extraction module, which keeps structure and reports its status.
                val result = if (extension == "pptx") {
                    val text = runCatching { Ooxml.extract(bytes, extension) }.getOrDefault("")
                    ExtractionResult(
                        type = DocumentType.PPTX,
                        status = if (text.isBlank()) ExtractionStatus.UNSUPPORTED else ExtractionStatus.OK,
                        text = text,
                        reason = if (text.isBlank()) "could not read this presentation" else null
                    )
                } else {
                    TextExtraction.extract(bytes, mime.ifBlank { extension }, name)
                }
                if (!result.isUsable) {
                    unreadable(result.reason ?: "could not read this Office file")
                } else {
                    Attachment(
                        name = name,
                        mime = mime,
                        sizeBytes = realSize,
                        kind = AttachmentKind.TEXT,
                        text = result.text.take(MAX_TEXT_CHARS),
                        note = result.noteForModel()
                    )
                }
            }

            mime.startsWith("text/") || extension in textExtensions -> {
                val result = TextExtraction.extract(bytes, mime.ifBlank { extension }, name)
                if (!result.isUsable) {
                    unreadable(result.reason ?: "looks binary, not read")
                } else {
                    Attachment(
                        name = name,
                        mime = if (mime.isBlank()) guessMime(name) else mime,
                        sizeBytes = realSize,
                        kind = AttachmentKind.TEXT,
                        text = result.text.take(MAX_TEXT_CHARS),
                        note = result.noteForModel()
                    )
                }
            }

            else -> unreadable("format not readable on device")
        }
    }

    /**
     * What the model is told about a file that did not come out whole. The header of the text part
     * carries this, so the model knows what it is missing instead of guessing.
     */
    private fun ExtractionResult.noteForModel(): String = when (status) {
        ExtractionStatus.OK -> ""
        ExtractionStatus.PARTIAL -> "partly extracted: ${reason ?: "some content could not be read"}"
        ExtractionStatus.UNSUPPORTED -> reason ?: "could not be read"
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

/**
 * Compatibility entry point for callers that only want the text: the module's PDF reader.
 *
 * The real work (pages, fonts, ToUnicode CMaps, reading order) lives in
 * [dev.musaed.app.data.extract.PdfExtractor]. This keeps the old one-argument shape working for
 * callers that do not care about pages or status.
 */
object PdfText {
    fun extract(bytes: ByteArray): String = PdfExtractor.extract(bytes).text
}

/**
 * Compatibility entry point for the OOXML formats. DOCX and XLSX now go through the extraction
 * module; slides keep the simple reader, since the module leaves presentations to their own reader.
 */
object Ooxml {

    fun extract(bytes: ByteArray, extension: String): String = when (extension) {
        "docx" -> DocxExtractor.extract(bytes).text
        "xlsx" -> XlsxExtractor.extract(bytes).text.ifBlank { sharedStringsOnly(bytes) }
        "pptx" -> slides(bytes)
        else -> ""
    }

    /** A workbook part with no workbook.xml: still hand back the strings it does contain. */
    private fun sharedStringsOnly(bytes: ByteArray): String {
        val xml = runCatching { unzipEntry(bytes, "xl/sharedStrings.xml") }.getOrNull() ?: return ""
        val strings = ArrayList<String>()
        val current = StringBuilder()
        var insideItem = false
        var insideText = false
        TinyXml.walk(xml) { event ->
            when (event) {
                is TinyXml.Event.Start -> when (TinyXml.localName(event.name)) {
                    "si" -> {
                        insideItem = true
                        current.setLength(0)
                    }
                    "t" -> insideText = true
                }
                is TinyXml.Event.End -> when (TinyXml.localName(event.name)) {
                    "t" -> insideText = false
                    "si" -> {
                        if (insideItem) strings.add(current.toString())
                        insideItem = false
                    }
                }
                is TinyXml.Event.Text -> if (insideItem && insideText) current.append(event.text)
            }
        }
        return strings.joinToString("\n").trim()
    }

    /** Slide-by-slide text, in slide order, each slide labelled with its part name. */
    private fun slides(bytes: ByteArray): String {
        val zip = ZipInputStream(ByteArrayInputStream(bytes))
        val builder = StringBuilder()
        try {
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (!(name.startsWith("ppt/slides/slide") && name.endsWith(".xml"))) continue
                val xml = zip.readBytes().toString(Charsets.UTF_8)
                if (builder.isNotEmpty()) builder.append("\n\n")
                builder.append("--- $name ---\n")
                builder.append(slideText(xml))
            }
        } finally {
            runCatching { zip.close() }
        }
        return builder.toString().trim()
    }

    private fun slideText(xml: String): String {
        val lines = ArrayList<String>()
        val current = StringBuilder()
        var insideText = false
        TinyXml.walk(xml) { event ->
            when (event) {
                is TinyXml.Event.Start -> when (TinyXml.localName(event.name)) {
                    "t" -> insideText = true
                    "p" -> current.setLength(0)
                }
                is TinyXml.Event.End -> when (TinyXml.localName(event.name)) {
                    "t" -> insideText = false
                    "p" -> {
                        val line = current.toString().trim()
                        if (line.isNotEmpty()) lines.add(line)
                        current.setLength(0)
                    }
                }
                is TinyXml.Event.Text -> if (insideText) current.append(event.text)
            }
        }
        return lines.joinToString("\n")
    }

    private fun unzipEntry(bytes: ByteArray, name: String): String? {
        val zip = ZipInputStream(ByteArrayInputStream(bytes))
        try {
            while (true) {
                val entry = zip.nextEntry ?: return null
                if (entry.name == name) return zip.readBytes().toString(Charsets.UTF_8)
            }
        } finally {
            runCatching { zip.close() }
        }
    }
}
