package dev.musaed.app.data.python

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.ApprovalPreview
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.McpTool
import dev.musaed.app.data.ToolBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The run_python tool around the interpreter: what it mounts, what it keeps, what it refuses.
 *
 * The interpreter itself is faked here, so these run in milliseconds and say nothing about Python.
 * They are about the app's side of the contract, which is where a mistake would be invisible: a
 * file that is not mounted, an output that never reaches Files, a limit that is not applied.
 * The real interpreter on a real device is proven by the instrumented test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PythonToolTest {

    private lateinit var dir: File
    private lateinit var records: FileRecordStore
    private lateinit var artifacts: ArtifactStore

    private class FakeRunner(
        private val outcome: CodeOutcome = CodeOutcome(stdout = "ok"),
        private val effect: (CodeRequest) -> Unit = {}
    ) : CodeRunner {
        var last: CodeRequest? = null
        override fun run(request: CodeRequest): CodeOutcome {
            last = request
            effect(request)
            return outcome
        }
    }

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        dir = File(app.cacheDir, "python-tool-test").apply {
            deleteRecursively()
            mkdirs()
        }
        records = FileRecordStore(File(dir, "files.json"))
        artifacts = ArtifactStore(app)
    }

    private fun record(name: String, bytes: String): FileRecord {
        val stored = File(dir, "stored-" + name.replace('/', '_'))
        stored.writeText(bytes)
        return FileRecord(
            displayName = name.substringBeforeLast('.'),
            originalName = name,
            mime = "application/octet-stream",
            sizeBytes = stored.length(),
            sha256 = "x",
            storagePath = stored.absolutePath
        )
    }

    private fun run(arguments: String, runner: CodeRunner): dev.musaed.app.data.McpToolResult =
        PythonTool.run(
            files = records.all(),
            artifacts = artifacts,
            conversationId = "conv-1",
            argumentsJson = arguments,
            runner = runner,
            root = File(dir, "python")
        )

    private suspend fun runOffThread(
        arguments: String,
        runner: CodeRunner
    ): dev.musaed.app.data.McpToolResult =
        PythonTool.runOffThread(
            files = records.all(),
            artifacts = artifacts,
            conversationId = "conv-1",
            argumentsJson = arguments,
            runner = runner,
            root = File(dir, "python")
        )

    /**
     * The script must not run on the thread that asked for it. The turn asks from the main thread,
     * a script may hold the interpreter for five minutes, and a main thread waiting on an
     * interpreter delivers no taps: the card the turn is asking about cannot be answered and the
     * app looks stuck while it is only waiting. This is the shape that caught a live turn sitting
     * in RunningTool for ten minutes with nothing happening.
     */
    /**
     * A workbook whose figures are text is not a reconciliation: nothing in it can be added up.
     * The tool reads back what it wrote and says so in the same answer the model gets, while the
     * model can still fix the sheet.
     */
    @Test
    fun a_workbook_with_its_numbers_as_text_is_named_in_the_answer() {
        val twoStep = object : CodeRunner {
            override fun run(request: CodeRequest): CodeOutcome {
                if (request.code.contains("openpyxl.load_workbook")) {
                    return CodeOutcome(
                        stdout = "recon.xlsx: 1 sheet(s): Sheet1\n" +
                            "11 cell(s) hold a number as text, first at Sheet1!B2 = '846394.80'."
                    )
                }
                File(request.workDir, "outputs").mkdirs()
                File(request.workDir, "outputs/recon.xlsx").writeBytes(ByteArray(512) { 9 })
                return CodeOutcome(stdout = "wrote it")
            }
        }
        val result = run("""{"code":"open('outputs/recon.xlsx','wb').write(b'x')"}""", twoStep)
        assertTrue(
            "the answer has to name the text figures: ${result.text}",
            result.text.contains("11 cell(s) hold a number as text")
        )
        assertTrue(
            "the answer has to say how many sheets it wrote: ${result.text}",
            result.text.contains("1 sheet(s): Sheet1")
        )
    }

    @Test
    fun the_script_runs_off_the_thread_that_asked_for_it() {
        val caller = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            var askedOn = ""
            var ranOn = ""
            val runner = FakeRunner(CodeOutcome(stdout = "ok")) {
                ranOn = Thread.currentThread().name
            }
            runBlocking {
                withContext(caller) {
                    askedOn = Thread.currentThread().name
                    runOffThread("""{"code":"print(1)"}""", runner)
                }
            }
            assertNotEquals(
                "the script ran on the thread that asked for it, so a turn that asks blocks the app",
                askedOn,
                ranOn
            )
        } finally {
            caller.close()
        }
    }

    /**
     * The tool mounts what it is handed and nothing else.
     *
     * It used to mount the whole store, so every project and every other chat's documents were in
     * `inputs/` for any script that asked. The selection itself lives in `filesForConversation`
     * (and has its own test); this is the other half: a record outside the list stays out.
     */
    @Test
    fun `a file the caller did not pass is not in inputs`() {
        val mine = record("statement.pdf", "pdf bytes")
        val elsewhere = record("another-chat-tax.pdf", "not this conversation's")
        records.add(mine)
        records.add(elsewhere)

        var mounted: List<String> = emptyList()
        val runner = FakeRunner(CodeOutcome(stdout = "ok")) { request ->
            mounted = File(request.workDir, "inputs").listFiles()!!.map { it.name }.sorted()
        }

        val result = PythonTool.run(
            files = listOf(mine),
            artifacts = artifacts,
            conversationId = "conv-1",
            argumentsJson = """{"code":"print(1)"}""",
            runner = runner,
            root = File(dir, "python")
        )

        assertFalse(result.isError)
        assertEquals(listOf("statement.pdf"), mounted)
    }

    @Test
    fun `the conversation's files are mounted by name and what the script writes becomes a file`() {
        records.add(record("statement.pdf", "pdf bytes"))
        records.add(record("statement.pdf", "a second file with the same name"))
        records.add(record("gl.xlsx", "workbook bytes"))

        var mounted: List<String> = emptyList()
        val runner = FakeRunner(CodeOutcome(stdout = "rows 314\nsum 3202412.8", durationMs = 1200)) { request ->
            mounted = File(request.workDir, "inputs").listFiles()!!.map { it.name }.sorted()
            File(request.workDir, "outputs").mkdirs()
            File(request.workDir, "outputs/recon.xlsx").writeBytes(ByteArray(2048) { 7 })
        }

        val result = run("""{"code":"print(1)"}""", runner)

        assertFalse(result.isError)
        assertEquals(listOf("gl.xlsx", "statement-2.pdf", "statement.pdf"), mounted)
        assertTrue("the output is reported: ${result.text}", result.text.contains("recon.xlsx"))
        assertTrue("the stdout is reported", result.text.contains("rows 314"))

        val artifact = artifacts.artifacts.value.single { it.name == "recon.xlsx" }
        assertEquals(2048L, artifact.sizeBytes)
        assertEquals("conv-1", artifact.conversationId)
        assertEquals(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            artifact.mime
        )
        assertFalse("the run folder does not outlive the call", File(runner.last!!.workDir).exists())
    }

    @Test
    fun `a blank script is refused before anything is started`() {
        val runner = FakeRunner()
        val result = run("""{"code":"   "}""", runner)
        assertTrue(result.isError)
        assertTrue(result.text.contains("needs the code"))
        assertEquals("the interpreter is never asked to run nothing", null, runner.last)
    }

    @Test
    fun `the limits are the app's, not the model's`() {
        val runner = FakeRunner()
        run("""{"code":"print(1)","timeout_ms":9999999,"allow_network":true}""", runner)
        assertEquals(PythonTool.MAX_TIMEOUT_MS, runner.last!!.timeoutMs)
        assertEquals(PythonTool.MAX_OUTPUT_CHARS, runner.last!!.maxOutputChars)
        assertTrue("network is only on when the user allowed it", runner.last!!.allowNetwork)

        run("""{"code":"print(1)"}""", runner)
        assertEquals(PythonTool.DEFAULT_TIMEOUT_MS, runner.last!!.timeoutMs)
        assertFalse(runner.last!!.allowNetwork)
    }

    @Test
    fun `a script that failed comes back as an error with its traceback`() {
        val runner = FakeRunner(CodeOutcome(error = "Traceback (most recent call last):\nKeyError: 'amt'"))
        val result = run("""{"code":"raise KeyError('amt')"}""", runner)
        assertTrue(result.isError)
        assertTrue(result.text.contains("KeyError: 'amt'"))
    }

    @Test
    fun `Python that could not start is reported instead of looking like an empty answer`() {
        val runner = FakeRunner(CodeOutcome(failure = "The Python runtime did not start on this device"))
        val result = run("""{"code":"print(1)"}""", runner)
        assertTrue(result.isError)
        assertTrue(result.text.contains("did not start"))
    }

    @Test
    fun `a script past the size cap is refused with the reason`() {
        val code = "x = 1\n".repeat(PythonTool.MAX_CODE_CHARS)
        val result = run("""{"code":"$code"}""", FakeRunner())
        assertTrue(result.isError)
        assertTrue(result.text.contains("characters"))
    }

    @Test
    fun `the approval card shows the code itself`() {
        val code = "import openpyxl\nprint('rows')"
        val preview = ApprovalPreview.code("""{"code":"import openpyxl\nprint('rows')"}""")
        assertEquals(code, preview)
        assertTrue("a long script is cut, not summarised", ApprovalPreview.code(
            """{"code":${"\"" + "x".repeat(5000) + "\""}}"""
        ).endsWith("..."))
    }

    @Test
    fun `a blocked tool is not offered to the model at all`() {
        val tools: Map<String, List<McpTool>> = mapOf(
            PythonTool.SERVER to listOf(PythonTool.declaration)
        )
        val blocked = ToolBridge.offered(tools, mapOf("musaed__run_python" to "block"))
        assertTrue("a blocked tool must not reach the request", blocked.isEmpty())
        val allowed = ToolBridge.offered(tools, emptyMap())
        assertEquals(1, allowed[PythonTool.SERVER]!!.size)
    }
    /**
     * The workbook an earlier call wrote has to be openable by the next run.
     *
     * A live turn called reconcile_files, was told the name of the workbook, asked
     * os.path.exists() about it in run_python, got nothing back, and rebuilt the whole workbook by
     * hand beside the correct one. The artifact is this conversation's own file, and it belongs in
     * the run's inputs - nothing wider.
     */
    @Test
    fun the_conversations_own_workbook_is_in_the_runs_inputs() {
        artifacts.saveBytes(
            name = "reconciliation-bench-gl-2026.xlsx",
            kind = dev.musaed.app.data.ArtifactKind.DOCUMENT,
            mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            bytes = ByteArray(2048) { 7 },
            conversationId = "conv-1"
        )
        val seen = ArrayList<String>()
        val runner = FakeRunner(effect = { request ->
            File(request.workDir, "inputs").listFiles()?.forEach { seen += it.name }
        })
        val result = run("""{"code":"print(1)"}""", runner)
        assertTrue(
            "the workbook the app wrote is not in inputs/: $seen",
            seen.any { it.contains("reconciliation-bench-gl-2026.xlsx") }
        )
        assertTrue("the run says what it can open: ${result.text}",
            result.text.contains("reconciliation-bench-gl-2026.xlsx"))
    }

    /** Another conversation's workbook is not this run's to read. */
    @Test
    fun another_conversations_workbook_is_not_mounted() {
        artifacts.saveBytes(
            name = "someone-else.xlsx",
            kind = dev.musaed.app.data.ArtifactKind.DOCUMENT,
            mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            bytes = ByteArray(64) { 1 },
            conversationId = "conv-2"
        )
        val seen = ArrayList<String>()
        val runner = FakeRunner(effect = { request ->
            File(request.workDir, "inputs").listFiles()?.forEach { seen += it.name }
        })
        run("""{"code":"print(1)"}""", runner)
        assertFalse("another conversation's file must not be mounted: $seen",
            seen.any { it.contains("someone-else") })
    }

}
