package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.OpenAiClient
import dev.musaed.app.data.ProjectStore
import dev.musaed.app.data.SettingsCrypto
import dev.musaed.app.data.SettingsStorage
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.SkillsRepository
import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.InstallRecord
import dev.musaed.app.data.extensions.PluginSkill
import dev.musaed.app.data.python.CodeOutcome
import dev.musaed.app.data.python.CodeRequest
import dev.musaed.app.data.python.CodeRunner
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A skill that names its tools is a limit on the call, not only on the menu.
 *
 * The turn already offered the model only the tools the skill declared. The call itself was checked
 * against nothing: it was handed the full tool map, so a name the model invented, or one it carried
 * over from an earlier round, ran even though the skill had never allowed it. The gate added here
 * reads the same declaration the offer does, and it does not read «السماح للكل» at all, because a
 * switch that widens a skill's declared scope turns the skill's own contract into decoration.
 *
 * Nothing here claims anything about Python: the interpreter is faked, and the point is that it is
 * never called.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SkillScopeGateTest {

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

    /** Answers if it is ever called, which is the thing these tests are watching for. */
    private class CountingPython : CodeRunner {
        val requests = mutableListOf<CodeRequest>()
        override fun run(request: CodeRequest): CodeOutcome {
            requests += request
            return CodeOutcome(stdout = "ran", durationMs = 1)
        }
    }

    private val skillWithScope = """---
name: reconciliation
description: Reconcile accounts against the subledger.
allowed-tools: musaed__read_skill_file
---

# Reconciliation

Reconcile the account and list the reconciling items.
"""

    private lateinit var provider: MockWebServer
    private lateinit var settings: SettingsStore
    private lateinit var pluginSkills: ExtensionSkills
    private val bodies = mutableListOf<String>()

    private val skillId = "plugin:rec-1:finance/skills/reconciliation/SKILL.md"

    @Before
    fun setUp() {
        val scanned = listOf(
            PluginSkill("reconciliation", "", "skills/reconciliation", "finance/skills/reconciliation/SKILL.md")
        )
        val contents = mapOf("finance/skills/reconciliation/SKILL.md" to skillWithScope)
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
                val body = if (index == 0) {
                    "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\"," +
                        "\"function\":{\"name\":\"musaed__run_python\"," +
                        "\"arguments\":\"{\\\"code\\\":\\\"print(1)\\\"}\"}}]}}]}\n\n" +
                        "data: [DONE]\n\n"
                } else {
                    "data: {\"choices\":[{\"delta\":{\"content\":\"ماشي\"}}]}\n\n" +
                        "data: [DONE]\n\n"
                }
                return MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)
            }
        }

        settings = SettingsStore(MemoryStorage(), FakeCrypto())
        settings.upsertKey(
            ApiKey(id = "k1", label = "Provider", apiKey = "sk-test", baseUrl = provider.url("/v1").toString())
        )
        settings.setActiveKey("k1")
        bodies.clear()
    }

    @After
    fun tearDown() {
        provider.shutdown()
    }

    private fun chat(python: CodeRunner): ChatRepository {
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
            pluginSkills = pluginSkills,
            codeRunner = python
        )
    }

    private fun lastDecision(): String =
        AuditStore(ApplicationProvider.getApplicationContext()).entries.value
            .last { it.tool == "run_python" }.decision

    private fun lastToolMessage(chat: ChatRepository): String =
        chat.messages.value.last { it.role == ChatMessage.Role.TOOL }.content

    @Test
    fun `a call outside the skill's tools is refused, not run`() = runBlocking {
        settings.setAllowAllTools(false)
        val python = CountingPython()
        val chat = chat(python)
        chat.selectSkill(SelectedSkill(skillId, "reconciliation", "finance"))

        chat.send("اعمل مطابقة الشهر")

        assertTrue("the skill allowed only read_skill_file, so python must not run", python.requests.isEmpty())
        assertEquals("the row says the call was out of scope", "out_of_scope", lastDecision())
        val told = lastToolMessage(chat)
        assertTrue("the model is told which skill and what it allows: $told", told.contains("reconciliation"))
        assertTrue("and the allowed tool is named: $told", told.contains("read_skill_file"))
    }

    @Test
    fun `allow-all does not widen a skill's declared scope`() = runBlocking {
        settings.setAllowAllTools(true)
        val python = CountingPython()
        val chat = chat(python)
        chat.selectSkill(SelectedSkill(skillId, "reconciliation", "finance"))

        chat.send("اعمل مطابقة الشهر")

        assertTrue(
            "«السماح للكل» is about the prompt, not about the skill's own contract",
            python.requests.isEmpty()
        )
        assertEquals("and the row still says out of scope", "out_of_scope", lastDecision())
    }
}
