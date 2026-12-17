package dev.musaed.app.data.workpaper

import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileStatus
import dev.musaed.app.data.extract.TextExtraction
import dev.musaed.app.data.reconcile.LedgerTableBuilder
import dev.musaed.app.data.reconcile.Money
import dev.musaed.app.data.reconcile.PdfStatement
import dev.musaed.app.data.reconcile.SpreadsheetStatement
import java.io.File

/**
 * How many rows the source documents actually hold, counted by the app rather than read off a
 * summary cell the model wrote.
 *
 * This exists because of a run that produced a workbook which looked finished and was wrong: the
 * model decided the ledger was one account, took 115 of the 1,350 postings in the period, and the
 * statement totals came out exact because the statement side was whole. Nothing in the shape
 * contract could see it - the four sheets were there, the rows added up, the check row was there -
 * because a shape says how a workpaper is arranged, not that it covers the population it claims.
 *
 * So the population is counted here, from the same extractors the reconciliation tool uses, and a
 * workbook whose population sheet is short is refused with both numbers quoted back to the model.
 */
data class SourcePopulation(
    /** The file the rows were counted in, as the user attached it. */
    val name: String,
    /** What the rows are. */
    val kind: Kind,
    /** How many rows the app itself counted. */
    val rows: Int,
    /** What the source's debit column adds up to, when the source has one. */
    val debitTotal: Double? = null,
    /** What the source's credit column adds up to, when the source has one. */
    val creditTotal: Double? = null,
    /**
     * The date range the rows were counted over, when one was applied.
     *
     * Null means the whole file was counted. For a ledger that matters: the file is often the
     * whole year, and a September sheet is not short of a year. When the period could not be read
     * the refusal says the source was counted whole, rather than quietly choosing one.
     */
    val period: String? = null
) {
    enum class Kind {
        /** The postings of a ledger or GL export. */
        LEDGER,

        /** The movements of a bank statement. */
        STATEMENT,

        /** The lines of an expense or budget sheet. */
        EXPENSE
    }
}

/**
 * Reads the conversation's files and counts what they hold, for the skills whose workbook claims to
 * cover a population.
 *
 * Only the two skills whose source is a table are counted. A skill whose deliverable is a memo, a
 * matrix or a dashboard has no population to be short of, and pretending otherwise would refuse
 * correct work - so those get no rule at all rather than a rule that always passes.
 */
object SourceCounts {

    /** The same ceiling the extractors work to: nothing larger is parsed in memory. */
    private const val MAX_BYTES = 25L * 1024 * 1024

    /**
     * The months the work covers, taken from the statement's own dates.
     *
     * A ledger file is usually the whole year. Comparing a September sheet to a year of postings
     * refuses a correct September ledger, which is exactly what happened: a 1,350-row September
     * ledger sheet was refused against 3,000 postings. The statement says which period the
     * reconciliation is for, so the ledger is counted inside it.
     */
    private fun statementPeriod(records: List<FileRecord>): Pair<String, String>? {
        var from: String? = null
        var to: String? = null
        for (record in records) {
            if (record.status != FileStatus.READY) continue
            val bytes = bytesOf(record) ?: continue
            val extraction = runCatching {
                TextExtraction.extract(bytes, record.mime, record.originalName)
            }.getOrNull() ?: continue
            if (!extraction.isUsable) continue
            val isPdf = record.mime.contains("pdf", ignoreCase = true) ||
                record.originalName.endsWith(".pdf", ignoreCase = true)
            val dates = if (isPdf) {
                runCatching { PdfStatement.build(extraction) }.getOrNull()
                    ?.rows?.map { it.date }
            } else {
                // A workbook that reads as a ledger is the ledger, whatever else it could be read
                // as. Reading it as a statement here gave the period the ledger's own span, so the
                // filter kept every row and the period looked like the whole year.
                val asLedger = runCatching { LedgerTableBuilder.build(extraction) }.getOrNull()
                if (asLedger != null && asLedger.rows.isNotEmpty()) null
                else runCatching { SpreadsheetStatement.build(extraction) }.getOrNull()
                    ?.rows?.map { it.date }
            } ?: continue
            val usable = dates.filter { it.length >= 10 }.sorted()
            if (usable.isEmpty()) continue
            if (from == null || usable.first() < from) from = usable.first()
            if (to == null || usable.last() > to) to = usable.last()
        }
        val start = from ?: return null
        val end = to ?: return null
        return start to end
    }

