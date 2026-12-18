package dev.musaed.app.data.reconcile

import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ArtifactWriter
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.FileStatus
import dev.musaed.app.data.McpTool
import dev.musaed.app.data.McpToolResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

/**
 * `reconcile_files`: the app's own reconciliation tool, beside `read_skill_file` and `write_file`.
 *
 * A month of real books does not fit in one prompt. A 63-page statement and a 314-row ledger went
 * in once and came back as the skill's structure with the numbers missing, because the input was
 * cut to fit the request. Matching is arithmetic, so it belongs in code: this tool reads both
 * files through the app's own extractors, rebuilds the statement's rows, matches on amount and
 * date, and hands back the counts, the balances and the rows. The model's job is what is left,
 * which is classifying the items the code could not match.
 *
 * It only reads. Nothing is written here, so it is declared read-only and does not ask for
 * approval; the file it feeds, `write_file`, is the write and it does ask. Every call still leaves
 * an audit row through the turn loop, like any other tool.
 */
object ReconcileTool {

    /** Enough for a year of statements: a month of 3,000 postings is 464,229 characters. */
    private const val RECONCILIATION_MAX_CHARS = 4_000_000

    /** A tool of the app's own, sharing the built-in server name with [SkillFiles] and [ArtifactWriter]. */
    const val SERVER = "musaed"
    const val TOOL = "reconcile_files"

    /** The same ceiling the extractors work to: nothing larger is parsed in memory. */
    const val MAX_BYTES = 25 * 1024 * 1024

    val declaration = McpTool(
        name = TOOL,
        description = "Reconcile a bank statement against a ledger by matching rows on amount and " +
            "date. A month the bank printed in more than one statement goes in as `bank_files`: the " +
            "documents are merged on the running balance first, and the repeats between them are " +
            "dropped rather than counted twice. Every file must already be in the app's files " +
            "(attached in this conversation). " +
            "Writes the reconciliation workbook itself, with its four sheets - the summary, the " +
            "full ledger with match status, every statement row with its running balance, and the day by day " +
            "match - and returns the counts, the opening and closing balances for each side, the " +
            "difference and both unmatched lists with the reason each row did not match. Matching " +
            "is done here, in code: do not match rows yourself, and do not claim a pair this tool " +
            "did not return. The workbook is already written when this returns: report its name, " +
            "and do not call write_file to build it again.",
        inputSchema = """{"type":"object","properties":{""" +
            """"bank_file":{"type":"string","description":"name of the statement file, as it was attached"},""" +
            """"bank_files":{"type":"array","items":{"type":"string"},"description":"every statement """ +
            """file of the same account when the month was printed in more than one; they are merged """ +
            """on the running balance"},""" +
            """"ledger_file":{"type":"string","description":"name of the ledger or GL workbook"},""" +
            """"date_window_days":{"type":"integer","description":"how many days apart a pair may be, default 3"}},""" +
            """"required":["ledger_file"]}""",
        // It writes the workbook, so it goes through the same approval card as every other write.
        readOnly = false
    )

