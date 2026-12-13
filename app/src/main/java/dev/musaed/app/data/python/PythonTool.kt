package dev.musaed.app.data.python

import dev.musaed.app.data.ArtifactKind
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.FileStatus
import dev.musaed.app.data.McpFailureKind
import dev.musaed.app.data.McpTool
import dev.musaed.app.data.McpToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.util.UUID

/**
 * `run_python`: the tool that makes a skill able to work on a real document instead of a digest.
 *
 * A month of books does not fit in a prompt, and a PDF read into the conversation arrives as text
 * that has already lost its columns. So the files are mounted instead of described: every file in
 * the conversation is copied into `inputs/`, the model writes Python that opens them with
 * openpyxl, pdfplumber or pandas, prints the counts and sums it needs, and chooses its next step
 * from what came back. What it writes into `outputs/` becomes a downloadable file in Files.
 *
 * Nothing here is about reconciliation or any other single skill: the tool knows about a run
 * folder, a time limit, an output cap and the conversation's files, and that is all. A skill says
 * what to compute; this says where it may run.
 *
 * It is a write in the app's terms, because it can produce files and run arbitrary code, so it
 * goes through the same approval card as any other write, shows the code on that card, and leaves
 * the same audit row.
 */
object PythonTool {

    const val SERVER = "musaed"
    const val TOOL = "run_python"

    const val DEFAULT_TIMEOUT_MS = 60_000L
    const val MIN_TIMEOUT_MS = 2_000L
    const val MAX_TIMEOUT_MS = 300_000L
    const val MAX_OUTPUT_CHARS = 20_000
    const val MAX_CODE_CHARS = 60_000
    /** How much of the conversation's files one run may copy in. */
    const val MAX_INPUT_BYTES = 40L * 1024 * 1024
    /** How much of what a script wrote is collected: a runaway writer must not fill the phone. */
    const val MAX_OUTPUT_FILES = 20
    const val MAX_OUTPUT_BYTES = 20L * 1024 * 1024

    val declaration = McpTool(
        name = TOOL,
        description = "Run a Python 3.12 script on this phone and read what it prints. This is how " +
            "you work on the user's documents: the files of this conversation are in inputs/ " +
            "(openpyxl, pdfplumber, pandas, numpy and Pillow are installed), and anything you " +
            "write into outputs/ becomes a file the user can download. Print what you need to see " +
            "(counts, sums, the first rows, a traceback), then choose the next step from that " +
            "output; do not paste whole documents into the conversation. There is no internet and " +
            "no stdin. A finished reconciliation workbook is four sheets (the summary, the ledger, " +
            "the bank extract and the daily matching) and it comes from reconcile_files and " +
            "write_file, which store amounts and dates as values; a workbook assembled by hand in " +
            "Python usually ends up with its figures as text, which no formula can add up. " +
            "`import musaed` gives you musaed.inputs (name, path, bytes for each file), " +
            "musaed.path(name), musaed.read(name) and musaed.save(name, data).",
        inputSchema = """{"type":"object","properties":{""" +
            """"code":{"type":"string","description":"the Python script to run"},""" +
            """"timeout_ms":{"type":"integer","description":"wall clock limit in milliseconds; """ +
            """default 60000, maximum 300000"},""" +
            """"allow_network":{"type":"boolean","description":"only when the user asked for """ +
            """something that needs the internet; default false"}},""" +
            """"required":["code"]}""",
        readOnly = false
    )

    /** One honest line for the approval card, because this is the most powerful tool in the app. */
    const val CHANGE_NOTE =
        "ده كود هيشتغل على الموبايل نفسه. بيقرأ ملفات المحادثة، ومفيش نت، وأي ملف يكتبه هيظهر " +
            "في الملفات. بص على الكود قبل ما توافق."

    /** Runs one call: mount the files, run the script, collect what it wrote. */
    fun run(
        files: FileRecordStore,
        artifacts: ArtifactStore,
        conversationId: String?,
        argumentsJson: String,
        runner: CodeRunner,
        root: File
    ): McpToolResult {
        val code = argument(argumentsJson, "code").orEmpty()
        if (code.isBlank()) {
            return McpToolResult("run_python needs the code to run.", true)
        }
        if (code.length > MAX_CODE_CHARS) {
            return McpToolResult(
                "That script is ${code.length} characters; run_python takes up to $MAX_CODE_CHARS. " +
                    "Write the part you need now and keep the rest for the next step.",
                true
            )
        }
        val timeout = argument(argumentsJson, "timeout_ms")?.trim()?.toLongOrNull()
            ?.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS) ?: DEFAULT_TIMEOUT_MS
        val allowNetwork = argument(argumentsJson, "allow_network")?.trim()?.toBooleanStrictOrNull() ?: false

        val runDir = File(root, UUID.randomUUID().toString())
        val inputs = File(runDir, "inputs")
        val outputs = File(runDir, "outputs")
        if (!inputs.mkdirs() || !outputs.mkdirs()) {
            return McpToolResult("The sandbox folder could not be created on this phone.", true)
        }

