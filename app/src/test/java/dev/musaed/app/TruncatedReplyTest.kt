package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.OpenAiClient
import dev.musaed.app.data.ProjectStore
import dev.musaed.app.data.Provider
import dev.musaed.app.data.SettingsCrypto
import dev.musaed.app.data.SettingsStorage
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.SkillsRepository
import java.util.concurrent.TimeUnit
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

/**
 * A reply the provider stopped at its output limit.
 *
 * The old path had no idea the answer was short: the words simply stopped, and a `write_file`
 * whose arguments were cut in half either never ran or ran on half a payload, with nothing on
 * screen saying the answer was incomplete. This drives a real turn through the real send path and
 * asserts the user is told, and that the half-written call did not run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TruncatedReplyTest {

    private lateinit var server: MockWebServer
    private lateinit var chat: ChatRepository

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

    private fun sse(vararg events: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "data: $it\n\n" })

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val context = ApplicationProvider.getApplicationContext<Application>()
        val settings = SettingsStore(MemoryStorage(), FakeCrypto())
        settings.upsertKey(
            ApiKey(
                id = "k1",
                label = "Provider",
                apiKey = "sk-test",
                model = "claude-sonnet-4-5",
                baseUrl = server.url("/v1").toString(),
                provider = Provider.ANTHROPIC
            )
        )
        settings.setActiveKey("k1")
        val addOns = AddOnStore(context)
        chat = ChatRepository(
            context = context,
            client = OpenAiClient(),
            settings = settings,
            skills = SkillsRepository(context),
            addOns = addOns,
            mcp = McpRuntime(addOns, settings),
            projects = ProjectStore(context),
            audit = AuditStore(context)
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `a reply cut inside write_file tells the user and runs nothing`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = sse(
                """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"toolu_1","name":"write_file"}}""",
                """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"path\":\"notes.md\",\"content\":\"line one"}}""",
                """{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}"""
            )
        }

        chat.send("اكتب لي notes.md")

        val answer = chat.messages.value.last { it.role == ChatMessage.Role.ASSISTANT }
        val error = answer.error.orEmpty()
        assertTrue("the user has to be told the answer stopped short", error.contains("اتقطع"))
        assertTrue("and which call was cut", error.contains("write_file"))
        assertFalse("nothing is left spinning", answer.streaming)

        // The half-written call was not handed to the tool runner, so there is no tool turn for it.
        assertTrue(
            "a half call must not run",
            chat.messages.value.none { it.role == ChatMessage.Role.TOOL }
        )
    }

    @Test
    fun `a reply cut at the limit is carried on instead of ending the turn`() = runBlocking {
        val bodies = mutableListOf<String>()
        var calls = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                calls++
                bodies += request.body.readUtf8()
                return if (calls == 1) {
                    sse(
                        """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"الخطة هي: أولاً"}}""",
                        """{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}"""
                    )
                } else {
                    sse(
                        """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":" نجمع الأرصدة، ثم نطابق."}}""",
                        """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}"""
                    )
                }
            }
        }

        chat.send("اكتب لي خطة")

        val answer = chat.messages.value.last { it.role == ChatMessage.Role.ASSISTANT }
        assertEquals("the turn asks again instead of giving up", 2, calls)
        assertTrue("what was written before the cut is kept", answer.content.contains("أولاً"))
        assertTrue("and the rest is added to it", answer.content.contains("نجمع الأرصدة"))
        assertTrue(
            "a reply that finished on the second try is not an error: ${answer.error}",
            answer.error.isNullOrBlank()
        )
        assertFalse("and the turn is done", answer.streaming)

        // The second request asks for more room than the first, which is what makes the retry a
        // recovery rather than the same cut again.
        val first = Regex("\"max_tokens\":(\\d+)").find(bodies.first())?.groupValues?.get(1)?.toInt()
        val second = Regex("\"max_tokens\":(\\d+)").find(bodies.last())?.groupValues?.get(1)?.toInt()
        assertTrue("both requests carry a ceiling", first != null && second != null)
        assertTrue("the continuation asks for more room: $first then $second", second!! > first!!)
    }

    @Test
    fun `a plain answer cut at the limit is marked incomplete`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = sse(
                """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"الخطة هي"}}""",
                """{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}"""
            )
        }

        chat.send("اكتب لي خطة")

        val answer = chat.messages.value.last { it.role == ChatMessage.Role.ASSISTANT }
        assertTrue("the words that arrived are kept", answer.content.contains("الخطة هي"))
        assertTrue("and the answer is marked as cut", answer.error.orEmpty().contains("اتقطع"))
    }
}
