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
import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.InstallRecord
import dev.musaed.app.data.extensions.PluginSkill
import dev.musaed.app.ui.chat.ChatViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `user-invocable: false` means the model's skill, not the user's.
 *
 * Claude keeps such a skill out of the `/` list and keeps it in the model's catalog, because the
 * plugin's own instructions route the model to it. Musaed offered every skill in both places.
 *
 * The front matter below is copied from the reference repository: `partner-built/zoom-plugin`
 * hides its RTMS skill, `partner-built/apollo` states `user-invocable: true` on `prospect`, and
 * `finance`'s `reconciliation` states nothing at all, which is the same as true.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UserInvocableTest {

    private val hidden = """---
name: zoom-rtms
description: Reference skill for Zoom RTMS. Use after routing to a live-media workflow when processing real-time audio, video, chat, transcripts, screen share, or contact-center voice streams.
user-invocable: false
triggers:
  - "real-time media"
  - "rtms"
---

# Zoom RTMS
"""

    private val explicitlyInvocable = """---
name: prospect
description: "Full ICP-to-leads pipeline. Describe your ideal customer in plain English and get a ranked table of enriched decision-maker leads with emails and phone numbers."
user-invocable: true
argument-hint: "[describe your ideal customer]"
---

# Prospect
"""

    private val silent = """---
name: reconciliation
description: Reconcile accounts by comparing GL balances to subledgers, bank statements, or third-party data.
argument-hint: "<account> [period]"
---

# Reconciliation
"""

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
        override fun decrypt(blob: String): String? = if (blob.startsWith("enc:")) blob.removePrefix("enc:").reversed() else null
    }

    private lateinit var record: InstallRecord
    private lateinit var pluginSkills: ExtensionSkills
    private lateinit var settings: SettingsStore

    private fun skill(name: String, folder: String, plugin: String) = PluginSkill(
        name = name,
        description = "",
        folder = folder,
        entryPath = "$plugin/$folder/SKILL.md"
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        // One plugin record with a hidden skill and a plain one, so the two are read side by side.
        val scanned = listOf(
            skill("zoom-rtms", "skills/rtms", "zoom-plugin"),
            skill("reconciliation", "skills/reconciliation", "finance")
        )
        val refined = ClaudePluginReader.refineSkills(
            scanned,
            mapOf(
                "zoom-plugin/skills/rtms/SKILL.md" to hidden,
                "finance/skills/reconciliation/SKILL.md" to silent
            )
        )
        record = InstallRecord(
            id = "rec-1",
            name = "reference",
            description = "The reference plugins",
            type = "plugin",
            runtime = "skills",
            source = "https://github.com/anthropics/knowledge-work-plugins",
            commit = "ac1fedc",
            skills = refined
        )
        val bodies = mapOf(
            "zoom-plugin/skills/rtms/SKILL.md" to hidden,
            "finance/skills/reconciliation/SKILL.md" to silent
        )
        pluginSkills = ExtensionSkills(
            records = { listOf(record) },
            readFile = { _, path -> bodies[path] }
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
    fun `front matter decides it, and two plugins are read differently`() {
        val zoom = ClaudePluginReader.refineSkills(
            listOf(skill("zoom-rtms", "skills/rtms", "zoom-plugin")),
            mapOf("zoom-plugin/skills/rtms/SKILL.md" to hidden)
        ).single()
        assertFalse("user-invocable: false is the model's skill only", zoom.userInvocable)

        val apollo = ClaudePluginReader.refineSkills(
            listOf(skill("prospect", "skills/prospect", "apollo")),
            mapOf("apollo/skills/prospect/SKILL.md" to explicitlyInvocable)
        ).single()
        assertTrue("user-invocable: true is the user's as well", apollo.userInvocable)

        val finance = ClaudePluginReader.refineSkills(
            listOf(skill("reconciliation", "skills/reconciliation", "finance")),
            mapOf("finance/skills/reconciliation/SKILL.md" to silent)
        ).single()
        assertTrue("saying nothing is the same as true", finance.userInvocable)
    }

    @Test
    fun `the hidden skill is out of the slash menu and still in the model's catalog`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val skills = SkillsRepository(app, pluginSkills)
        val chat = repository(app, skills)
        val viewModel = ChatViewModel(
            chat = chat,
            store = settings,
            skillsRepository = skills,
            addOns = AddOnStore(app),
            projectStore = ProjectStore(app),
            artifactStore = ArtifactStore(app),
            ingestor = FileIngestor(FileRecordStore(app), ContentStore(app)),
            pluginSkills = pluginSkills
        )

        val menu = viewModel.skillsForMenu().map { it.name }
        assertFalse("the user is not offered a skill the plugin hid: $menu", menu.contains("zoom-rtms"))
        assertTrue("and the ordinary one is still offered: $menu", menu.contains("reconciliation"))

        val prompt = chat.buildSystemPrompt(userText = "اشترك في مكالمة وأفرّغ الصوت")
        assertTrue(
            "the model still has to see it, or the plugin's routing points at nothing: $prompt",
            prompt.contains("zoom-rtms")
        )
        assertTrue(prompt.contains("zoom-plugin/skills/rtms/SKILL.md"))
    }

    @Test
    fun `typing the hidden skill's name says why it does not work`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val chat = repository(app, SkillsRepository(app, pluginSkills))

        val problem = chat.skillTokenProblem("/zoom-rtms اشترك في مكالمة")
        assertNotNull("a hidden skill cannot be invoked by typing it", problem)
        assertTrue(
            "and the message says which of the three reasons it is: $problem",
            problem!!.contains("مش للاستخدام المباشر")
        )

        assertNull(
            "the ordinary skill is unaffected",
            chat.skillTokenProblem("/reconciliation طابق كشف البنك")
        )
        assertEquals(
            "and it resolves to itself, once",
            "reconciliation",
            chat.resolveSkillByToken("reconciliation")?.name
        )
    }

    private fun repository(app: Application, skills: SkillsRepository): ChatRepository {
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
