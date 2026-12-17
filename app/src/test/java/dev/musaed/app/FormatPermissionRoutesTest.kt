package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ArtifactWriter
import dev.musaed.app.data.scale.ScaleTools
import dev.musaed.app.data.scale.SourceFile
import dev.musaed.app.data.workpaper.SourcePopulation
import dev.musaed.app.data.workpaper.WorkpaperContracts
import dev.musaed.app.data.workpaper.WorkpaperFileGate
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The format permission, tested through each route that can write a file.
 *
 * A rule that holds on three of four routes is a bypass with extra steps, and this one did:
 * allowCsv reached run_python and write_query while write_file never saw it, and reconcile_files
 * never saw the turn's shape at all. Each test below goes through one route with a CSV the request
 * did not ask for. The assertion is that this route refuses it, not that the rule exists somewhere.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FormatPermissionRoutesTest {

    private fun store(): ArtifactStore =
        ArtifactStore(ApplicationProvider.getApplicationContext<Application>())

    private fun cacheDir(name: String): File =
        File(ApplicationProvider.getApplicationContext<Application>().cacheDir, name).apply { mkdirs() }

    private fun csvSource(): File = File(cacheDir("format-routes"), "statement.csv").apply {
        writeText("رقم الحركة,المبلغ,الحالة\n1,100.00,متطابقة\n2,200.00,غير متطابقة\n")
    }

    @Test
    fun `the write_file route refuses a CSV the request did not ask for`() {
        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.csv", "csv",
            "رقم الحركة,الحالة\n1,متطابقة\n",
            contract = WorkpaperContracts.of("reconciliation")
        )
        assertTrue("a CSV is not the workbook: ${result.text}", result.isError)
        assertTrue(
            "it says what the deliverable is: ${result.text}",
            result.text.contains("Excel workbook")
        )
    }

    @Test
    fun `a permitted CSV is measured as a table, not waved through for its format`() {
        // The permission says the request asked for a table, not that the figures stop being
        // checked. One row is not a workpaper, and the refusal is about the rows, not the format.
        val allowed = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.csv", "csv",
            "رقم الحركة,الحالة\n1,متطابقة\n",
            contract = WorkpaperContracts.of("reconciliation"),
            allowCsv = true
        )
        assertFalse(
            "the refusal is not about the format: ${allowed.text}",
            allowed.text.contains("Excel workbook")
        )
        assertTrue("it is measured as a table: ${allowed.text}", allowed.isError)
    }

    @Test
    fun `a permitted CSV carrying a tenth of the population is refused on its population`() {
        val body = buildString {
            appendLine("رقم الحركة,المبلغ,الحالة")
            repeat(12) { appendLine("${it + 1},100.00,متطابقة") }
        }
        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.csv", "csv", body,
            contract = WorkpaperContracts.of("reconciliation"),
            sources = listOf(
                SourcePopulation("statement.pdf", SourcePopulation.Kind.STATEMENT, 1500)
            ),
            allowCsv = true
        )
        assertTrue(
            "a short population is refused even when the format is allowed: ${result.text}",
            result.isError
        )
        assertTrue("it quotes the source's own count: ${result.text}", result.text.contains("1500"))
    }

    @Test
    fun `a permitted CSV with a short total is refused on its totals`() {
        val body = buildString {
            appendLine("م,التاريخ,مدين,دائن,الرصيد")
            repeat(30) { appendLine("${it + 1},2026-09-01,100.00,0.00,${(it + 1) * 100}.00") }
        }
        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.csv", "csv", body,
            contract = WorkpaperContracts.of("reconciliation"),
            sources = listOf(
                SourcePopulation(
                    name = "statement.pdf",
                    kind = SourcePopulation.Kind.STATEMENT,
                    rows = 30,
                    debitTotal = 5000.0
                )
            ),
            allowCsv = true
        )
        assertTrue("a short total is refused: ${result.text}", result.isError)
        assertTrue("the refusal names the total: ${result.text}", result.text.contains("debit total"))
    }

    @Test
    fun `the write_file route refuses a document where the skill owes a workbook`() {
        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.docx", "docx",
            "# التسوية البنكية\n- ورقة عمل\n",
            contract = WorkpaperContracts.of("reconciliation")
        )
        assertTrue("a document is not the workbook: ${result.text}", result.isError)
        assertTrue(result.text.contains("Excel workbook"))
    }

    @Test
    fun `the write_query route refuses a CSV the request did not ask for`() {
        val source = csvSource()
        val answer = ScaleTools.run(
            tool = ScaleTools.WRITE_QUERY,
            argumentsJson = """{"file":"statement.csv","name":"out.csv","format":"csv"}""",
            lookup = { name -> if (name == "statement.csv") SourceFile("statement.csv", source) else null },
            artifacts = { name, _, _ -> name },
            gate = { written, _ ->
                WorkpaperFileGate.problemsCsv(
                    WorkpaperContracts.of("reconciliation"), written, allowCsv = false
                )
            }
        )
        assertTrue("a CSV is not the workbook: ${answer.text}", answer.isError)
        assertTrue("it says why: ${answer.text}", answer.text.contains("CSV"))
    }

    @Test
    fun `the run_python route refuses a CSV the request did not ask for`() {
        // The route a script writes through: the file is measured where the script's output lands,
        // with the same permission the request gave. This is the function that route calls.
        val written = File(cacheDir("format-routes-python"), "statement_sep.csv").apply {
            writeText("رقم الحركة,الحالة\n1,متطابقة\n")
        }
        val refused = WorkpaperFileGate.problemsCsv(
            WorkpaperContracts.of("reconciliation"), written, allowCsv = false
        )
        assertTrue("a script's CSV is held to the permission too: $refused", refused.isNotEmpty())
        assertTrue(refused.first().contains("CSV"))
        val permitted = WorkpaperFileGate.problemsCsv(
            WorkpaperContracts.of("reconciliation"), written, allowCsv = true
        )
        assertFalse(
            "with the permission the refusal is not about the format: $permitted",
            permitted.any { it.contains("the request did not ask") }
        )
    }
}
