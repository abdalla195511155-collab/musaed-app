package dev.musaed.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Two keys, the first with no credit left, the second with plenty: the turn has to move to the
 * second one instead of failing, and the first has to be parked rather than retried a minute later.
 *
 * The distinction under test is the one a 429 alone cannot make. "Too many requests" clears by
 * itself and deserves a short cooldown; "quota exhausted" does not, and a key in that state that
 * keeps coming back to the front of the queue makes every turn wait for a failure first.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class KeyFailoverTest {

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
    private lateinit var chat: ChatRepository

    /** The app's rate-limit cooldown, restated here so the test states what it expects. */
    private val RATE_LIMIT_MINUTE = 60_000L

    private val firstKey = ApiKey(id = "k1", label = "A", apiKey = "sk-first")
    private val secondKey = ApiKey(id = "k2", label = "B", apiKey = "sk-second")

    private fun sse(vararg events: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "data: $it\n\n" })

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val base = server.url("/v1").toString()
        settings = SettingsStore(MemoryStorage(), FakeCrypto())
        settings.upsertKey(firstKey.copy(baseUrl = base))
        settings.upsertKey(secondKey.copy(baseUrl = base))
        settings.setActiveKey(firstKey.id)
        settings.setAutoFailover(true)

        val app = ApplicationProvider.getApplicationContext<Application>()
        val addOns = AddOnStore(app)
        chat = ChatRepository(
            context = app,
            client = OpenAiClient(),
            settings = settings,
            skills = SkillsRepository(app),
            addOns = addOns,
            mcp = McpRuntime(addOns, settings),
            projects = ProjectStore(app),
            audit = AuditStore(app)
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `an exhausted key is parked and the turn finishes on the next one`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val auth = request.getHeader("Authorization").orEmpty()
                return when {
                    auth.contains("sk-first") -> MockResponse()
                        .setResponseCode(429)
                        .setHeader("Content-Type", "application/json")
                        .setBody(
                            """{"error":{"message":"You exceeded your current quota, please check """ +
                                """your plan and billing details.","type":"insufficient_quota",""" +
                                """"code":"insufficient_quota"}}"""
                        )
                    auth.contains("sk-second") -> sse(
                        """{"choices":[{"delta":{"content":"تمت"}}]}""",
                        """{"choices":[{"delta":{"content":" المطابقة"}}]}""",
                        "[DONE]"
                    )
                    else -> MockResponse().setResponseCode(500).setBody("""{"error":"unexpected key"}""")
                }
            }
        }

        chat.send("طابق كشف البنك")

        // The turn finished, on the second key, with the second key's answer.
        val answer = chat.messages.value.last { it.role == ChatMessage.Role.ASSISTANT }
        assertEquals("تمت المطابقة", answer.content)
        assertEquals("B", answer.servedBy)
        assertTrue("the turn must not end in a failure: ${chat.status.value}", chat.status.value is ChatStatus.Idle)

        // The first key is parked as exhausted, not merely rate limited, and for longer than the
        // one-minute rate-limit cooldown: waiting a minute does not bring credit back.
        val health = settings.settings.value.keyHealth.getValue("k1")
        assertEquals("exhausted", health.status)
        assertTrue(
            "an exhausted key has to sit out more than the rate-limit minute",
            health.cooldownUntil > System.currentTimeMillis() + RATE_LIMIT_MINUTE
        )
        assertTrue("and the reason is kept", health.note.contains("quota"))

        // So the next turn goes straight to the key that works instead of failing on this one first.
        while (server.takeRequest(100, TimeUnit.MILLISECONDS) != null) { /* drain the first turn */ }
        chat.send("كمّل")
        val second = chat.messages.value.last { it.role == ChatMessage.Role.ASSISTANT }
        assertEquals("B", second.servedBy)
        val served = server.takeRequest(1, TimeUnit.SECONDS)
        assertNotNull(served)
        assertTrue(
            "the parked key must not be tried first again: ${served!!.getHeader("Authorization")}",
            served.getHeader("Authorization").orEmpty().contains("sk-second")
        )
    }

    @Test
    fun `a plain rate limit still gets the short cooldown, not the long park`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when {
                    request.getHeader("Authorization").orEmpty().contains("sk-first") -> MockResponse()
                        .setResponseCode(429)
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"error":{"message":"Rate limit reached for requests","type":"requests"}}""")
                    else -> sse("""{"choices":[{"delta":{"content":"ok"}}]}""", "[DONE]")
                }
        }

        chat.send("مرحبا")

        val health = settings.settings.value.keyHealth.getValue("k1")
        assertEquals("limited", health.status)
        assertTrue(
            "a momentary rate limit is a minute, not hours",
            health.cooldownUntil <= System.currentTimeMillis() + RATE_LIMIT_MINUTE + 5_000
        )
    }
}
