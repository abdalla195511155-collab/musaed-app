package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.McpServer
import dev.musaed.app.data.OpenAiClient
import dev.musaed.app.data.ProjectStore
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A connector that refuses, with the provider answering normally.
 *
 * The tool lookup caught a timeout and told the user, but a lookup that came back empty because
 * every connector failed was treated as "no connectors": the turn answered from the model's own
 * knowledge and nobody was told the tool it needed had refused. The user was left believing the
 * assistant had looked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ConnectorSilenceTest {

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
                model = "gpt-4o-mini",
                baseUrl = server.url("/v1").toString()
            )
        )
        settings.setActiveKey("k1")
        settings.addMcpServer(
            McpServer(
                id = "mcp-1",
                name = "ledger",
                url = server.url("/mcp").toString()
            )
        )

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
    fun `a connector that refuses is said out loud instead of looking like none`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path.startsWith("/v1/")) {
                    return MockResponse()
                        .setHeader("Content-Type", "text/event-stream")
                        .setBody(
                            """data: {"choices":[{"delta":{"content":"مفيش أدوات متاحة"}}]}""" + "\n\n" +
                                "data: [DONE]\n\n"
                        )
                }
                // The connector is down: every JSON-RPC call answers 500.
                return MockResponse().setResponseCode(500).setBody("""{"error":"down"}""")
            }
        }

        chat.send("راجع كشف الحساب")

        val said = chat.messages.value
            .filter { it.role == ChatMessage.Role.SYSTEM }
            .joinToString("\n") { it.content }
        assertTrue("the user has to be told the connector did not answer: $said", said.contains("مش ردّت"))
        assertTrue("and which one: $said", said.contains("ledger"))
        assertTrue(
            "the turn still answers",
            chat.messages.value.any {
                it.role == ChatMessage.Role.ASSISTANT && it.content.contains("مفيش أدوات")
            }
        )
    }
}