    /** Runs the tool from the arguments the model sent, reading the files from the app's own store. */
    fun run(
        files: FileRecordStore,
        argumentsJson: String,
        artifacts: ArtifactStore? = null,
        conversationId: String? = null,
        /** The call writing the workbook, so its record carries the id of the turn that made it. */
        callId: String = "",
        /**
         * What the request said about the workbook this turn.
         *
         * This tool is the fourth route that produces a file, and it was the one route the shape
         * rule and the format permission never reached: a rule on three routes and a gap on the
         * fourth is a bypass with extra steps.
         */
        turnShape: dev.musaed.app.data.workpaper.TurnShape =
            dev.musaed.app.data.workpaper.TurnShape()
    ): McpToolResult {
        val bankNames = bankNames(argumentsJson)
        val ledgerName = argument(argumentsJson, "ledger_file")
        if (bankNames.isEmpty() || ledgerName.isNullOrBlank()) {
            return McpToolResult("reconcile_files needs bank_file and ledger_file.", true)
        }
        val window = argument(argumentsJson, "date_window_days")?.trim()?.toIntOrNull() ?: 3

        val banks = ArrayList<ReconcileFiles.BankFile>(bankNames.size)
        for (name in bankNames) {
            val record = find(files, name) ?: return McpToolResult(notFound(files, name), true)
            val bytes = bytesOf(record) ?: return McpToolResult(unreadable(record), true)
            banks += ReconcileFiles.BankFile(record.originalName, bytes, record.mime)
        }

        val ledgerRecord = find(files, ledgerName)
            ?: return McpToolResult(notFound(files, ledgerName), true)
        val ledgerBytes = bytesOf(ledgerRecord)
            ?: return McpToolResult(unreadable(ledgerRecord), true)

        val outcome = ReconcileFiles.run(
            banks = banks,
            ledgerName = ledgerRecord.originalName,
            ledgerBytes = ledgerBytes,
            ledgerType = ledgerRecord.mime,
            windowDays = window
        )
        if (outcome.failed || artifacts == null) return McpToolResult(outcome.text, outcome.failed)

        // The workbook is written here, out of the rows this tool produced. Handing ninety thousand
        // characters of them back for the model to retype is how a sheet goes missing: the model can
        // drop one, and no wording makes that impossible. The tool already knows the contents
        // exactly, so it writes them, and the approval the user taps is the same card every other
        // tool call shows, naming the file about to be created.
        // The workbook is built from the uncapped render, not from the capped text the model
        // reads: the cap dropped the ledger and statement sheets, and a workbook that carries the
        // summary and nothing else is refused by the population gate for the right reason.
        val rendered = outcome.workbook.ifBlank { outcome.text }
        val marker = rendered.indexOf("\n## ")
        val content = if (marker >= 0) rendered.substring(marker + 1) else rendered
        val ledgerBase = ledgerRecord.originalName.substringBeforeLast('.').removePrefix("gl-")
        val name = argument(argumentsJson, "workbook_name")?.trim()?.takeIf { it.isNotBlank() }
            ?: "reconciliation-$ledgerBase.xlsx"
        val written = ArtifactWriter.write(
            store = artifacts,
            conversationId = conversationId,
            name = name,
            format = ArtifactWriter.FORMAT_XLSX,
            content = content,
            // Every row in this file came from the parsers, not from the model's output, so it is
            // held to the size a real reconciliation needs rather than to the limit for prose.
            maxChars = RECONCILIATION_MAX_CHARS,
            callId = callId,
            // This is the one workbook held to the reference a finance person reads: its widths and
            // its merged note lines are the reference's own, and the style is asked for by name
            // here instead of being guessed from the sheet's title inside the writer.
            style = ArtifactWriter.WorkbookStyle.RECONCILIATION,
            // The tool's own workbook is held to the same shape and the same populations as one the
            // model writes: the counts come from the parsers, not from a summary cell, and the
            // shape is the skill's contract rather than the tool's habit.
            contract = dev.musaed.app.data.workpaper.WorkpaperContracts.of("reconciliation"),
            declared = turnShape.declared,
            allowCsv = turnShape.allowCsv,
            sources = listOf(
                dev.musaed.app.data.workpaper.SourcePopulation(
                    name = ledgerRecord.originalName,
                    kind = dev.musaed.app.data.workpaper.SourcePopulation.Kind.LEDGER,
                    rows = outcome.ledgerRows
                ),
                dev.musaed.app.data.workpaper.SourcePopulation(
                    name = banks.joinToString(" + ") { it.name },
                    kind = dev.musaed.app.data.workpaper.SourcePopulation.Kind.STATEMENT,
                    rows = outcome.statementRows
                )
            )
        )
        val figures = if (marker >= 0) outcome.text.substring(0, marker) else ""
        // Do not include a success sentence or a receipt if the store could not save the file.
        val truthful = if (written.isError) {
            figures.replace(ReconcileReport.BLOCKS_HINT, "").trimEnd()
        } else {
            ReconcileReport.withoutWriteInstruction(figures).trimEnd()
        }
        // What the workbook holds, and that it is the deliverable. The sentence here used to read
        // "It holds the four sheets already; there is nothing to pass to write_file" - false twice
        // over (it holds seven now) and silent about where the file is, which is the moment a live
        // turn went looking for it, did not find it, and rebuilt it by hand.
        val handedOver = if (written.isError) "" else
            "\nThe workbook «$name» is the deliverable: it holds every sheet the skill's workpaper " +
                "has, and the request's own sheets ahead of them. It is in this conversation's " +
                "files, and run_python can open it by that name from inputs/ - check its figures " +
                "there rather than writing a second workbook."
        return McpToolResult(
            truthful + "\n\n" + written.text + handedOver,
            written.isError,
            // The chat draws the file card from this id, so it never has to read the prose.
            artifactId = written.artifactId
        )
    }

