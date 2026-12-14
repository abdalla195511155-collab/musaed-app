package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.ChatStatus
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.OpenAiClient
import dev.musaed.app.data.ProjectStore
import dev.musaed.app.data.Provider
import dev.musaed.app.data.SettingsCrypto
import dev.musaed.app.data.SettingsStorage
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.SkillsRepository
import java.util.concurrent.atomic.AtomicInteger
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
 * A reply that ran out of output tokens is asked to carry on, twice at most.
 *
 * The live journal-entry run of 14 December ended here: the model read both files, ran a script,
 * then spent its next reply on prose until the provider stopped it at 8,192 tokens. The app said
 * the answer was cut and ended the turn, which was honest and useless - the artifact was still
 * unwritten. These tests drive the real send path against a real server and assert that the
 * second request happens, that the two halves are joined into one answer, that the cap is hard,
 * and that a cut tool call is still never continued.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TruncatedContinuationTest {

    private lateinit var server: MockWebServer
    private lateinit var chat: ChatRepository
    private lateinit var settings: SettingsStore
    private val requests = AtomicInteger(0)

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

    private fun text(t: String): String =
        """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"$t"}}"""
    private val cut = """{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}"""
    private val done = """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}"""

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val context = ApplicationProvider.getApplicationContext<Application>()
        settings = SettingsStore(MemoryStorage(), FakeCrypto())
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
    fun `a reply cut with no tool call is asked to carry on and the halves are joined`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return if (requests.incrementAndGet() == 1) {
                    sse(text("الشيت فيه 21 صف"), cut)
                } else {
                    sse(text("، والإجمالي 3,905.23."), done)
                }
            }
        }

        chat.send("اعمل قيد اليومية")

        assertEquals("one cut reply is continued exactly once", 2, requests.get())
        val answer = chat.messages.value.last { it.role == ChatMessage.Role.ASSISTANT }
        assertTrue(
            "the second half is appended to the first, in one answer",
            answer.content.contains("21 صف") && answer.content.contains("3,905.23")
        )
        assertTrue("and the answer is not marked as cut", answer.error.isNullOrEmpty())
        assertFalse("nothing is left streaming", answer.streaming)
    }

    @Test
    fun `the continuation sees the half written answer and is told not to repeat it`() = runBlocking {
        val bodies = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                bodies += request.body.readUtf8()
                return if (requests.incrementAndGet() == 1) {
                    sse(text("الخطة هي"), cut)
                } else {
                    sse(text(" أن نفتح الملف."), done)
                }
            }
        }

        chat.send("اكتب لي خطة")

        assertEquals(2, bodies.size)
        assertTrue(
            "the second request carries the words that already arrived",
            bodies[1].contains("الخطة هي")
        )
        assertTrue(
            "and tells the model to continue rather than start again",
            bodies[1].contains("Continue from the exact point where it stopped")
        )
    }

    @Test
    fun `the cap is two continuations and the notice is the fallback`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.incrementAndGet()
                return sse(text("و"), cut)
            }
        }

        chat.send("اعمل قيد اليومية")

        assertEquals("the first reply plus exactly two continuations", 3, requests.get())
        val answer = chat.messages.value.last { it.role == ChatMessage.Role.ASSISTANT }
        assertTrue(
            "the user is told the answer stopped short",
            answer.error.orEmpty().contains("اتقطع")
        )
        assertTrue(
            "the notice is the record and the status does not repeat it",
            chat.status.value is ChatStatus.Idle
        )
        assertFalse(answer.streaming)
    }

    @Test
    fun `a cut tool call is never continued`() = runBlocking {
        val bodies = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                bodies += request.body.readUtf8()
                return if (requests.incrementAndGet() == 1) {
                    sse(
                        """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"toolu_1","name":"write_file"}}""",
                        """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"path\":\"notes.md\",\"content\":\"line one"}}""",
                        cut
                    )
                } else {
                    sse(text("تعذر الكتابة."), done)
                }
            }
        }

        chat.send("اكتب لي notes.md")

        // The argument has to be genuinely cut, as the provider cuts it: valid-but-incomplete
        // JSON would run the tool and this test would then be asserting the wrong thing.
        assertTrue(
            "a cut tool call is never asked to carry on: half an argument is not an instruction",
            bodies.none { it.contains("Continue from the exact point where it stopped") }
        )
        assertTrue(
            "a half call must not run",
            chat.messages.value.none { it.role == ChatMessage.Role.TOOL }
        )
        val answer = chat.messages.value.firstOrNull { it.error.orEmpty().contains("write_file") }
        assertTrue(
            "the user is told which call was cut",
            answer != null
        )
    }

    @Test
    fun `a continuation that leads to a tool call does not make the round after it a continuation`() = runBlocking {
        val bodies = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                bodies += request.body.readUtf8()
                return when (requests.incrementAndGet()) {
                    1 -> sse(text("الخطة هي"), cut)
                    // The continuation does what it was told: it asks for a tool instead of
                    // writing more prose. The name is unqualified on purpose, so the call comes
                    // back as an unknown tool and the round ends without waiting on an approval.
                    // What this test is about is the round after it, not the tool.
                    2 -> sse(
                        """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"toolu_1","name":"write_file"}}""",
                        """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"path\":\"notes.md\",\"content\":\"x\"}"}}""",
                        done
                    )
                    else -> sse(text("تم."), done)
                }
            }
        }

        chat.send("اعمل قيد اليومية")

        assertEquals(3, bodies.size)
        assertTrue(
            "the continuation itself is told to carry on",
            bodies[1].contains("Continue from the exact point where it stopped")
        )
        assertFalse(
            "the round after a tool call was not cut, so it is not told its last reply was cut",
            bodies[2].contains("Continue from the exact point where it stopped")
        )
        assertFalse(
            "and no empty assistant turn goes on the wire: Anthropic rejects an empty text block",
            bodies[2].contains("\"role\":\"assistant\",\"content\":\"\"")
        )
    }

    @Test
    fun `the cap of two belongs to the turn, not to the key, so a failover does not refill it`() = runBlocking {
        // A turn that fails over to a second key must not get a second pair of continuations.
        // The cap is what bounds what a talking model costs the owner, and a per-key counter
        // multiplies it by the number of keys the owner has.
        val backup = MockWebServer()
        backup.start()
        try {
            settings.upsertKey(
                ApiKey(
                    id = "k2",
                    label = "Backup",
                    apiKey = "sk-test-2",
                    model = "claude-sonnet-4-5",
                    baseUrl = backup.url("/v1").toString(),
                    provider = Provider.ANTHROPIC
                )
            )
            val firstKeyHits = AtomicInteger(0)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    // One cut, then the key itself dies. No text arrived from this key, so the
                    // turn is allowed to fail over to the backup.
                    return if (firstKeyHits.incrementAndGet() == 1) {
                        sse(cut)
                    } else {
                        MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad key"}}""")
                    }
                }
            }
            val backupHits = AtomicInteger(0)
            backup.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    backupHits.incrementAndGet()
                    return sse(cut)
                }
            }

            chat.send("اعمل قيد اليومية")

            assertEquals(
                "the first key: one cut, then the failure that moves the turn on",
                2,
                firstKeyHits.get()
            )
            assertEquals(
                "the backup carries the rest of the same turn under the same cap of two",
                2,
                backupHits.get()
            )
        } finally {
            backup.shutdown()
        }
    }
}
