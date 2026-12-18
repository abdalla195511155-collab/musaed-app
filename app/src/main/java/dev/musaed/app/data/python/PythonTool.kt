package dev.musaed.app.data.python

import android.content.Context
import dev.musaed.app.data.ArtifactKind
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.FileStatus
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
            "no stdin. Each call starts in a brand new folder: inputs/ holds only this " +
            "conversation's files and outputs/ starts empty, so a file you wrote in an earlier call " +
            "is not there any more - write again what you need in the call that uses it, and never " +
            "read back a name you wrote before. A finished reconciliation workbook is four sheets " +
            "(the summary, the ledger, " +
            "the bank extract and the daily matching) and it comes from reconcile_files and " +
            "write_file, which store amounts and dates as values; a workbook assembled by hand in " +
            "Python usually ends up with its figures as text, which no formula can add up. " +
            "Three things the file must not arrive with: an amount carrying a long tail of " +
            "decimals (round at the point of calculation, ROUND(...,2), and give the cell the " +
            "format #,##0.00), a formula with no stored result (a preview that does not " +
            "recalculate shows a blank), and a numeric cell holding a word: when a figure is " +
            "unknown write 0 and put \u00abغير مذكور\u00bb in a note column, never in the cell the " +
            "arithmetic reads. In an Arabic label a sign or a parenthesis goes at the end, " +
            "\u00abإيداعات في الطريق (+)\u00bb, never at the start: a leading (+) joins the words " +
            "of the label when the sheet is exported. " +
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

    /**
     * The same tool, with the libraries this APK actually carries spelled out.
     *
     * The model used to guess an import from memory of what Python usually has; a wrong guess is a
     * failed run and a lost round. The list comes from the build's own package list (see
     * [PythonLibraries]), so it says what is here and not what is usually here.
     */
    fun declaration(context: Context): McpTool {
        val manifest = PythonLibraries.manifest(context)
        if (manifest.isBlank()) return declaration
        return McpTool(
            name = declaration.name,
            description = declaration.description + "\n\n" + manifest,
            inputSchema = declaration.inputSchema,
            readOnly = declaration.readOnly
        )
    }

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
        root: File,
        /**
         * The shape the produced workbook has to have, when a skill is in play. A script writing an
         * xlsx is the route that went around the contract once, so the contract is applied to the
         * file it wrote rather than to a body the app never saw.
         */
        contract: dev.musaed.app.data.workpaper.WorkpaperContract? = null,
        sources: List<dev.musaed.app.data.workpaper.SourcePopulation> = emptyList(),
        declared: dev.musaed.app.data.workpaper.DeclaredShape? = null,
        allowCsv: Boolean = false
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
            // The workbooks this conversation already wrote are inputs too. Without them a run
            // cannot open the file the app wrote, cannot check a figure in it, and rebuilds the
            // whole thing by hand: a live turn asked os.path.exists() about the reconciliation
            // workbook, got nothing, and wrote a second workbook beside the correct one.
            val (mountedArtifacts, artifactNote) =
                mountArtifacts(artifacts, conversationId, inputs, mounted)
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
            // The file is inspected before it is listed, whichever route wrote it. Nothing is
            // handed over that does not meet its skill's shape and its population.
            val refused = uncheckedWorkbooks(outputs, contract, sources, declared, allowCsv)
            if (refused.isNotEmpty()) {
                return McpToolResult(
                    "No workbook was handed over: this is not the ${contract?.skill} workpaper yet.\n" +
                        refused.joinToString("\n") { "- $it" } +
                        "\n" + (contract?.deliverable(declared) ?: "") +
                        "\nWrite the workbook again in this turn, with every sheet named on its " +
                        "own line and the whole population written out row by row.",
                    true
                )
            }
            val written = collect(outputs, artifacts, conversationId)
            // A workbook whose figures are text cannot be added up, and a summary is not the
            // workbook: both are things the model can still fix in its next call, so the check
            // goes back with the result instead of into a log nobody reads.
            val check = workbookCheck(runner, outputs)
            McpToolResult(
                text(outcome, mounted + mountedArtifacts, written, check) + artifactNote,
                !outcome.ok
            )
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
        root: File,
        contract: dev.musaed.app.data.workpaper.WorkpaperContract? = null,
        sources: List<dev.musaed.app.data.workpaper.SourcePopulation> = emptyList(),
        declared: dev.musaed.app.data.workpaper.DeclaredShape? = null,
        allowCsv: Boolean = false
    ): McpToolResult = withContext(Dispatchers.IO) {
        run(files, artifacts, conversationId, argumentsJson, runner, root, contract, sources, declared, allowCsv)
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
    /**
     * The files this conversation already wrote, inside the run's inputs.
     *
     * Only this conversation's artifacts, and only into the run's own temp folder: this is not a
     * way to read a file the run was never given. When the store cannot supply them the run says
     * so, because an empty inputs folder reads as "the file is not there" and that is what sent a
     * live turn off to rebuild a workbook the app had already written correctly.
     */
    private fun mountArtifacts(
        artifacts: ArtifactStore,
        conversationId: String?,
        inputs: File,
        alreadyMounted: List<String>
    ): Pair<List<String>, String> {
        if (conversationId.isNullOrBlank()) return emptyList<String>() to ""
        val mine = artifacts.artifacts.value.filter { it.conversationId == conversationId }
        if (mine.isEmpty()) return emptyList<String>() to ""
        val used = alreadyMounted.toMutableSet()
        val mounted = ArrayList<String>()
        var budget = MAX_INPUT_BYTES
        var missing = 0
        for (artifact in mine) {
            val source = File(artifacts.pathOf(artifact))
            if (!source.isFile) {
                missing++
                continue
            }
            if (source.length() > budget) continue
            val label = artifact.name.ifBlank { artifact.fileName }
            val name = unique(label, used)
            if (runCatching { source.copyTo(File(inputs, name), overwrite = true) }.isSuccess) {
                mounted += name
                budget -= source.length()
            }
        }
        val note = if (mounted.isEmpty() && missing > 0) {
            "\nThis conversation has ${mine.size} file(s) written by earlier calls and none of " +
                "them could be read from the store, so they are not in inputs/. Do not rebuild a " +
                "file that already exists: say the file could not be opened."
        } else ""
        return mounted to note
    }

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
    /**
     * The workbooks this run wrote that do not meet their skill's shape, measured from the files.
     *
     * The polish pass runs first because the file the user would get is the polished one, and it
     * would be dishonest to check a version of it that nobody sees.
     */
    private fun uncheckedWorkbooks(
        outputs: File,
        contract: dev.musaed.app.data.workpaper.WorkpaperContract?,
        sources: List<dev.musaed.app.data.workpaper.SourcePopulation>,
        declared: dev.musaed.app.data.workpaper.DeclaredShape?,
        allowCsv: Boolean
    ): List<String> {
        if (contract == null) return emptyList()
        val books = outputs.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".xlsx", ignoreCase = true) }
            ?: emptyList()
        val tables = outputs.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".csv", ignoreCase = true) }
            ?: emptyList()
        val problems = ArrayList<String>()
        for (book in books) {
            runCatching { WorkbookPolish.polish(book) }
            problems += dev.musaed.app.data.workpaper.WorkpaperFileGate.problems(contract, book, sources, declared)
        }
        // A CSV is a file the user opens, and a script can write one: it is measured as the single
        // table it is. Refusing a workbook and then accepting the same deliverable as a flat file
        // is the walk-around this gate exists to stop, whichever tool writes it.
        for (table in tables) {
            problems += dev.musaed.app.data.workpaper.WorkpaperFileGate.problemsCsv(contract, table, sources, declared, allowCsv)
        }
        return problems
    }

    private fun collect(outputs: File, artifacts: ArtifactStore, conversationId: String?): List<String> {
        val found = outputs.listFiles()?.filter { it.isFile }?.sortedBy { it.name } ?: return emptyList()
        val saved = mutableListOf<String>()
        var budget = MAX_OUTPUT_BYTES
        for (file in found.take(MAX_OUTPUT_FILES)) {
            if (file.length() > budget) continue
            // A workbook the model wrote in Python is polished before the user ever sees it:
            // float residue rounded to cents, money columns formatted, each formula given its
            // cached result, and a leading Latin sign moved out of an Arabic label. The pass is
            // best-effort and leaves the file untouched when it cannot read it.
            if (file.name.lowercase().endsWith(".xlsx")) WorkbookPolish.polish(file)
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: continue
            budget -= bytes.size
            val artifact = runCatching {
                artifacts.saveBytes(
                    name = file.name,
                    kind = kindOf(file.name),
                    mime = mimeOf(file.name),
                    bytes = bytes,
                    conversationId = conversationId
                )
            }.getOrNull() ?: continue
            saved += "${file.name} (${bytes.size} bytes)"
        }
        return saved
    }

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
                // The cause first, in one line, then only the last frames: the whole traceback is
                // what a model re-reads instead of fixing the path it got wrong.
                if (outcome.cause.isNotBlank()) {
                    appendLine(outcome.cause.trim())
                    appendLine()
                    appendLine("Traceback, last lines:")
                    appendLine(outcome.error.trimEnd().lines().takeLast(3).joinToString("\n"))
                } else {
                    appendLine(outcome.error.trimEnd())
                }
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
