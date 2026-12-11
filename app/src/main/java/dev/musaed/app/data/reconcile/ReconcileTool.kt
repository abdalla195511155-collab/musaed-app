package dev.musaed.app.data.reconcile

import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.FileStatus
import dev.musaed.app.data.McpTool
import dev.musaed.app.data.McpToolResult
import kotlinx.serialization.json.Json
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

    /** A tool of the app's own, sharing the built-in server name with [SkillFiles] and [ArtifactWriter]. */
    const val SERVER = "musaed"
    const val TOOL = "reconcile_files"

    /** The same ceiling the extractors work to: nothing larger is parsed in memory. */
    const val MAX_BYTES = 25 * 1024 * 1024

    val declaration = McpTool(
        name = TOOL,
        description = "Reconcile a bank statement against a ledger by matching rows on amount and " +
            "date. Both files must already be in the app's files (attached in this conversation). " +
            "Returns counts, opening and closing balances for each side, the difference, the " +
            "matched pairs, and both unmatched lists with the reason each row did not match, as " +
            "CSV blocks ready to pass to write_file. Matching is done here, in code: do not match " +
            "rows yourself, and do not claim a pair this tool did not return.",
        inputSchema = """{"type":"object","properties":{""" +
            """"bank_file":{"type":"string","description":"name of the statement file, as it was attached"},""" +
            """"ledger_file":{"type":"string","description":"name of the ledger or GL workbook"},""" +
            """"date_window_days":{"type":"integer","description":"how many days apart a pair may be, default 3"}},""" +
            """"required":["bank_file","ledger_file"]}""",
        readOnly = true
    )

    /** Runs the tool from the arguments the model sent, reading the two files from the app's own store. */
    fun run(files: FileRecordStore, argumentsJson: String): McpToolResult {
        val bankName = argument(argumentsJson, "bank_file")
        val ledgerName = argument(argumentsJson, "ledger_file")
        if (bankName.isNullOrBlank() || ledgerName.isNullOrBlank()) {
            return McpToolResult("reconcile_files needs bank_file and ledger_file.", true)
        }
        val window = argument(argumentsJson, "date_window_days")?.trim()?.toIntOrNull() ?: 3

        val bankRecord = find(files, bankName)
            ?: return McpToolResult(notFound(files, bankName), true)
        val ledgerRecord = find(files, ledgerName)
            ?: return McpToolResult(notFound(files, ledgerName), true)

        val bankBytes = bytesOf(bankRecord)
            ?: return McpToolResult(unreadable(bankRecord), true)
        val ledgerBytes = bytesOf(ledgerRecord)
            ?: return McpToolResult(unreadable(ledgerRecord), true)

        val outcome = ReconcileFiles.run(
            bankName = bankRecord.originalName,
            bankBytes = bankBytes,
            bankType = bankRecord.mime,
            ledgerName = ledgerRecord.originalName,
            ledgerBytes = ledgerBytes,
            ledgerType = ledgerRecord.mime,
            windowDays = window
        )
        return McpToolResult(outcome.text, outcome.failed)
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
