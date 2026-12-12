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
import dev.musaed.app.data.SettingsCrypto
import dev.musaed.app.data.SettingsStorage
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.SkillsRepository
import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.InstallRecord
import dev.musaed.app.data.extensions.PluginSkill
import java.util.concurrent.TimeUnit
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
 * `model` and `allowed-tools` change what the turn actually is, not how a menu looks.
 *
 * Claude runs a skill that names a model on that model, and gives it only the tools it is allowed.
 * Musaed sent every turn to the conversation's key with every tool offered, so a skill written to
 * run cheaply, or to be kept away from a tool, had no effect at all.
 *
 * These cases read the request body the app actually sent, which is the only place the difference
 * shows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SkillModelToolsTest {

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

    private val withPolicy = """---
name: reconciliation
description: Reconcile accounts against the subledger.
model: claude-sonnet-4-5
allowed-tools: musaed__read_skill_file
---

# Reconciliation

Reconcile the account and list the reconciling items.
"""

    private val withoutPolicy = """---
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
        val context = ApplicationProvider.getApplicationContext<Application>()
        val scanned = listOf(
            PluginSkill("reconciliation", "", "skills/reconciliation", "finance/skills/reconciliation/SKILL.md"),
            PluginSkill("journal-entry", "", "skills/journal-entry", "finance/skills/journal-entry/SKILL.md")
        )
        val contents = mapOf(
            "finance/skills/reconciliation/SKILL.md" to withPolicy,
            "finance/skills/journal-entry/SKILL.md" to withoutPolicy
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
        provider.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                bodies += request.body.readUtf8()
                return MockResponse()
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(
                        "data: {\"choices\":[{\"delta\":{\"content\":\"ماشي\"}}]}\n\n" +
                            "data: [DONE]\n\n"
                    )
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

    private fun turn(skillId: String, name: String) {
        val chat = chat()
        chat.selectSkill(SelectedSkill(skillId, name, "finance"))
        runBlocking { chat.send("اعمل مطابقة الشهر") }
    }

    @Test
    fun `the skill's own model is the one the turn runs on`() {
        turn("plugin:rec-1:finance/skills/reconciliation/SKILL.md", "reconciliation")
        val body = bodies.first()
        assertTrue("the skill named its model: ${body.take(120)}", body.contains("\"model\":\"claude-sonnet-4-5\""))
        assertFalse(
            "and the key's own model is not used for this turn",
            body.contains("\"model\":\"gpt-4o-mini\"")
        )
    }

    @Test
    fun `the skill's allowed tools are the only ones offered`() {
        turn("plugin:rec-1:finance/skills/reconciliation/SKILL.md", "reconciliation")
        val body = bodies.first()
        assertTrue(
            "the tool the skill allows is offered: ${body.take(200)}",
            body.contains("musaed__read_skill_file")
        )
        assertFalse(
            "and a tool it did not allow is not offered at all",
            body.contains("musaed__write_file")
        )
    }

    @Test
    fun `a skill that says nothing runs on the key's model with the usual tools`() {
        turn("plugin:rec-1:finance/skills/journal-entry/SKILL.md", "journal-entry")
        val body = bodies.first()
        assertTrue("the key's model is used: ${body.take(120)}", body.contains("\"model\":\"gpt-4o-mini\""))
        assertTrue(
            "and the ordinary tools are still offered",
            body.contains("musaed__write_file")
        )
    }
}
