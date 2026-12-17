package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ArtifactWriter
import dev.musaed.app.data.ContentStore
import dev.musaed.app.data.FileIngestor
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.extract.WorkbookWriter
import dev.musaed.app.data.workpaper.SourceCounts
import dev.musaed.app.data.workpaper.SourcePopulation
import dev.musaed.app.data.workpaper.WorkpaperContracts
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The population, counted inside the period the work covers.
 *
 * The rule that blocked the stage all evening: a ledger file is the whole year, so a September
 * ledger sheet was refused for not being a year - "«المطابقة» has 1500 statement rows and the
 * source holds 3000". The statement says which period the reconciliation is for, so the ledger is
 * counted inside it; and when no period can be read, the refusal says the source was counted whole
 * rather than quietly choosing a number.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PopulationPeriodTest {

    private lateinit var dir: File
    private lateinit var records: FileRecordStore
    private lateinit var ingestor: FileIngestor
    private lateinit var artifacts: ArtifactStore

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        dir = File(app.cacheDir, "population-period").apply {
            deleteRecursively()
            mkdirs()
        }
        records = FileRecordStore(File(dir, "files.json"))
        ingestor = FileIngestor(records, ContentStore(File(dir, "store")))
        artifacts = ArtifactStore(app)
    }

    private fun ingest(name: String, bytes: ByteArray): FileRecord =
        ingestor.ingest(name, 0L) { ByteArrayInputStream(bytes) }

    /**
     * A statement covering September only: date, description, one amount column.
     *
     * One amount column on purpose. A statement workbook with two numeric columns also reads as a
     * ledger (a ledger needs a debit and a credit column), so the counting would classify it as
     * the ledger and the period would never be read - which is a weakness of the classifier, not
     * of the period rule, and it is recorded in the report.
     */
    private fun septemberStatement(rows: Int): ByteArray {
        val body = ArrayList<WorkbookWriter.Row>()
        repeat(rows) { i ->
            val day = (i % 28 + 1).toString().padStart(2, '0')
            body += WorkbookWriter.Row(
                listOf("2026-09-$day", "حركة $i", "100.00")
            )
        }
        val sheet = WorkbookWriter.Sheet(
            name = "كشف البنك",
            columns = listOf(
                WorkbookWriter.Column("التاريخ"),
                WorkbookWriter.Column("البيان"),
                WorkbookWriter.Column("المبلغ")
            ),
            rows = body
        )
        return WorkbookWriter.write(listOf(sheet))
    }

    /** A ledger for the whole year: [september] rows in September and [other] rows elsewhere. */
    private fun yearLedger(september: Int, other: Int): ByteArray {
        val body = ArrayList<WorkbookWriter.Row>()
        repeat(september) { i ->
            val day = (i % 28 + 1).toString().padStart(2, '0')
            body += WorkbookWriter.Row(listOf("2026-09-$day", "قيد سبتمبر", "100.00", "0.00"))
        }
        repeat(other) { i ->
            val month = (i % 8 + 1).toString().padStart(2, '0')
            body += WorkbookWriter.Row(listOf("2026-$month-15", "قيد", "100.00", "0.00"))
        }
        val sheet = WorkbookWriter.Sheet(
            name = "GL",
            columns = listOf(
                WorkbookWriter.Column("التاريخ"),
                WorkbookWriter.Column("البيان"),
                WorkbookWriter.Column("مدين"),
                WorkbookWriter.Column("دائن")
            ),
            rows = body
        )
        return WorkbookWriter.write(listOf(sheet))
    }

    private fun ledgerPopulation(): SourcePopulation? =
        SourceCounts.forSkill("reconciliation", records.all())
            .firstOrNull { it.kind == SourcePopulation.Kind.LEDGER }

    @Test
    fun `the ledger is counted inside the statement's period, not over the whole file`() {
        ingest("statement-september-2026.xlsx", septemberStatement(30))
        ingest("gl-2026.xlsx", yearLedger(september = 20, other = 60))

        val ledger = ledgerPopulation()
        assertNotNull("the ledger is counted", ledger)
        assertEquals("only September's postings are the population", 20, ledger!!.rows)
        assertNotNull("and the period it was counted over is recorded", ledger.period)
    }

    @Test
    fun `a September ledger sheet passes against the September count`() {
        ingest("statement-september-2026.xlsx", septemberStatement(30))
        ingest("gl-2026.xlsx", yearLedger(september = 20, other = 60))
        val sources = SourceCounts.forSkill("reconciliation", records.all())

        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.xlsx", "xlsx",
            workbook(statementRows = 30, ledgerRows = 20),
            contract = WorkpaperContracts.of("reconciliation"),
            sources = sources
        )
        assertFalse(
            "a complete September ledger is not short of a year: ${result.text}",
            result.text.contains("«دفتر الأستاذ» has")
        )
    }

    @Test
    fun `a short September ledger sheet is refused with September's count, not the year's`() {
        ingest("statement-september-2026.xlsx", septemberStatement(30))
        ingest("gl-2026.xlsx", yearLedger(september = 20, other = 60))
        val sources = SourceCounts.forSkill("reconciliation", records.all())

        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.xlsx", "xlsx",
            workbook(statementRows = 30, ledgerRows = 5),
            contract = WorkpaperContracts.of("reconciliation"),
            sources = sources
        )
        assertTrue("the short ledger sheet is refused: ${result.text}", result.isError)
        assertTrue("it names the ledger sheet: ${result.text}", result.text.contains("«دفتر الأستاذ»"))
        assertTrue("and quotes September's count: ${result.text}", result.text.contains("holds 20"))
        assertFalse(
            "not the whole year's: ${result.text}",
            result.text.contains("holds 80")
        )
    }

    @Test
    fun `with no period to read, the whole source is counted and the refusal says so`() {
        // No statement in hand: the ledger is counted whole, and the message says that rather
        // than leaving the reader to think the number was narrowed.
        ingest("gl-2026.xlsx", yearLedger(september = 20, other = 60))
        val ledger = ledgerPopulation()
        assertNotNull("the ledger is counted", ledger)
        assertEquals("the whole file", 80, ledger!!.rows)
        assertNull("and no period is claimed", ledger.period)

        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.xlsx", "xlsx",
            workbook(statementRows = 30, ledgerRows = 5),
            contract = WorkpaperContracts.of("reconciliation"),
            sources = SourceCounts.forSkill("reconciliation", records.all())
        )
        assertTrue("the short ledger sheet is refused: ${result.text}", result.isError)
        assertTrue(
            "and the message says the source was counted whole: ${result.text}",
            result.text.contains("counted whole")
        )
    }

    private fun store(): ArtifactStore = artifacts

    private fun workbook(statementRows: Int, ledgerRows: Int): String = buildString {
        // The skill's four sheets, in its order, so the only thing under test here is the
        // population: a workbook refused for a missing sheet would hide the rule being measured.
        appendLine("## التسوية البنكية")
        appendLine("البند,حسب البنك,حسب الدفتر")
        appendLine("الرصيد الافتتاحي,1000.00,1000.00")
        appendLine("الحركة,3000.00,3000.00")
        appendLine("الفرق,0.00,0.00")
        appendLine("## دفتر الأستاذ")
        appendLine("التاريخ,البيان,مدين,دائن,الحالة")
        repeat(ledgerRows) { i ->
            val day = (i % 28 + 1).toString().padStart(2, '0')
            appendLine("2026-09-$day,قيد,100.00,0.00,مطابق")
        }
        appendLine("## كشف البنك")
        appendLine("التاريخ,البيان,المبلغ,الرصيد")
        repeat(statementRows) { i ->
            val day = (i % 28 + 1).toString().padStart(2, '0')
            appendLine("2026-09-$day,حركة $i,100.00,${(i + 1) * 100}.00")
        }
        appendLine("## المطابقة اليومية")
        appendLine("اليوم,المطابق,غير المطابق")
        appendLine("2026-09-01,10,2")
        appendLine("2026-09-02,8,1")
        appendLine("2026-09-03,5,0")
    }
}
