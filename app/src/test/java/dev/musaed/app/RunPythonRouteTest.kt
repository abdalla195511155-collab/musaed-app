package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.extract.WorkbookWriter
import dev.musaed.app.data.python.CodeOutcome
import dev.musaed.app.data.python.CodeRequest
import dev.musaed.app.data.python.CodeRunner
import dev.musaed.app.data.python.PythonTool
import dev.musaed.app.data.scale.ScaleTools
import dev.musaed.app.data.scale.SourceFile
import dev.musaed.app.data.workpaper.WorkpaperContracts
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The run_python route, driven as a route rather than as the gate function it happens to call.
 *
 * The gap this closes: the format and shape rules were tested by calling the function the route's
 * outputs are measured by, which is not the same as proving the route wires it up. Here the tool
 * itself runs with a stub interpreter that writes a real file into the run folder the tool made, so
 * what is exercised is the actual path - the folder, the collection into the artifacts, the
 * measurement, and the read-back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RunPythonRouteTest {

    private lateinit var dir: File
    private lateinit var records: FileRecordStore
    private lateinit var artifacts: ArtifactStore

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        dir = File(app.cacheDir, "run-python-route").apply {
            deleteRecursively()
            mkdirs()
        }
        records = FileRecordStore(File(dir, "files.json"))
        artifacts = ArtifactStore(app)
    }

    /** The code the stub answers to: anything else, including the app's own workbook check. */
    private val write = "write the file"

    /** An interpreter that answers without one: it writes what a script would have written. */
    private fun runner(fileName: String, bytes: ByteArray) = object : CodeRunner {
        override fun run(request: CodeRequest): CodeOutcome {
            if (request.code != write) return CodeOutcome()
            val outputs = File(request.workDir, "outputs").apply { mkdirs() }
            File(outputs, fileName).writeBytes(bytes)
            return CodeOutcome(stdout = "wrote $fileName")
        }
    }

    private fun run(fileName: String, bytes: ByteArray, contract: Boolean, allowCsv: Boolean = false) =
        PythonTool.run(
            files = records.all(),
            artifacts = artifacts,
            conversationId = "chat-1",
            argumentsJson = """{"code":"$write"}""",
            runner = runner(fileName, bytes),
            root = File(dir, "python"),
            contract = if (contract) WorkpaperContracts.of("reconciliation") else null,
            allowCsv = allowCsv
        )

    private fun thinWorkbook(): ByteArray {
        val sheet = WorkbookWriter.Sheet(
            name = "statement_sep",
            columns = listOf(WorkbookWriter.Column("البند"), WorkbookWriter.Column("المبلغ")),
            rows = listOf(WorkbookWriter.Row(listOf("إيجار", "1000.00")))
        )
        return WorkbookWriter.write(listOf(sheet))
    }

    @Test
    fun `a CSV the request did not ask for is refused through the route itself`() {
        val result = run(
            "statement_sep.csv",
            "رقم الحركة,الحالة\n1,متطابقة\n".toByteArray(),
            contract = true
        )
        assertTrue("the route refuses it: ${result.text.takeLast(900)}", result.isError)
        assertTrue("and says why: ${result.text.takeLast(900)}", result.text.contains("CSV"))
    }

    @Test
    fun `a workbook that is not the workpaper is measured and refused through the route`() {
        val result = run("statement_sep.xlsx", thinWorkbook(), contract = true)
        assertTrue("the route measures it: ${result.text.takeLast(900)}", result.isError)
        assertTrue(
            "and names the sheet the skill needs: ${result.text.takeLast(900)}",
            result.text.contains("التسوية البنكية")
        )
    }

    @Test
    fun `a file a script wrote is collected, then read back through the scale tools`() {
        // Create, read, verify: the chain that was broken when read_rows could not see a file the
        // script itself had written. No skill is in play here, so the file is collected as it is.
        val csv = "رقم الحركة,المبلغ,الحالة\n1,100.00,متطابقة\n2,200.00,غير متطابقة\n"
        val result = run("statement_sep.csv", csv.toByteArray(), contract = false)
        assertFalse("the route writes: ${result.text.takeLast(900)}", result.isError)

        val artifact = artifacts.artifacts.value.firstOrNull { it.name == "statement_sep.csv" }
        assertNotNull("the file is in the app's outputs: ${result.text.takeLast(400)}", artifact)
        val onDisk = artifacts.fileFor(artifact!!)
        assertNotNull("and it has bytes on disk", onDisk)

        // The same lookup the app's tools use: this conversation's own outputs, by name.
        val answer = ScaleTools.run(
            tool = ScaleTools.READ_ROWS,
            argumentsJson = """{"file":"statement_sep.csv"}""",
            lookup = { name ->
                artifacts.artifacts.value
                    .firstOrNull { it.conversationId == "chat-1" && it.name == name }
                    ?.let { found -> artifacts.fileFor(found)?.let { SourceFile(found.name, it) } }
            },
            artifacts = { name, _, _ -> name }
        )
        assertFalse("the rows can be read back: ${answer.text}", answer.isError)
        assertTrue("and they are the rows that were written: ${answer.text}", answer.text.contains("100.00"))
        assertTrue(answer.text.contains("200.00"))
    }
}
