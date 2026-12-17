package dev.musaed.app.data.extract

/**
 * Standalone, deterministic text and table extraction.
 *
 * The contract: bytes plus a declared type go in, a [ExtractionResult] comes out. Nothing here
 * touches the network, an AI provider, Android framework classes or the UI, so the same input
 * always produces the same output and the whole thing can be tested on a plain JVM.
 *
 * Callers get one of three statuses instead of silence:
 *  - [ExtractionStatus.OK]: everything the format carries came out.
 *  - [ExtractionStatus.PARTIAL]: something came out, but part of the file could not be decoded;
 *    [ExtractionResult.reason] says what and why, so nobody ships mangled text as if it were fine.
 *  - [ExtractionStatus.UNSUPPORTED]: nothing usable came out; [ExtractionResult.reason] says why.
 */
enum class ExtractionStatus { OK, PARTIAL, UNSUPPORTED }

/** The declared type of a source file: a MIME type, a file extension, or both. */
enum class DocumentType {
    PDF,
    DOCX,
    XLSX,
    PPTX,
    CSV,
    TSV,
    TXT,
    UNKNOWN;

    companion object {
        /**
         * Resolves the type from what the caller declared. The extension is only consulted when
         * the declared MIME type does not identify a format we handle, so a file whose MIME type
         * is right but whose name is odd still extracts.
         */
        fun fromDeclared(declaredType: String?, fileName: String? = null): DocumentType {
            val declared = declaredType?.trim()?.lowercase()?.substringBefore(';')?.trim().orEmpty()
            byMime(declared)?.let { return it }
            extensionOf(fileName)?.let { byExtension(it) }?.let { return it }
            byExtension(declared)?.let { return it }
            return UNKNOWN
        }

        private fun byMime(mime: String): DocumentType? = when (mime) {
            "application/pdf", "application/x-pdf" -> PDF
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> DOCX
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> XLSX
            "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> PPTX
            "text/csv", "application/csv" -> CSV
            "text/tab-separated-values", "text/tsv" -> TSV
            "text/plain", "text/markdown", "application/json", "text/html", "application/xml",
            "text/xml", "application/x-yaml", "text/yaml" -> TXT
            else -> null
        }

        private fun byExtension(extension: String): DocumentType? = when (extension) {
            "pdf" -> PDF
            "docx" -> DOCX
            "xlsx", "xlsm" -> XLSX
            "pptx" -> PPTX
            "csv" -> CSV
            "tsv" -> TSV
            "txt", "text", "md", "markdown", "json", "jsonl", "xml", "yaml", "yml", "toml",
            "ini", "log", "kt", "kts", "java", "py", "js", "ts", "sh", "sql", "html", "htm",
            "css", "gradle", "properties" -> TXT
            else -> null
        }

        private fun extensionOf(fileName: String?): String? {
            val name = fileName?.trim()?.lowercase() ?: return null
            if (!name.contains('.')) return null
            return name.substringAfterLast('.', "").ifBlank { null }
        }
    }
}

/** How a table cell's value is represented. Numbers stay numbers, never pre-formatted strings. */
enum class CellKind { TEXT, NUMBER, BOOLEAN, DATE, EMPTY, ERROR }

/**
 * One table cell with its address kept exactly as the source addresses it: [address] is the
 * spreadsheet form ("B3"), and [row]/[column] are zero-based so callers can index by them.
 */
data class Cell(
    val address: String,
    val row: Int,
    val column: Int,
    val kind: CellKind,
    val text: String,
    val number: Double? = null,
    val boolean: Boolean? = null,
    /**
     * The formula the cell carries, without its leading "=", or null when it carries none.
     *
     * Kept because a workbook whose figures are formulas is a different artefact from one whose
     * figures are typed, and the gate that inspects a produced file has to be able to tell them
     * apart. Reading a workbook back used to lose this entirely, which meant a formula check on a
     * file read from disk could only ever say "no formulas here".
     */
    val formula: String? = null
) {
    val isEmpty: Boolean get() = kind == CellKind.EMPTY

    companion object {
        fun empty(row: Int, column: Int): Cell =
            Cell(address = addressOf(row, column), row = row, column = column, kind = CellKind.EMPTY, text = "")

        /** Spreadsheet address of a zero-based position: (0, 0) is "A1", (2, 1) is "B3". */
        fun addressOf(row: Int, column: Int): String = columnName(column) + (row + 1)

        /** Zero-based column index to spreadsheet letters: 0 is "A", 25 is "Z", 26 is "AA". */
        fun columnName(column: Int): String {
            require(column >= 0) { "column must be >= 0, was $column" }
            var remaining = column
            val letters = StringBuilder()
            while (true) {
                letters.insert(0, ('A' + remaining % 26))
                remaining = remaining / 26 - 1
                if (remaining < 0) break
            }
            return letters.toString()
        }
    }
}

/** One table: every cell carries its address, plus the shape it was read from. */
data class ExtractionTable(
    val name: String?,
    val rowCount: Int,
    val columnCount: Int,
    val cells: List<Cell>,
    val page: Int? = null
) {
    private val byAddress: Map<String, Cell> by lazy { cells.associateBy { it.address } }

    fun cell(address: String): Cell? = byAddress[address.uppercase()]

    fun cell(row: Int, column: Int): Cell? = byAddress[Cell.addressOf(row, column)]

    /** The cells of one row, in column order, including the empty ones. */
    fun row(row: Int): List<Cell> = (0 until columnCount).mapNotNull { cell(row, it) }

    /** Text of one row, empty cells rendered as empty strings. */
    fun rowText(row: Int): List<String> = row(row).map { it.text }
}

