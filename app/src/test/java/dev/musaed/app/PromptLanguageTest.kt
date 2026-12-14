package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.OpenAiClient
import dev.musaed.app.data.ProjectStore
import dev.musaed.app.data.Provider
import dev.musaed.app.data.SettingsCrypto
import dev.musaed.app.data.SettingsStorage
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.SkillsRepository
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
 * The system prompt says which language to answer in, and says it last.
 *
 * The live run of 14 December answered an Arabic request in English. The prompt's only word on the
 * subject was "Use the user's language (Arabic or English)", and by the time the model reached it
 * it had read several screens of English tool policy. These tests read the request the app really
 * sends, not the constant, so a prompt that stopped reaching the wire would fail here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PromptLanguageTest {

    private lateinit var server: MockWebServer
    private lateinit var chat: ChatRepository
    private val bodies = mutableListOf<String>()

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
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                bodies += request.body.readUtf8()
                return MockResponse()
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(
                        "data: " +
                            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"تمام"}}""" +
                            "\n\n" +
                            "data: " +
                            """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""" +
                            "\n\n"
                    )
            }
        }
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
    fun `the request the app sends tells the model to answer in Arabic`() = runBlocking {
        chat.send("اعمل قيد اليومية من كشف المصروفات")

        assertTrue("a request has to reach the provider", bodies.isNotEmpty())
        val sent = bodies.first()
        assertTrue(
            "the rule is in the prompt that went out",
            sent.contains("Answer in the language the user wrote in")
        )
        assertTrue(
            "and the last thing the model reads is in Arabic",
            sent.contains("اكتب ردك بالعربية")
        )
    }
}
