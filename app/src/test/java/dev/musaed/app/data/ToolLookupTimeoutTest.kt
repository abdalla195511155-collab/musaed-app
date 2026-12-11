package dev.musaed.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A connector that does not answer must not turn into a quiet "there are no tools".
 *
 * The lookup is capped so a slow server cannot hold up the first token. The cap used to produce an
 * empty map and nothing else: the model answered as if it had looked and found nothing, and the
 * user was told nothing, so an answer that needed their connector came back as a guess. Now the
 * turn knows, says so in the transcript, and the system prompt tells the model not to pretend.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ToolLookupTimeoutTest {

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

    private lateinit var provider: MockWebServer
    private lateinit var connector: MockWebServer
    private lateinit var settings: SettingsStore

    @Before
    fun setUp() {
        provider = MockWebServer().apply { start() }
        connector = MockWebServer().apply { start() }
        // A server that accepts the connection and never answers: exactly what the cap is for.
        connector.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        settings = SettingsStore(MemoryStorage(), FakeCrypto())
        settings.upsertKey(
            ApiKey(
                id = "k1",
                label = "Provider",
                apiKey = "sk-test",
                baseUrl = provider.url("/v1").toString()
            )
        )
        settings.setActiveKey("k1")
        settings.addMcpServer(
            McpServer(id = "slow", name = "slow", url = connector.url("/mcp").toString())
        )
    }

    @After
    fun tearDown() {
        provider.shutdown()
        connector.shutdown()
    }

    private fun repository(): ChatRepository {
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
            // The real wait is eight seconds; the test only needs to know the cap is applied.
            toolLookupTimeoutMs = 150L
        )
    }

    @Test
    fun `a connector that does not answer is reported instead of looking like no tools`() = runBlocking {
        provider.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody("""data: {"choices":[{"delta":{"content":"تم"}}]}""" + "\n\ndata: [DONE]\n\n")
        )

        val chat = repository()
        chat.send("دوّر على فاتورة الشهر")

        val request = provider.takeRequest(10, TimeUnit.SECONDS)
        assertNotNull("the turn still has to reach the provider", request)
        val body = request!!.body.readUtf8()

        assertTrue(
            "the model has to be told its connector tools are missing: $body",
            body.contains("Connector tools unavailable")
        )
        assertFalse(
            "the connector's tools must not be offered as if they had listed",
            body.contains("slow__")
        )
        assertTrue(
            "the app's own tools are still offered",
            body.contains("musaed__write_file")
        )

        val told = chat.messages.value.filter { it.role == ChatMessage.Role.SYSTEM }
        assertTrue(
            "the user has to see why the connector was not used",
            told.any { it.content.contains("مش ردّت") }
        )
        assertTrue(
            "and which connector it was, or there is nothing to go and fix: $told",
            told.any { it.content.contains("slow") }
        )
        assertEquals(
            "and the turn still answers",
            "تم",
            chat.messages.value.last { it.role == ChatMessage.Role.ASSISTANT }.content
        )
    }

    @Test
    fun `with no connectors configured the cap is not an error`() = runBlocking {
        settings.removeMcpServer("slow")
        provider.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody("""data: {"choices":[{"delta":{"content":"أهلاً"}}]}""" + "\n\ndata: [DONE]\n\n")
        )

        val chat = repository()
        chat.send("مرحبا")

        val request = provider.takeRequest(10, TimeUnit.SECONDS)
        assertNotNull(request)
        val body = request!!.body.readUtf8()
        assertFalse(
            "nothing was configured, so nothing was missed",
            body.contains("Connector tools unavailable")
        )
        assertTrue(
            "and no line about connectors appears in the transcript",
            chat.messages.value.none { it.role == ChatMessage.Role.SYSTEM }
        )
    }
}
