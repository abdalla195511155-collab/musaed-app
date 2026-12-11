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
import dev.musaed.app.data.SettingsCrypto
import dev.musaed.app.data.SettingsStorage
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.SkillsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * How much of a tool result is re-sent on later turns.
 *
 * A reconciliation answer runs to 200,000 characters and stayed in the transcript whole, so every
 * message after it re-sent all of it: the same prompt paid for again, and the quickest route to the
 * provider's context limit. The transcript keeps the whole thing - the user can still read it - and
 * the wire gets a capped version that says where it was cut.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ToolResultCeilingTest {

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
        val context = ApplicationProvider.getApplicationContext<Application>()
        val settings = SettingsStore(MemoryStorage(), FakeCrypto())
        settings.upsertKey(ApiKey(id = "k1", label = "Provider", apiKey = "sk-test", baseUrl = "https://example.invalid/v1"))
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

    @Test
    fun `a huge tool result is capped on the wire and says where it was cut`() {
        val huge = "x".repeat(200_000)
        val tool = ChatMessage(role = ChatMessage.Role.TOOL, content = huge, toolCallId = "call_1")

        val wire = chat.forWire(listOf(tool)).single()

        assertEquals(
            "the cap is the ceiling, plus the note that says it was cut",
            ChatRepository.MAX_TOOL_RESULT_CHARS + "\n\n[اقتطعت هنا: النتيجة الأصلية أطول، والباقي موجود في السجل عند المستخدم.]".length,
            wire.content.length
        )
        assertTrue("the model is told it is looking at a part", wire.content.contains("اقتطعت هنا"))
        assertEquals("the transcript itself is untouched", 200_000, tool.content.length)
    }

    @Test
    fun `an ordinary result and a long answer of the user's are not touched`() {
        val small = ChatMessage(role = ChatMessage.Role.TOOL, content = "ok", toolCallId = "c")
        val answer = ChatMessage(role = ChatMessage.Role.ASSISTANT, content = "y".repeat(100_000))

        val wire = chat.forWire(listOf(small, answer))

        assertEquals("ok", wire[0].content)
        assertEquals("an answer is not a tool result and keeps its length", 100_000, wire[1].content.length)
    }
}
