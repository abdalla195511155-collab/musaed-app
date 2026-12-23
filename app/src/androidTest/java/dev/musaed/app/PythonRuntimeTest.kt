package dev.musaed.app

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.python.PythonLibraries
import dev.musaed.app.data.python.PythonRuntime
import dev.musaed.app.data.python.PythonTool
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * CPython on the device, on the reconciliation fixtures.
 *
 * This is the measurement the whole design rests on: not that the packages resolve, but that
 * openpyxl, pdfplumber and pandas import and read the GL workbook and the two bank statements on
 * an Android runtime, and that a workbook written by openpyxl comes back out of the sandbox as a
 * file the user can open.
 *
 * The files come from the test APK's assets and are the synthetic fixtures
 * `.github/scripts/make-live-fixtures.py` writes: 314 GL postings under an opening balance row, and
 * a 63 page statement. The numbers asserted below are those fixtures' numbers, so a package that
 * stops reading a whole sheet or a whole PDF fails here instead of passing on a lucky first page.
 */
@RunWith(AndroidJUnit4::class)
class PythonRuntimeTest {

    private lateinit var app: Context
    private lateinit var dir: File
    private lateinit var records: FileRecordStore
    private lateinit var artifacts: ArtifactStore

    private val names = listOf(
        "gl-september-2026.xlsx",
        "statement-september-2026.pdf",
        "statement-august-september-2026.pdf"
    )

    /**
     * The model is told what this APK actually carries, and the list is the build's, not a copy.
     *
     * The manifest asset is written by the build from the same list the pip installs use; this
     * reads it back out of the packaged APK and checks the tool's own description carries every
     * name in it, so a build that drops a wheel cannot leave the model believing it is there.
     */
    @Test
    fun the_tool_names_every_library_the_apk_ships() {
        val shipped = PythonLibraries.shipped(app)
        assertTrue("the build wrote no python-libraries.txt into the APK", shipped.isNotEmpty())
        assertTrue("the manifest has fewer packages than the build installs", shipped.size >= 10)
        val description = PythonTool.declaration(app).description
        val unnamed = shipped.map { it.first }.filterNot { description.contains(it) }
        assertTrue("these ship but the model is not told: $unnamed", unnamed.isEmpty())
        assertTrue("the model must be told an import it does not have will fail", description.contains("no pip"))
    }

    @Before
    fun setUp() {
        app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        dir = File(app.cacheDir, "python-device-test").apply {
            deleteRecursively()
            mkdirs()
        }
        records = FileRecordStore(File(dir, "files.json"))
        artifacts = ArtifactStore(app)
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        for (name in names) {
            val stored = File(dir, name)
            assets.open(name).use { input ->
                stored.outputStream().use { output -> input.copyTo(output) }
            }
            records.add(
                FileRecord(
                    displayName = name.substringBeforeLast('.'),
                    originalName = name,
                    mime = if (name.endsWith(".pdf")) "application/pdf" else
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    sizeBytes = stored.length(),
                    sha256 = "test",
                    storagePath = stored.absolutePath
                )
            )
        }
    }

    private fun run(code: String, timeoutMs: Long = 120_000): dev.musaed.app.data.McpToolResult =
        runWith(PythonRuntime(app), code, timeoutMs)

    /** One runtime across several calls, which is how the app holds it. */
    private fun runWith(
        runner: dev.musaed.app.data.python.CodeRunner,
        code: String,
        timeoutMs: Long = 120_000
    ): dev.musaed.app.data.McpToolResult =
        PythonTool.run(
            files = records.all(),
            artifacts = artifacts,
            conversationId = "conv-device",
            argumentsJson = buildJsonObject {
                put("code", JsonPrimitive(code))
                put("timeout_ms", JsonPrimitive(timeoutMs))
            }.toString(),
            runner = runner,
            root = File(dir, "python")
        )

    @Test
    fun the_three_packages_read_his_real_files_on_the_device() {
        val result = run(
            """
            import sys, musaed, openpyxl, pdfplumber, pandas, numpy
            print("python", sys.version.split()[0])
            wb = openpyxl.load_workbook(musaed.path("gl-september-2026.xlsx"), data_only=True)
            rows = [r for r in wb.worksheets[0].iter_rows(min_row=2, values_only=True)]
            print("gl_sheets", len(wb.worksheets), "gl_rows", len(rows))
            frame = pandas.DataFrame([{"amount": r[4]} for r in rows if r[4] is not None])
            print("gl_sum", round(float(frame["amount"].sum()), 2), "n", len(frame))
            with pdfplumber.open(musaed.path("statement-september-2026.pdf")) as pdf:
                print("statement_pages", len(pdf.pages))
                text = pdf.pages[0].extract_text() or ""
                print("page1_chars", len(text))
            print("numpy", numpy.__version__, "pandas", pandas.__version__)
            """.trimIndent()
        )

        assertFalse("the run failed: ${result.text}", result.isError)
        assertTrue("the interpreter is CPython 3.12: ${result.text}", result.text.contains("python 3.12"))
        // 314 postings plus the opening balance row the fixture puts under the header.
        assertTrue("the GL workbook reads every row: ${result.text}", result.text.contains("gl_rows 315"))
        assertTrue("openpyxl sees one sheet", result.text.contains("gl_sheets 1"))
        assertTrue(
            "pandas sums the debit column: ${result.text}",
            result.text.contains("gl_sum 1224971.29")
        )
        assertTrue("pdfplumber sees 63 pages: ${result.text}", result.text.contains("statement_pages 63"))
        assertTrue("and extracts text from the first page", result.text.contains("page1_chars"))
    }