    /**
     * The statement files the call names: `bank_files` when it lists them, otherwise `bank_file`,
     * which may still hold several names separated by a comma or a plus sign.
     */
    private fun bankNames(argumentsJson: String): List<String> {
        val listed = runCatching {
            val root = Json.parseToJsonElement(argumentsJson) as? JsonObject
            (root?.get("bank_files") as? JsonArray)?.mapNotNull { element ->
                (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
        if (!listed.isNullOrEmpty()) return listed
        val single = argument(argumentsJson, "bank_file").orEmpty()
        return single.split(",", "+")
            .map { it.trim() }
            .filter { it.isNotBlank() }
    }

    /** The attached file a name points at: the exact name first, then a unique part of it. */
    private fun find(files: FileRecordStore, name: String): FileRecord? {
        val wanted = name.trim()
        val ready = files.all()
        ready.firstOrNull { it.originalName.equals(wanted, ignoreCase = true) }?.let { return it }
        ready.firstOrNull { it.displayName.equals(wanted, ignoreCase = true) }?.let { return it }
        ready.firstOrNull {
            it.originalName.substringBeforeLast('.').equals(wanted, ignoreCase = true)
        }?.let { return it }
        return ready.filter {
            it.originalName.contains(wanted, ignoreCase = true) ||
                it.displayName.contains(wanted, ignoreCase = true)
        }.singleOrNull()
    }

    private fun notFound(files: FileRecordStore, name: String): String {
        val names = files.all().take(12).joinToString(", ") { "\"${it.originalName}\"" }
        return if (names.isEmpty()) {
            "There is no file called \"$name\" in the app yet. Attach the statement and the ledger " +
                "to this conversation first, then call reconcile_files with their names."
        } else {
            "There is no file called \"$name\". The files in the app are: $names."
        }
    }

    private fun unreadable(record: FileRecord): String = when {
        record.status == FileStatus.FAILED ->
            "The file \"${record.originalName}\" was not stored: ${record.failureReason}"
        record.storagePath.isBlank() -> "The file \"${record.originalName}\" has no stored bytes."
        else -> "The file \"${record.originalName}\" could not be read from the app's storage."
    }

    private fun bytesOf(record: FileRecord): ByteArray? {
        if (record.status != FileStatus.READY || record.storagePath.isBlank()) return null
        val file = File(record.storagePath)
        if (!file.isFile) return null
        if (file.length() > MAX_BYTES) return null
        return runCatching { file.readBytes() }.getOrNull()
    }

    private fun argument(argumentsJson: String, key: String): String? = runCatching {
        val element = Json.parseToJsonElement(argumentsJson)
        val value = (element as? JsonObject)?.get(key) as? JsonPrimitive
        value?.contentOrNull
    }.getOrNull()
}
