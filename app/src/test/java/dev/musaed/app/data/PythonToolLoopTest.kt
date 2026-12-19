package dev.musaed.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.python.CodeOutcome
import dev.musaed.app.data.python.CodeRequest
import dev.musaed.app.data.python.CodeRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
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
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * run_python inside a whole turn: the model writes code, reads what it printed, and takes the next
 * step from it, which is the shape Claude has and the shape this app was missing.
 *
 * The interpreter is faked, so this says nothing about Python. It says the turn is wired the way
 * the tool needs: the stdout reaches the model, the file the script wrote reaches Files, the code
 * reaches the audit row and the approval card, and a blocked tool never reaches the request.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PythonToolLoopTest {

    private class MemoryStorage : SettingsStorage {
        val values = mutableMapOf<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String): Boolean {
            values[key] = value
            return true
        }

        override fun remove(key: String): Boolean {
            values.remove(key)
            return true
        }

        override fun contains(key: String): Boolean = values.containsKey(key)
    }

    private class FakeCrypto : SettingsCrypto {
        override fun encrypt(plain: String): String? = "enc:" + plain.reversed()
        override fun decrypt(blob: String): String? =
            if (blob.startsWith("enc:")) blob.removePrefix("enc:").reversed() else null
    }

    /** The interpreter, answering with what a real one printed, and writing one file. */
    private class FakePython(private val stdout: String) : CodeRunner {
        val requests = mutableListOf<CodeRequest>()
        override fun run(request: CodeRequest): CodeOutcome {
            requests += request
            File(request.workDir, "outputs").mkdirs()
            File(request.workDir, "outputs/reconciliation.xlsx").writeBytes(ByteArray(4096))
            return CodeOutcome(stdout = stdout, durationMs = 900)
        }
    }

    private lateinit var server: MockWebServer
    private lateinit var settings: SettingsStore
    private lateinit var artifacts: ArtifactStore
    private val bodies = mutableListOf<String>()
    private val key = ApiKey(id = "k1", label = "A", apiKey = "sk-test")

    private fun sse(vararg events: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "data: $it\n\n" })

    private fun toolCall(id: String, name: String, arguments: String): MockResponse = sse(
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$id","function":{"name":"$name",""" +
            """"arguments":${quote(arguments)}}}]}}]}""",
        "[DONE]"
    )

    private fun answer(text: String): MockResponse = sse(
        """{"choices":[{"delta":{"content":${quote(text)}}}]}""",
        "[DONE]"
    )

    private fun quote(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun repository(
        runner: CodeRunner,
        ask: Boolean,
        approvalTimeoutMs: Long? = null
    ): ChatRepository {
        val app = ApplicationProvider.getApplicationContext<Application>()
        // «السماح للكل» off is what parks a call now: there is no approval surface to answer.
        settings.setAllowAllTools(!ask)
        val addOns = AddOnStore(app)
        artifacts = ArtifactStore(app)
        return ChatRepository(
            context = app,
            client = OpenAiClient(),
            settings = settings,
            skills = SkillsRepository(app),
            addOns = addOns,
            mcp = McpRuntime(addOns, settings),
            projects = ProjectStore(app),
            audit = AuditStore(app),
            artifacts = artifacts,
            fileRecords = FileRecordStore(app),
            codeRunner = runner,
            approvalTimeoutMs = approvalTimeoutMs ?: (10 * 60 * 1000L)
        )
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        settings = SettingsStore(MemoryStorage(), FakeCrypto())
        settings.upsertKey(key.copy(baseUrl = server.url("/v1").toString()))
        settings.setActiveKey(key.id)
        bodies.clear()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun script(vararg responses: () -> MockResponse) {
        val round = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                bodies += request.body.readUtf8()
                val index = round.getAndIncrement()
                return responses.getOrElse(index) { responses.last() }()
            }
        }
    }

    @Test
    fun `the model writes code, reads what it printed, and takes the next step from it`() = runBlocking {
        val python = FakePython("rows 314\nsum 3202412.8\ndifference 0.38")
        script(
            {
                toolCall(
                    "c1",
                    "musaed__run_python",
                    """{"code":"import openpyxl\nprint('rows 314')"}"""
                )
            },
            { answer("الفرق ٠٫٣٨ بس، والملف جاهز.") }
        )

        val chat = repository(python, ask = false)
        chat.send("طابق الكشف مع دفتر الأستاذ")

        assertEquals("one round of code, then the answer", 2, bodies.size)
        assertTrue(
            "the model saw what the script printed: ${bodies[1].takeLast(600)}",
            bodies[1].contains("rows 314")
        )
        assertTrue(
            "and it saw the file it now has",
            bodies[1].contains("reconciliation.xlsx")
        )

        // The model's code runs first. A second request is the app's own read-back of the workbook
        // it wrote - the check that counts numbers stored as text - and nothing else may run.
        assertEquals(
            "the model's code has to be what runs first: ${python.requests.map { it.code }}",
            "import openpyxl\nprint('rows 314')",
            python.requests.first().code
        )
        val extra = python.requests.drop(1)
        assertTrue(
            "only the app's own workbook read-back may run after the model's code, got " +
                extra.map { it.code.take(60) }.toString(),
            extra.all { it.code.contains("glob.glob('outputs/*.xlsx')") }
        )

        val step = chat.progress.value.steps.single { it.source == StepSource.TOOL }
        assertTrue("the panel names the step: ${step.title}", step.title.contains("بايثون"))
        assertEquals(StepStatus.DONE, step.status)

        val audit = AuditStore(ApplicationProvider.getApplicationContext()).entries.value
            .firstOrNull { it.tool == "run_python" }
        assertNotNull("every run leaves an audit row", audit)
        assertTrue("with the code in it", audit!!.argumentsJson.contains("import openpyxl"))

        val artifact = artifacts.artifacts.value.single { it.name == "reconciliation.xlsx" }
        assertEquals(4096L, artifact.sizeBytes)
    }

    @Test
    fun `a blocked run_python is never offered and a call to it is refused`() = runBlocking {
        settings.setToolPolicy("musaed__run_python", "block")
        script({ toolCall("c1", "musaed__run_python", """{"code":"print(1)"}""") }, { answer("مش هينفع.") })

        val chat = repository(FakePython("should not run"), ask = false)
        chat.send("شغّل كود")

        assertFalse(
            "a blocked tool must not be in the tools the model is offered",
            bodies.first().contains("\"musaed__run_python\"")
        )
        val toolTurn = chat.messages.value.last { it.role == ChatMessage.Role.TOOL }
        assertTrue(toolTurn.content, toolTurn.content.contains("blocked"))
    }

    // ------------------------------------------------------------------ the approval gate
    //
    // These three replace one test that asserted the opposite: «a python call is parked, not asked
    // about, while allow-all is off». That test was right about the code as it was and wrong about
    // the app: the card, the gate and the timeout were all built and nothing ever opened them. With
    // «السماح للكل» off a call that needs a yes now asks, so the old expectation is the bug.

    @Test
    fun `a python call asks, and runs only after yes`() = runBlocking {
        val python = FakePython("done")
        script(
            { toolCall("c1", "musaed__run_python", """{"code":"print('hello')"}""") },
            { answer("تم.") }
        )

        val chat = repository(python, ask = true)
        val turn = launch { chat.send("شغّل كود") }

        withTimeout(5_000) {
            while (chat.approval.value == null) delay(10)
        }
        assertEquals("musaed__run_python", chat.approval.value!!.tool)
        assertTrue(
            "the card shows the code itself: ${chat.approval.value!!.code}",
            chat.approval.value!!.code.contains("print('hello')")
        )
        assertTrue("nothing runs before the answer", python.requests.isEmpty())

        chat.resolveApproval(true)
        turn.join()

        assertEquals(
            "the model's code is what ran, and it ran after the yes",
            "print('hello')",
            python.requests.firstOrNull()?.code
        )
        assertEquals(
            "the audit row says the user approved it",
            "approved",
            AuditStore(ApplicationProvider.getApplicationContext()).entries.value
                .last { it.tool == "run_python" }.decision
        )
    }

    @Test
    fun `a python call does not run when the card is denied`() = runBlocking {
        val python = FakePython("done")
        script(
            { toolCall("c1", "musaed__run_python", """{"code":"print('nope')"}""") },
            { answer("ماشي.") }
        )

        val chat = repository(python, ask = true)
        val turn = launch { chat.send("شغّل كود") }

        withTimeout(5_000) {
            while (chat.approval.value == null) delay(10)
        }
        chat.resolveApproval(false)
        turn.join()

        assertTrue("a denied call runs nothing", python.requests.isEmpty())
        assertEquals(
            "the audit row says the user denied it",
            "deny",
            AuditStore(ApplicationProvider.getApplicationContext()).entries.value
                .last { it.tool == "run_python" }.decision
        )
        val told = chat.messages.value.last { it.role == ChatMessage.Role.TOOL }.content
        assertTrue("and the model is told it did not run: $told", told.contains("did not run"))
    }

    @Test
    fun `a card nobody answers times out, runs nothing, and the turn ends with an answer`() =
        runBlocking {
            val python = FakePython("done")
            script(
                { toolCall("c1", "musaed__run_python", """{"code":"print('timed out')"}""") },
                { answer("مش هينفع أكمل.") }
            )

            val chat = repository(python, ask = true, approvalTimeoutMs = 50)
            chat.send("شغّل كود")

            assertTrue("a timeout runs nothing", python.requests.isEmpty())
            assertEquals(
                "the row says nobody answered, not that the user refused",
                "no_answer",
                AuditStore(ApplicationProvider.getApplicationContext()).entries.value
                    .last { it.tool == "run_python" }.decision
            )
            assertEquals(
                "and the turn still ends with the model's answer",
                "مش هينفع أكمل.",
                chat.messages.value.last { it.role == ChatMessage.Role.ASSISTANT }.content
            )
        }
}