    /**
     * A run that ignores its deadline must never leave the next one waiting in silence. The
     * interpreter cannot always be interrupted, so the runtime keeps it busy until it unwinds and
     * refuses the next call in words; a second call started on top of a live interpreter waits on
     * the same interpreter with no deadline of its own, and a turn sits at RunningTool forever.
     */
    @Test
    fun a_run_that_ignores_its_deadline_never_leaves_the_next_one_waiting_in_silence() {
        val runtime = PythonRuntime(app)
        val first = runWith(runtime, "while True:\n    pass\n", timeoutMs = 3_000)
        assertTrue("a runaway script is an error: ${first.text}", first.isError)
        val second = runWith(runtime, "print('second run')", timeoutMs = 10_000)
        assertTrue(
            "the second run either ran or was refused in words, never left waiting: ${second.text}",
            second.text.contains("second run") || second.text.contains("has not finished")
        )
    }

    @Test
    fun a_workbook_written_by_the_script_lands_as_a_real_file() {
        val result = run(
            """
            import musaed, openpyxl
            book = openpyxl.Workbook()
            sheet = book.active
            sheet.title = "التسوية"
            sheet.append(["البند", "المبلغ"])
            sheet.append(["فرق الإقفال", 0.38])
            book.save(musaed.outputs_dir + "/device-reconciliation.xlsx")
            print("wrote it")
            """.trimIndent()
        )

        assertFalse("the run failed: ${result.text}", result.isError)
        assertTrue(result.text.contains("wrote it"))
        val artifact = artifacts.artifacts.value.firstOrNull { it.name == "device-reconciliation.xlsx" }
        assertTrue("the workbook is a file the user can open: ${result.text}", artifact != null)
        assertTrue("and it has bytes", artifact!!.sizeBytes > 4000)
        assertEquals(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            artifact.mime
        )
    }

    @Test
    fun a_runaway_loop_stops_at_its_deadline_instead_of_holding_the_phone() {
        val result = run("while True:\n    pass\n", timeoutMs = 3_000)
        assertTrue("a runaway script is an error: ${result.text}", result.isError)
        assertTrue("and says why: ${result.text}", result.text.contains("time limit"))
    }

    @Test
    fun there_is_no_network_unless_the_call_allowed_it() {
        val result = run(
            """
            import socket
            try:
                socket.create_connection(("example.com", 80), 2)
                print("connected")
            except OSError as failure:
                print("blocked:", failure)
            """.trimIndent()
        )
        assertTrue("the socket must be closed: ${result.text}", result.text.contains("blocked: network is off"))
    }

    /**
     * A path that is not there comes back as one line naming what to change.
     *
     * On a measured turn the same script was written twelve, seven and four times because each
     * failure arrived as a traceback the model re-read instead of a sentence saying which file was
     * missing and which ones exist. This is that sentence, and the traceback is cut to its tail.
     */
    @Test
    fun a_missing_file_is_one_line_naming_what_is_actually_there() {
        val result = run(
            """
            open("كشف-الحساب.pdf")
            """.trimIndent()
        )

        assertTrue("a missing file is an error: ${result.text}", result.isError)
        assertTrue(
            "the cause names the exception and the path: ${result.text}",
            result.text.contains("FileNotFoundError:") && result.text.contains("كشف-الحساب.pdf")
        )
        assertTrue(
            "the cause says a file that is really mounted: ${result.text}",
            result.text.contains("gl-september-2026.xlsx")
        )
        assertTrue(
            "the cause says where the working directory is: ${result.text}",
            result.text.contains("run folder")
        )
        assertFalse(
            "the whole traceback is not what the model needs: ${result.text}",
            result.text.contains("Traceback (most recent call last)")
        )
    }

    /** A column that is not in the file is named too, with what to do instead of guessing. */
    @Test
    fun a_column_that_is_not_there_says_to_print_the_header_first() {
        val result = run(
            """
            import pandas, musaed
            frame = pandas.read_excel(musaed.path("gl-september-2026.xlsx"), header=None)
            print(frame["البيان"].head())
            """.trimIndent()
        )

        assertTrue("a missing column is an error: ${result.text}", result.isError)
        assertTrue(
            "the cause names the column and what to do: ${result.text}",
            result.text.contains("KeyError") && result.text.contains("header row")
        )
    }
}