    /**
     * The populations the app can count for a skill.
     *
     * Reconciliation reads a statement and a ledger, so each document is counted as what it is: a
     * PDF is the statement, a workbook is the ledger. Variance analysis reads one table, the
     * expense sheet. Everything else returns nothing, and the contract says so per skill.
     */
    fun forSkill(skill: String?, records: List<FileRecord>): List<SourcePopulation> {
        val name = skill?.trim()?.lowercase().orEmpty()
        if (name.isEmpty()) return emptyList()
        val reconciliation = "reconcil" in name || "تسوية" in name || "مطابق" in name
        val variance = "variance" in name || "تباين" in name || "انحراف" in name
        if (!reconciliation && !variance) return emptyList()
        val counted = ArrayList<SourcePopulation>()
        // The reconciliation's period is the statement's own date range. The ledger is the whole
        // year in one file, so counting every posting in it and comparing that to a September
        // sheet refuses a correct September ledger for not being a year. The statement says which
        // months the work covers; the ledger is counted inside them.
        // Two passes: the period comes from the statement, and the ledger may be listed first.
        val period = if (reconciliation) statementPeriod(records) else null
        for (record in records) {
            if (record.status != FileStatus.READY) continue
            val bytes = bytesOf(record) ?: continue
            val extraction = runCatching {
                TextExtraction.extract(bytes, record.mime, record.originalName)
            }.getOrNull() ?: continue
            if (!extraction.isUsable) continue
            val isPdf = record.mime.contains("pdf", ignoreCase = true) ||
                record.originalName.endsWith(".pdf", ignoreCase = true)
            if (reconciliation && isPdf) {
                val statement = runCatching { PdfStatement.build(extraction) }.getOrNull()
                if (statement != null && statement.rows.isNotEmpty()) {
                    counted += SourcePopulation(
                        name = record.originalName,
                        kind = SourcePopulation.Kind.STATEMENT,
                        rows = statement.rows.size,
                        debitTotal = statement.inTotal,
                        creditTotal = statement.outTotal
                    )
                }
                continue
            }
            if (reconciliation) {
                // A workbook is the ledger, which is what this file said it did and what the
                // reconciliation tool expects. It was tried the other way round, and a GL with a
                // date and debit/credit columns also reads as a "statement", so a 3,000-posting
                // ledger was counted as a statement of 3,000 rows and the statement population
                // rule anchored to it. A spreadsheet that is genuinely a statement is counted as
                // one only when it does not read as a ledger at all.
                val ledger = runCatching { LedgerTableBuilder.build(extraction) }.getOrNull()
                if (ledger != null && ledger.rows.isNotEmpty()) {
                    val inPeriod = period?.let { (from, to) ->
                        ledger.rows.filter { it.date >= from && it.date <= to }
                    } ?: ledger.rows
                    counted += SourcePopulation(
                        name = record.originalName,
                        kind = SourcePopulation.Kind.LEDGER,
                        rows = inPeriod.size,
                        debitTotal = Money.round2(inPeriod.sumOf { it.debit }),
                        creditTotal = Money.round2(inPeriod.sumOf { it.credit }),
                        period = period?.let { (from, to) -> "$from to $to" }
                    )
                    continue
                }
                val spreadsheetStatement = runCatching { SpreadsheetStatement.build(extraction) }.getOrNull()
                if (spreadsheetStatement != null && spreadsheetStatement.rows.isNotEmpty()) {
                    counted += SourcePopulation(
                        record.originalName,
                        SourcePopulation.Kind.STATEMENT,
                        spreadsheetStatement.rows.size
                    )
                }
                continue
            }
            if (variance) {
                val table = extraction.tables.firstOrNull() ?: continue
                if (table.rowCount > 0) {
                    counted += SourcePopulation(record.originalName, SourcePopulation.Kind.EXPENSE, table.rowCount)
                }
            }
        }
        return counted
    }

    private fun bytesOf(record: FileRecord): ByteArray? {
        if (record.storagePath.isBlank()) return null
        val file = File(record.storagePath)
        if (!file.isFile) return null
        if (file.length() > MAX_BYTES) return null
        return runCatching { file.readBytes() }.getOrNull()
    }
}