        return try {
            val mounted = mount(files.all(), inputs)
            val outcome = runner.run(
                CodeRequest(
                    code = code,
                    workDir = runDir.absolutePath,
                    timeoutMs = timeout,
                    maxOutputChars = MAX_OUTPUT_CHARS,
                    allowNetwork = allowNetwork
                )
            )
            if (outcome.failure.isNotEmpty()) {
                return McpToolResult(outcome.failure, true)
            }
            val written = collect(outputs, artifacts, conversationId)
            // A workbook whose figures are text cannot be added up, and a summary is not the
            // workbook: both are things the model can still fix in its next call, so the check
            // goes back with the result instead of into a log nobody reads.
            val check = workbookCheck(runner, outputs)
            val said = text(outcome, mounted, written.saved, check)
            // A script that wrote a file the app could not keep has produced nothing the user can
            // open, and that is the whole point of the call. It is reported as a failure with the
            // reason, never as a run that went well with a file missing from Files.
            if (written.unsaved.isNotEmpty()) {
                return McpToolResult(
                    said + " The script ran, but these outputs are not in Files: " +
                        written.unsaved.joinToString("; ") +
                        ". Do not tell the user a file is there when it is not.",
                    true,
                    failure = McpFailureKind.SAVE_FAILED,
                    failureDetail = written.unsaved.joinToString("; ")
                )
            }
            McpToolResult(said, !outcome.ok)
        } finally {
            // The copy is a copy: the file store keeps the originals, and the artifacts keep what
            // the script wrote, so nothing of value lives in the run folder.
            runCatching { runDir.deleteRecursively() }
        }
    }

    /**
     * The same call, off the thread that asked for it.
     *
     * [run] blocks until the script finishes, and a script may hold the interpreter for the tool's
     * whole five minutes. The turn that asks for it starts on the main thread, so calling [run]
     * there freezes the app: no tap is delivered, the card that is waiting for an answer cannot be
     * answered, and the screen stays on the step it was on. From outside that looks like a stuck
     * turn, not a blocked thread, which is why every caller goes through here.
     */
    suspend fun runOffThread(
        files: FileRecordStore,
        artifacts: ArtifactStore,
        conversationId: String?,
        argumentsJson: String,
        runner: CodeRunner,
        root: File
    ): McpToolResult = withContext(Dispatchers.IO) {
        run(files, artifacts, conversationId, argumentsJson, runner, root)
    }

    /**
     * Reads a workbook this run wrote back, and says what a person would find wrong with it: cells
     * holding a number as text, and how many sheets it has.
     *
     * This exists because a live turn produced a twelve-row summary whose every figure was a
     * string: Excel shows them left-aligned, no formula touches them, and the sheet that was meant
     * to be a reconciliation could not be added up at all. The app's own writer already stores
     * numbers as numbers, so the failure is a script building the workbook by hand, and the fix is
     * to say so while the model can still do something about it.
     */
    private fun workbookCheck(runner: CodeRunner, outputs: File): String {
        val any = outputs.listFiles()?.any { it.isFile && it.name.endsWith(".xlsx", true) } == true
        if (!any) return ""
        return runCatching {
            val outcome = runner.run(
                CodeRequest(
                    code = WORKBOOK_CHECK,
                    workDir = outputs.parentFile?.absolutePath ?: outputs.absolutePath,
                    timeoutMs = 60_000,
                    maxOutputChars = 2_000,
                    allowNetwork = false
                )
            )
            if (outcome.failure.isNotEmpty()) "" else outcome.stdout.trim()
        }.getOrDefault("")
    }

    /**
     * Counts cells that hold a number as text, and names the first one. Nothing here writes: it
     * only reads back what the script left in `outputs/`.
     */
    private val WORKBOOK_CHECK = """
import glob, os
import openpyxl

for path in sorted(glob.glob('outputs/*.xlsx')):
    book = openpyxl.load_workbook(path, data_only=True)
    text_numbers = 0
    first = ''
    for sheet in book.worksheets:
        for row in sheet.iter_rows():
            for cell in row:
                value = cell.value
                if not isinstance(value, str):
                    continue
                plain = value.strip().replace(',', '')
                if not plain or plain in ('-', '.'):
                    continue
                try:
                    float(plain)
                except ValueError:
                    continue
                text_numbers += 1
                if not first:
                    first = sheet.title + '!' + cell.coordinate + ' = ' + repr(value)
    print(os.path.basename(path) + ': ' + str(len(book.sheetnames)) + ' sheet(s): ' + ', '.join(book.sheetnames))
    if text_numbers:
        print(str(text_numbers) + ' cell(s) hold a number as text, first at ' + first + '.')
        print('Write them as numbers with a number format, not as strings: a text cell cannot be added up.')
""".trimIndent()

    /** Copies the conversation's files into `inputs/`, skipping anything too large to be worth it. */
    private fun mount(records: List<FileRecord>, inputs: File): List<String> {
        val mounted = mutableListOf<String>()
        var budget = MAX_INPUT_BYTES
        val used = mutableSetOf<String>()
        for (record in records) {
            if (record.status != FileStatus.READY || record.storagePath.isBlank()) continue
            val source = File(record.storagePath)
            if (!source.isFile) continue
            if (source.length() > budget) continue
            val name = unique(record.originalName.ifBlank { "file" }, used)
            val target = File(inputs, name)
            val copied = runCatching { source.copyTo(target, overwrite = true) }.isSuccess
            if (copied) {
                mounted += name
                budget -= source.length()
            }
        }
        return mounted
    }

    /** A name that no earlier file in the same folder took. */
    private fun unique(name: String, used: MutableSet<String>): String {
        val clean = name.substringAfterLast('/').substringAfterLast('\\').trim().ifBlank { "file" }
        if (used.add(clean)) return clean
        val stem = clean.substringBeforeLast('.', clean)
        val extension = clean.substringAfterLast('.', "")
        var index = 2
        while (true) {
            val candidate = if (extension.isEmpty()) "$stem-$index" else "$stem-$index.$extension"
            if (used.add(candidate)) return candidate
            index++
        }
    }

    /** Everything the script left in `outputs/`, saved as real artifacts so the user can open them. */
    private fun collect(outputs: File, artifacts: ArtifactStore, conversationId: String?): Collected {
        val found = outputs.listFiles()?.filter { it.isFile }?.sortedBy { it.name } ?: return Collected()
        val saved = mutableListOf<String>()
        val unsaved = mutableListOf<String>()
        var budget = MAX_OUTPUT_BYTES
        for (file in found) {
            if (saved.size >= MAX_OUTPUT_FILES) {
                unsaved += "${file.name} (over the $MAX_OUTPUT_FILES-file limit for one run)"
                continue
            }
            if (file.length() > budget) {
                unsaved += "${file.name} (larger than what one run may hand back)"
                continue
            }
            val bytes = runCatching { file.readBytes() }.getOrNull()
            if (bytes == null) {
                unsaved += "${file.name} (could not be read back)"
                continue
            }
            val artifact = runCatching {
                artifacts.saveBytes(
                    name = file.name,
                    kind = kindOf(file.name),
                    mime = mimeOf(file.name),
                    bytes = bytes,
                    conversationId = conversationId
                )
            }.getOrNull()
            if (artifact == null) {
                unsaved += "${file.name} (could not be saved on this phone)"
                continue
            }
            budget -= bytes.size
            saved += "${file.name} (${bytes.size} bytes)"
        }
        return Collected(saved, unsaved)
    }

    /**
     * What the run left in Files, and what it left behind.
     *
     * The second list is the point. A file written into the sandbox that never reached the store
     * used to disappear here with a `continue`: the call came back green, the answer said the
     * script ran, and the user looked in Files for a file that was never there.
     */
    internal data class Collected(
        val saved: List<String> = emptyList(),
        val unsaved: List<String> = emptyList()
    )

    private fun kindOf(name: String): ArtifactKind = when (extension(name)) {
        "png", "jpg", "jpeg", "webp", "gif" -> ArtifactKind.IMAGE
        else -> ArtifactKind.DOCUMENT
    }

    private fun mimeOf(name: String): String = when (extension(name)) {
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "csv" -> "text/csv"
        "json" -> "application/json"
        "md" -> "text/markdown"
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "zip" -> "application/zip"
        "html" -> "text/html"
        else -> "text/plain"
    }

    private fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    /** What the model reads: what it printed, what failed, and what the user now has. */
    private fun text(
        outcome: CodeOutcome,
        mounted: List<String>,
        written: List<String>,
        check: String = ""
    ): String =
        buildString {
            append("Ran in ")
            append(String.format(java.util.Locale.US, "%.1f", outcome.durationMs / 1000.0))
            append("s")
            if (outcome.timedOut) append(", stopped at the time limit")
            append(". Files available in inputs/: ")
            append(if (mounted.isEmpty()) "none" else mounted.joinToString(", "))
            appendLine(".")
            appendLine()
            appendLine("--- stdout ---")
            appendLine(outcome.stdout.trimEnd().ifBlank { "(nothing printed)" })
            if (outcome.stderr.isNotBlank()) {
                appendLine("--- stderr ---")
                appendLine(outcome.stderr.trimEnd())
            }
            if (outcome.error.isNotBlank()) {
                appendLine("--- error ---")
                appendLine(outcome.error.trimEnd())
            }
            if (outcome.dropped > 0) {
                appendLine()
                appendLine(
                    "Note: the output was cut at $MAX_OUTPUT_CHARS characters; " +
                        "${outcome.dropped} more were dropped. Print less next time, or write the rest to a file."
                )
            }
            if (written.isNotEmpty()) {
                appendLine()
                appendLine("Files written, now downloadable in Files:")
                written.forEach { appendLine("- $it") }
            }
            if (check.isNotBlank()) {
                appendLine()
                appendLine("Workbook check, from reading the file back:")
                appendLine(check.trim())
            }
        }

    private fun argument(argumentsJson: String, key: String): String? = runCatching {
        val element = Json.parseToJsonElement(argumentsJson)
        val value = (element as? JsonObject)?.get(key)
        (value as? JsonPrimitive)?.contentOrNull
    }.getOrNull()
}
