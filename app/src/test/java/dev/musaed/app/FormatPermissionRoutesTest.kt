package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ArtifactWriter
import dev.musaed.app.data.scale.ScaleTools
import dev.musaed.app.data.scale.SourceFile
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
    fun `the write_file route measures a CSV the request did ask for, and does not refuse it for being one`() {
        val allowed = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.csv", "csv",
            "رقم الحركة,الحالة\n1,متطابقة\n",
            contract = WorkpaperContracts.of("reconciliation"),
            allowCsv = true
        )
        assertFalse(
            "with the request's permission the format rule is not what stands in the way: ${allowed.text}",
            allowed.text.contains("Excel workbook")
        )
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
