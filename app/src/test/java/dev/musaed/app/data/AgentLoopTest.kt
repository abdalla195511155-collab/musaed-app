package dev.musaed.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * The turn loop, on the JVM, against a real HTTP server.
 *
 * What is under test is the shape of a turn, not a provider: the model calls a tool, sees what came
 * back, and chooses the next step from it, for as many rounds as the work needs. The assertions are
 * made on the requests that actually arrived, so "the model saw the result" means the previous
 * tool's answer was in the body of the next request.
 *
 * The three endings are all tested, because a loop is only honest if the ends are: the model
 * answers, the round ceiling is reached, the time budget is reached. The last two must still end
 * with an answer and a reason on screen, never with a turn that simply stops.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AgentLoopTest {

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

    private lateinit var server: MockWebServer
    private lateinit var settings: SettingsStore
    private val bodies = mutableListOf<String>()

    private val key = ApiKey(id = "k1", label = "A", apiKey = "sk-test")

    private fun sse(vararg events: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "data: $it\n\n" })

    /** One assistant turn that asks for a tool. */
    private fun toolCall(id: String, name: String, arguments: String): MockResponse = sse(
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$id","function":{"name":"$name",""" +
            """"arguments":${quote(arguments)}}}]}}]}""",
        "[DONE]"
    )

    /** One assistant turn that answers in words. */
    private fun answer(text: String): MockResponse = sse(
        """{"choices":[{"delta":{"content":${quote(text)}}}]}""",
        "[DONE]"
    )

    private fun quote(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun repository(
        maxToolRounds: Int = 40,
        turnBudgetMs: Long = 20 * 60 * 1000L,
        clock: () -> Long = System::currentTimeMillis
    ): ChatRepository {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val addOns = AddOnStore(app)
        return ChatRepository(
            context = app,
            client = OpenAiClient(),
            settings = settings,
            skills = SkillsRepository(app),
            addOns = addOns,
            mcp = McpRuntime(addOns, settings),
            projects = ProjectStore(app),
            audit = AuditStore(app),
            maxToolRounds = maxToolRounds,
            turnBudgetMs = turnBudgetMs,
            clock = clock
        )
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val base = server.url("/v1").toString()
        settings = SettingsStore(MemoryStorage(), FakeCrypto())
        settings.upsertKey(key.copy(baseUrl = base))
        settings.setActiveKey(key.id)
        // These tests are about the shape of the loop, not about the approval card: with
        // confirmation on, a write tool parks the turn on a gate nothing answers, and every
        // test that calls one waits out the ten-minute approval timeout before it can assert.
        settings.setAllowAllTools(true)
        bodies.clear()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    /** A dispatcher that answers by round number and keeps every request body it was sent. */
    private fun script(vararg responses: () -> MockResponse) {
        val round = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                bodies += request.body.readUtf8()
                val index = round.getAndIncrement()
                val chosen = responses.getOrElse(index) { responses.last() }
                return chosen()
            }
        }
    }

    @Test
    fun `the model calls a tool, sees its result, and chooses the next step from it`() = runBlocking {
        val plan = """{"steps":[{"title":"اقرا الكشف","status":"running"},""" +
            """{"title":"طابق الصفوف","status":"pending"},{"title":"اكتب الملف","status":"pending"}]}"""
        script(
            { toolCall("c1", "musaed__plan_steps", plan) },
            {
                toolCall(
                    "c2",
                    "musaed__write_file",
                    """{"name":"matched.csv","format":"csv","content":"a,b\n1,2"}"""
                )
            },
            { answer("خلصت المطابقة.") }
        )

        val chat = repository()
        chat.send("طابق الكشف مع الدفتر")

        // Three requests: the plan, the file, then the answer. Each one after the first carried the
        // previous step's result, which is the whole point of the loop.
        assertEquals("one request per round", 3, bodies.size)
        assertTrue("the plan tool's answer went back to the model", bodies[1].contains("plan_steps:"))
        assertTrue(
            "the file the tool wrote is named in the next request",
            bodies[2].contains("matched.csv")
        )
        assertTrue("the model still had tools after a tool round", bodies[2].contains("\"tools\""))

        val last = chat.messages.value.last { it.role == ChatMessage.Role.ASSISTANT }
        assertEquals("خلصت المطابقة.", last.content)
        assertTrue("the turn ended clean", chat.status.value is ChatStatus.Idle)
    }

    @Test
    fun `the loop runs past six rounds, which is where it used to stop`() = runBlocking {
        val rounds = 9
        val scripted = Array<() -> MockResponse>(rounds) { index ->
            {
                toolCall(
                    "c$index",
                    "musaed__write_file",
                    """{"name":"step-$index.csv","format":"csv","content":"n\n$index"}"""
                )
            }
        } + arrayOf<() -> MockResponse>({ answer("خلصت بعد $rounds خطوة.") })
        script(*scripted)

        val chat = repository()
        chat.send("اكتب تسع ملفات")

        assertEquals("nine tool rounds and the closing answer", rounds + 1, bodies.size)
        val toolTurns = chat.messages.value.count { it.role == ChatMessage.Role.TOOL }
        assertEquals("every tool result is in the transcript", rounds, toolTurns)
        val last = chat.messages.value.last { it.role == ChatMessage.Role.ASSISTANT }
        assertTrue(last.content, last.content.contains("خلصت"))
    }

    @Test
    fun `the same failing call is said out loud and stops the tool work on the third`() = runBlocking {
        // The measured turn wrote the same failing script twelve, seven and four times. Here the
        // model repeats one call that cannot succeed, and the app has to notice: the second result
        // carries the note naming what to change, the third ends the tool work in words instead of
        // the round cap doing it silently.
        val repeated = """{"path":"لا-يوجد.md"}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                bodies += body
                return if (body.contains("\"tools\"")) {
                    toolCall("c-${bodies.size}", "musaed__read_skill_file", repeated)
                } else {
                    answer("وقفت باللي معايا.")
                }
            }
        }

        val chat = repository()
        chat.send("اقرا الملف ده")

        val toolResults = chat.messages.value.filter { it.role == ChatMessage.Role.TOOL }
        assertTrue("the call has to fail: ${toolResults.map { it.content }}",
            toolResults.all { it.content.contains("مش") || it.content.contains("not") || it.content.contains("no such") })
        assertTrue(
            "the first failure is just a failure: ${toolResults.first().content}",
            !toolResults.first().content.contains(RepeatGuard.NOTE)
        )
        assertTrue(
            "the second identical failure tells the model what to change",
            toolResults[1].content.contains(RepeatGuard.NOTE)
        )
        assertEquals("the third identical failure ends the tool work", 3, toolResults.size)

        val progress = chat.progress.value
        assertTrue(
            "the turn says why it stopped: ${progress.summary}",
            progress.summary.contains("نفس النداء فشل")
        )
        assertTrue(
            "the panel shows the repeat as it happens",
            progress.steps.any { it.title.contains("نفس النداء فشل") }
        )
        assertFalse(
            "the closing request must not offer tools",
            bodies.last().contains("\"tools\"")
        )
    }

    @Test
    fun `the round ceiling asks the model to close out instead of cutting the turn`() = runBlocking {
        script({ toolCall("c1", "musaed__write_file", """{"name":"a.csv","format":"csv","content":"x"}""") },
            { answer("قفلت باللي معايا.") })

        val chat = repository(maxToolRounds = 1)
        chat.send("لف كتير")

        assertEquals("one tool round, then one closing request", 2, bodies.size)
        assertFalse(
            "the closing request must not offer tools, or the model can loop again",
            bodies[1].contains("\"tools\"")
        )
        val last = chat.messages.value.last { it.role == ChatMessage.Role.ASSISTANT }
        assertEquals("قفلت باللي معايا.", last.content)

        val progress = chat.progress.value
        assertFalse("the panel settles", progress.running)
        assertTrue("the reason is on the panel: ${progress.summary}", progress.summary.contains("جولة"))
        assertTrue(
            "and in the transcript",
            chat.messages.value.any { it.role == ChatMessage.Role.SYSTEM && it.content.contains("جولة") }
        )
        assertTrue(
            "no step is left running once the turn is over",
            progress.steps.none { it.status == StepStatus.RUNNING }
        )
    }

    @Test
    fun `a closing call that fails still says what the turn produced`() = runBlocking {
        // The measured failure: the round cap was reached, the closing request was made with no
        // tools, and it failed - so the turn ended on «وقفت عند حد 40 جولة أدوات» and nothing else,
        // while a workbook the model had already written sat in Files. The app now says it itself.
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                bodies += body
                return if (body.contains("\"tools\"")) {
                    toolCall(
                        "c1",
                        "musaed__write_file",
                        """{"name":"خلاص","format":"csv","content":"a,b"}"""
                    )
                } else {
                    MockResponse().setResponseCode(500).setBody("""{"error":{"message":"boom"}}""")
                }
            }
        }

        val chat = repository(maxToolRounds = 1)
        chat.send("لف كتير")

        val last = chat.messages.value.last { it.role == ChatMessage.Role.ASSISTANT }
        assertTrue("the file it wrote is named: ${last.content}", last.content.contains("خلاص"))
        assertTrue("and the reason it stopped: ${last.content}", last.content.contains("جولة"))
        assertFalse("the closing request must not offer tools", bodies.last().contains("\"tools\""))
    }

    @Test
    fun `the time budget ends the turn the same way, with the reason visible`() = runBlocking {
        // Answers with a tool while tools are offered, and in words once they are taken away, which
        // is exactly what the closing round relies on.
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                bodies += body
                return if (body.contains("\"tools\"")) {
                    toolCall(
                        "c${bodies.size}",
                        "musaed__write_file",
                        """{"name":"a.csv","format":"csv","content":"x"}"""
                    )
                } else {
                    answer("وقفت وكتبت اللي خلص.")
                }
            }
        }

        // A clock that runs fast: every reading is a minute later than the one before.
        var ticks = 0L
        val chat = repository(turnBudgetMs = 90_000L, clock = { ticks; ticks += 60_000L; ticks })
        chat.send("مطابقة طويلة")

        val progress = chat.progress.value
        assertTrue("the budget has to be the stated reason: ${progress.summary}", progress.summary.contains("وقت"))
        assertTrue(
            "the closing request must not offer tools",
            bodies.last().contains("\"tools\"").not()
        )
        assertEquals(
            "the model still answered",
            "وقفت وكتبت اللي خلص.",
            chat.messages.value.last { it.role == ChatMessage.Role.ASSISTANT }.content
        )
        assertTrue(
            "and the turn did not end in a failure",
            chat.status.value is ChatStatus.Idle
        )
    }

    @Test
    fun `the panel names each step as it happens and settles to a summary`() = runBlocking {
        script(
            { toolCall("c1", "musaed__write_file", """{"name":"matched.csv","format":"csv","content":"a"}""") },
            { answer("تم.") }
        )

        val chat = repository()
        chat.send("اكتب الملف")

        val progress = chat.progress.value
        assertFalse(progress.running)
        assertTrue("a settled panel says what the turn did: ${progress.summary}", progress.summary.isNotBlank())
        val step = progress.steps.single { it.source == StepSource.TOOL }
        assertEquals("كتابة الملف · matched.csv", step.title)
        assertEquals(StepStatus.DONE, step.status)
        assertTrue(
            "the row says what the tool answered: ${step.detail}",
            step.detail.contains("matched") && step.detail.contains(".csv")
        )
        assertEquals(1, progress.toolCalls)
    }
}