/** A piece of the document, in the order it appears in the source. */
sealed class Block {
    data class Paragraph(val text: String, val page: Int? = null) : Block()

    data class Table(val table: ExtractionTable) : Block()

    data class Page(val number: Int, val text: String) : Block()
}

/**
 * The whole result for one file. [text] is the plain-text rendering a caller can hand to a model,
 * [blocks] keeps the structure (paragraphs, tables, pages), and [status] says how much of the file
 * actually came out.
 */
data class ExtractionResult(
    val type: DocumentType,
    val status: ExtractionStatus,
    val text: String,
    val blocks: List<Block> = emptyList(),
    val pageCount: Int = 0,
    val encoding: String? = null,
    val reason: String? = null,
    val warnings: List<String> = emptyList()
) {
    val tables: List<ExtractionTable>
        get() = blocks.filterIsInstance<Block.Table>().map { it.table }

    val paragraphs: List<String>
        get() = blocks.filterIsInstance<Block.Paragraph>().map { it.text }

    val isUsable: Boolean get() = status != ExtractionStatus.UNSUPPORTED && text.isNotBlank()

    companion object {
        fun unsupported(type: DocumentType, reason: String): ExtractionResult =
            ExtractionResult(type = type, status = ExtractionStatus.UNSUPPORTED, text = "", reason = reason)
    }
}

/**
 * The module's only entry point: declared type plus bytes in, structured result out.
 *
 * Every extractor is wrapped so a broken file produces an [ExtractionStatus.UNSUPPORTED] result
 * with a reason instead of an exception, and nothing here reads the clock, the disk or the network.
 */
object TextExtraction {

    /** Files larger than this are not parsed: the caller already refuses them upstream. */
    const val MAX_BYTES: Int = 25 * 1024 * 1024

    fun extract(bytes: ByteArray, declaredType: String?, fileName: String? = null): ExtractionResult {
        val type = DocumentType.fromDeclared(declaredType, fileName)
        if (bytes.isEmpty()) return ExtractionResult.unsupported(type, "the file is empty")
        if (bytes.size > MAX_BYTES) {
            return ExtractionResult.unsupported(type, "the file is larger than ${MAX_BYTES / (1024 * 1024)} MB")
        }
        return try {
            when (type) {
                DocumentType.PDF -> PdfExtractor.extract(bytes)
                DocumentType.DOCX -> DocxExtractor.extract(bytes)
                DocumentType.XLSX -> XlsxExtractor.extract(bytes)
                DocumentType.CSV -> DelimitedText.extract(bytes, ',', type)
                DocumentType.TSV -> DelimitedText.extract(bytes, '\t', type)
                DocumentType.TXT -> PlainText.extract(bytes)
                DocumentType.PPTX -> ExtractionResult.unsupported(type, "slides are handled by the presentation reader")
                DocumentType.UNKNOWN -> ExtractionResult.unsupported(
                    type,
                    "no extractor for this format (declared type '${declaredType ?: ""}', name '${fileName ?: ""}')"
                )
            }
        } catch (failure: OutOfMemoryError) {
            ExtractionResult.unsupported(type, "the file is too large to read in memory")
        } catch (failure: Exception) {
            ExtractionResult.unsupported(type, "the file could not be read as $type: ${failure.message ?: failure.javaClass.simpleName}")
        }
    }
}

/** Shared helpers for the extractors. */
internal object TextUtil {

    /** Collapses runs of blank lines and trims, so extracted text reads the same every time. */
    fun tidy(text: String): String = text
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

    /**
     * Some PDF fonts map glyphs to Arabic presentation forms (U+FB50-U+FDFF, U+FE70-U+FEFF) instead
     * of the letters the author typed. NFKC turns those back into ordinary Arabic letters, so the
     * text matches what a reader sees. Applied only when such characters are present, so nothing
     * else is touched.
     */
    fun normaliseArabicForms(text: String): String {
        val hasForms = text.any { it.code in 0xFB50..0xFDFF || it.code in 0xFE70..0xFEFF }
        if (!hasForms) return text
        return runCatching { java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC) }
            .getOrDefault(text)
    }

    fun unescapeXmlEntities(value: String): String {
        if (value.indexOf('&') < 0) return value
        val out = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val c = value[index]
            if (c != '&') {
                out.append(c)
                index++
                continue
            }
            val end = value.indexOf(';', index)
            if (end < 0 || end - index > 10) {
                out.append(c)
                index++
                continue
            }
            val entity = value.substring(index + 1, end)
            val decoded = when {
                entity == "amp" -> '&'
                entity == "lt" -> '<'
                entity == "gt" -> '>'
                entity == "quot" -> '"'
                entity == "apos" -> '\''
                entity == "nbsp" -> '\u00A0'
                entity.startsWith("#x") || entity.startsWith("#X") ->
                    entity.substring(2).toIntOrNull(16)?.toChar()
                entity.startsWith("#") -> entity.substring(1).toIntOrNull()?.toChar()
                else -> null
            }
            if (decoded == null) {
                out.append(c)
                index++
            } else {
                out.append(decoded)
                index = end + 1
            }
        }
        return out.toString()
    }
}
