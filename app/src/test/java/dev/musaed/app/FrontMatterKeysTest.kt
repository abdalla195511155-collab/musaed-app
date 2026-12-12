package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.ContentStore
import dev.musaed.app.data.FileIngestor
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.OpenAiClient
import dev.musaed.app.data.ProjectStore
import dev.musaed.app.data.SettingsCrypto
import dev.musaed.app.data.SettingsStorage
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.SkillsRepository
import dev.musaed.app.data.composer.SkillArguments
import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.InstallRecord
import dev.musaed.app.data.extensions.PluginSkill
import dev.musaed.app.ui.chat.ChatViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The rest of a skill's front matter, as Claude reads it.
 *
 * `when_to_use` says when the skill applies, `argument-hint` says what to type after its name,
 * `disable-model-invocation: true` keeps the model from reaching for it, and `$ARGUMENTS` in the
 * body is where the user's words go. Musaed read none of them: the placeholder reached the model
 * as literal text, and a skill the plugin meant for the user alone was offered to the model too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FrontMatterKeysTest {

    /** A dollar sign that is not an interpolation, for the placeholder in the fixtures. */
    private val DOLLAR = "$"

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

    private val reconciliation = """---
name: reconciliation
description: Reconcile accounts against the subledger.
when_to_use: Use when closing the month or matching a bank statement.
argument-hint: "<account> [period]"
---

# Reconciliation

Reconcile ${DOLLAR}ARGUMENTS against the subledger and list the reconciling items.
"""

    private val userOnly = """---
name: house-style
description: The team's own house style for memos.
disable-model-invocation: true
---

# House style

Follow the memo template.
"""

    private lateinit var pluginSkills: ExtensionSkills
    private lateinit var settings: SettingsStore
    private lateinit var record: InstallRecord

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val scanned = listOf(
            PluginSkill("reconciliation", "", "skills/reconciliation", "finance/skills/reconciliation/SKILL.md"),
            PluginSkill("house-style", "", "skills/house-style", "finance/skills/house-style/SKILL.md")
        )
        val contents = mapOf(
            "finance/skills/reconciliation/SKILL.md" to reconciliation,
            "finance/skills/house-style/SKILL.md" to userOnly
        )
        record = InstallRecord(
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
        settings = SettingsStore(MemoryStorage(), FakeCrypto())
        settings.upsertKey(
            ApiKey(
                id = "k1",
                label = "Provider",
                apiKey = "sk-test",
                baseUrl = "https://example.invalid/v1"
            )
        )
        settings.setActiveKey("k1")
        settings.setConfirmToolCalls(false)
    }

    @Test
    fun `the three keys are read`() {
        val skills = record.skills.associateBy { it.name }
        assertEquals(
            "when_to_use is kept, not dropped",
            "Use when closing the month or matching a bank statement.",
            skills.getValue("reconciliation").whenToUse
        )
        assertEquals("<account> [period]", skills.getValue("reconciliation").argumentHint)
        assertTrue("and the model may still reach for it", skills.getValue("reconciliation").modelInvocable)
        assertFalse(
            "disable-model-invocation: true takes it away from the model",
            skills.getValue("house-style").modelInvocable
        )
    }

    @Test
    fun `the model's list carries when_to_use and leaves out the user's skill`() {
        val catalog = pluginSkills.catalog()
        assertTrue("the situation is part of the line: $catalog", catalog.contains("when closing the month"))
        assertTrue(catalog.contains("reconciliation"))
        assertFalse(
            "a skill the plugin disabled for the model is not offered to it: $catalog",
            catalog.contains("house-style")
        )
    }

    @Test
    fun `the menu still offers it, with its hint`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val skills = SkillsRepository(app, pluginSkills)
        val viewModel = ChatViewModel(
            chat = chat(app, skills),
            store = settings,
            skillsRepository = skills,
            addOns = AddOnStore(app),
            projectStore = ProjectStore(app),
            artifactStore = ArtifactStore(app),
            ingestor = FileIngestor(FileRecordStore(app), ContentStore(app)),
            pluginSkills = pluginSkills
        )

        val menu = viewModel.skillsForMenu()
        assertTrue(
            "the user can still invoke it: ${menu.map { it.name }}",
            menu.any { it.name == "house-style" }
        )
        assertEquals(
            "and the hint says what to type after the name",
            "<account> [period]",
            menu.first { it.name == "reconciliation" }.hint
        )
    }

    @Test
    fun `the words after the name go where the skill asks for them`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val chat = chat(app, SkillsRepository(app, pluginSkills))

        val prompt = chat.buildSystemPrompt(
            userText = "cash 2024-12",
            mentionedSkill = "reconciliation"
        )
        assertTrue("the body is loaded: ${prompt.take(200)}", prompt.contains("Reconcile"))
        assertTrue(
            "with the user's words in place of the placeholder: $prompt",
            prompt.contains("Reconcile cash 2024-12 against the subledger")
        )
        assertFalse("and no placeholder left for the model to read as text", prompt.contains("${DOLLAR}ARGUMENTS"))

        assertEquals(
            "a body with no placeholder is untouched",
            "nothing to fill",
            SkillArguments.substitute("nothing to fill", "cash")
        )
    }

    private fun chat(app: Application, skills: SkillsRepository): ChatRepository {
        val addOns = AddOnStore(app)
        return ChatRepository(
            context = app,
            client = OpenAiClient(),
            settings = settings,
            skills = skills,
            addOns = addOns,
            mcp = McpRuntime(addOns, settings),
            projects = ProjectStore(app),
            audit = AuditStore(app),
            pluginSkills = pluginSkills
        )
    }
}
