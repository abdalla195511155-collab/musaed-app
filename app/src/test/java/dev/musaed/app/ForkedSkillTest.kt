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
import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.InstallRecord
import dev.musaed.app.data.extensions.PluginSkill
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `context: fork` is a boundary, and a boundary is only real if something can be asserted on it.
 *
 * The forked skill runs as a nested completion: the skill's own body and the caller's request, no
 * conversation, no tools. Its answer comes back as one tool result, and the conversation keeps one
 * line where a whole second transcript would otherwise be. These cases read the request bodies the
 * app actually sent and the transcript it actually kept.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ForkedSkillTest {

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

    private val forked = """---
name: digest
description: Summarise numbers in their own context.
context: fork
model: claude-sonnet-4-5
---

# Digest

Summarise the numbers you are given into three bullets.
"""

    private val plain = """---
name: journal-entry
description: Draft a journal entry.
---

# Journal entry

Draft the entry.
"""

    private lateinit var provider: MockWebServer
    private lateinit var settings: SettingsStore
    private lateinit var pluginSkills: ExtensionSkills
    private val bodies = mutableListOf<String>()

    @Before
    fun setUp() {
        val scanned = listOf(
            PluginSkill("digest", "", "skills/digest", "finance/skills/digest/SKILL.md"),
            PluginSkill("journal-entry", "", "skills/journal-entry", "finance/skills/journal-entry/SKILL.md")
        )
        val contents = mapOf(
            "finance/skills/digest/SKILL.md" to forked,
            "finance/skills/journal-entry/SKILL.md" to plain
        )
        val record = InstallRecord(
            id = "rec-1",
            name = "finance",
            description = "Finance",
            type = "plugin",
            runtime = "skills",
            source = "https://github.com/anthropics/knowledge-work-plugins",
            commit = "ac1fedc",
            skills = ClaudePluginReader.refineSkills(scanned, contents)
        )
        pluginSkills = ExtensionSkills(
            records = { listOf(record) },
            readFile = { _, path -> contents[path] }
        )

        provider = MockWebServer()
        provider.start()
        val round = AtomicInteger(0)
        provider.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                bodies += request.body.readUtf8()
                val index = round.getAndIncrement()
                return when (index) {
                    // The outer turn asks for the skill.
                    0 -> MockResponse()
                        .setHeader("Content-Type", "text/event-stream")
                        .setBody(
                            "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0," +
                                "\"id\":\"c1\",\"function\":{\"name\":\"musaed__run_skill\"," +
                                "\"arguments\":\"{\\\"skill\\\":\\\"digest\\\",\\\"request\\\":\\\"sum " +
                                "these three numbers: 4, 8, 15\\\"}\"}}]}}]}\n\ndata: [DONE]\n\n"
                        )
                    // The nested completion answers.
                    1 -> sse("FORKED ANSWER: 4, 8, 15")
                    else -> sse("ماشي، الملخص جاهز.")
                }
            }
        }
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
        settings.setConfirmToolCalls(false)
        bodies.clear()
    }

    @After
    fun tearDown() {
        provider.shutdown()
    }

    private fun sse(text: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"$text\"}}]}\n\ndata: [DONE]\n\n")

    private fun chat(): ChatRepository {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val addOns = AddOnStore(app)
        return ChatRepository(
            context = app,
            client = OpenAiClient(),
            settings = settings,
            skills = SkillsRepository(app, pluginSkills),
            addOns = addOns,
            mcp = McpRuntime(addOns, settings),
            projects = ProjectStore(app),
            audit = AuditStore(app),
            pluginSkills = pluginSkills
        )
    }

    @Test
    fun `the fork runs on its own body and request, with nothing else`() {
        val chat = chat()
        runBlocking { chat.send("اعمل ملخص للأرقام اللي عندي") }

        assertTrue("three calls: the outer turn, the fork, the outer turn again: ${bodies.size}", bodies.size >= 3)
        val nested = bodies[1]
        assertTrue(
            "the skill's own instructions are the system prompt: ${nested.take(200)}",
            nested.contains("Summarise the numbers you are given into three bullets")
        )
        assertTrue(
            "and the request the model wrote is the message",
            nested.contains("sum these three numbers: 4, 8, 15")
        )
        assertFalse(
            "the conversation is not there: the fork cannot see it",
            nested.contains("اعمل ملخص للأرقام")
        )
        assertFalse("and no tools are offered inside the fork", nested.contains("\"tools\""))
        assertTrue(
            "the skill's own model runs it",
            nested.contains("\"model\":\"claude-sonnet-4-5\"")
        )
        assertFalse(
            "and the fork cannot fork again, because the tool is not offered to it",
            nested.contains("musaed__run_skill")
        )
    }

    @Test
    fun `one result comes back and the conversation keeps one line`() {
        val chat = chat()
        runBlocking { chat.send("اعمل ملخص للأرقام اللي عندي") }

        val tool = chat.messages.value.filter { it.role == ChatMessage.Role.TOOL }
        assertTrue("exactly one tool result: ${tool.size}", tool.size == 1)
        assertTrue(
            "and it is the fork's answer: ${tool.first().content}",
            tool.first().content.contains("FORKED ANSWER: 4, 8, 15")
        )
        assertTrue(
            "the outer turn then answers with it in hand: ${bodies.last().take(300)}",
            bodies.last().contains("FORKED ANSWER")
        )
        assertTrue(
            "the user still has one question and one answer",
            chat.messages.value.count { it.role == ChatMessage.Role.USER } == 1
        )
    }
}
