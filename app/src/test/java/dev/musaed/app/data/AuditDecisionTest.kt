package dev.musaed.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.atomic.AtomicInteger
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The audit row's verdict, taken from the decision rather than from the answer's prose.
 *
 * The row used to be filled in by looking for the word "declined" in whatever the tool printed.
 * A blocked tool, a declined approval and an approval nobody answered all come back as text that
 * reads like an ordinary answer, so two of the three were written down as "allow" - calls that
 * never ran, recorded as if the user had let them run. These cases drive real turns and assert the
 * row says what actually happened, and says unknown when nothing decided.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AuditDecisionTest {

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
    private lateinit var audit: AuditStore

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

    private fun script(vararg responses: () -> MockResponse) {
        val round = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val index = round.getAndIncrement()
                return responses.getOrElse(index) { responses.last() }()
            }
        }
    }

    private fun repository(approvalTimeoutMs: Long = 10 * 60 * 1000L): ChatRepository {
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
            audit = audit,
            approvalTimeoutMs = approvalTimeoutMs
        )
    }

    private val writeCall = {
        toolCall("c1", "musaed__write_file", """{"name":"a.csv","format":"csv","content":"x"}""")
    }

    private fun row(tool: String = "write_file"): ToolCallEntry =
        audit.entries.value.last { it.tool == tool }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        settings = SettingsStore(MemoryStorage(), FakeCrypto())
        settings.upsertKey(key.copy(baseUrl = server.url("/v1").toString()))
        settings.setActiveKey(key.id)
        val app = ApplicationProvider.getApplicationContext<Application>()
        audit = AuditStore(app)
        audit.clear()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `a blocked tool is recorded as blocked, not as allowed`() = runBlocking {
        settings.setToolPolicy("musaed__write_file", "block")
        script(writeCall, { answer("مش هينفع.") })

        repository().send("اكتب ملف")

        val entry = row()
        assertEquals("a blocked call never ran", "blocked", entry.decision)
        assertNotEquals("and it is not written down as an allow", "allow", entry.decision)
        assertTrue("the row still says what came back", entry.result.contains("blocked"))
    }

    @Test
    fun `a parked call is recorded as deny`() = runBlocking {
        settings.setAllowAllTools(false)
        script(writeCall, { answer("طيب.") })

        repository().send("اكتب ملف")

        assertEquals("nothing ran, and the row says so", "deny", row().decision)
    }

    @Test
    fun `nothing ever waits for an answer`() = runBlocking {
        settings.setAllowAllTools(false)
        script(writeCall, { answer("مفيش رد.") })

        // The gate that used to hold a turn open for ten minutes is gone: the turn ends, and the
        // only trace is the parked call in the row.
        val chat = repository(approvalTimeoutMs = 150L)
        chat.send("اكتب ملف")

        assertNull("no approval surface exists to wait on", chat.approval.value)
        val entry = row()
        assertNotEquals("it is not written down as an allow", "allow", entry.decision)
        assertTrue("the tool did not run", entry.isError)
        assertTrue("and the result says why", entry.result.contains("السماح للكل"))
    }

    @Test
    fun `with allow-all on the call runs with no approval surface`() = runBlocking {
        settings.setAllowAllTools(true)
        script(writeCall, { answer("تم.") })

        val chat = repository()
        chat.send("اكتب ملف")

        assertNull("the chat never shows a permission surface", chat.approval.value)
        assertEquals("and the row records that it was allowed", "allow", row().decision)
    }

    @Test
    fun `a call that needed no prompt is recorded as allowed`() = runBlocking {
        settings.setAllowAllTools(true)
        script(writeCall, { answer("تم.") })

        repository().send("اكتب ملف")

        assertEquals("nothing asked, so nothing was approved", "allow", row().decision)
    }
}
