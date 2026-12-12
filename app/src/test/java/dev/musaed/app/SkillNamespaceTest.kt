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
import dev.musaed.app.data.composer.SkillSelection
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.InstallRecord
import dev.musaed.app.data.extensions.PluginSkill
import dev.musaed.app.ui.chat.ChatViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Two plugins can ship a skill with the same name, and the user asks for one of them by name.
 *
 * Claude namespaces every component under its plugin, so `/finance:reconciliation` and
 * `/bookkeeping:reconciliation` are different skills and both stay reachable. Musaed matched on the
 * bare name only, so the same name in two components was a dead end: the app said "more than one"
 * and offered nothing that would settle it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SkillNamespaceTest {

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

    private lateinit var pluginSkills: ExtensionSkills
    private lateinit var settings: SettingsStore

    private fun record(id: String, name: String, vararg skills: String): InstallRecord = InstallRecord(
        id = id,
        name = name,
        description = name,
        type = "plugin",
        runtime = "skills",
        source = "https://github.com/anthropics/knowledge-work-plugins",
        commit = "ac1fedc",
        skills = skills.map { skill ->
            PluginSkill(
                name = skill,
                description = "$skill from $name",
                folder = "skills/$skill",
                entryPath = "$name/skills/$skill/SKILL.md"
            )
        }
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        // finance and a second plugin that both ship `reconciliation`; finance alone has
        // `journal-entry`, so one name is ambiguous and the other is not.
        val finance = record("rec-1", "finance", "reconciliation", "journal-entry")
        val bookkeeping = record("rec-2", "bookkeeping", "reconciliation")
        pluginSkills = ExtensionSkills(
            records = { listOf(finance, bookkeeping) },
            readFile = { _, path -> "# $path\n" }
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

    @Test
    fun `the menu qualifies only the name that needs it`() {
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

        val names = viewModel.skillsForMenu().map { it.name }
        assertTrue("both are offered, each under its own component: $names", names.contains("finance:reconciliation"))
        assertTrue(names.contains("bookkeeping:reconciliation"))
        assertTrue(
            "a name only one component has stays as the user would type it: $names",
            names.contains("journal-entry")
        )
    }

    @Test
    fun `the component settles a name two plugins share`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val chat = chat(app, SkillsRepository(app, pluginSkills))

        assertNotNull(
            "the bare name is still ambiguous, and says so",
            chat.skillTokenProblem("/reconciliation طابق كشف البنك")
        )
        assertNull(
            "the qualified name is not",
            chat.skillTokenProblem("/finance:reconciliation طابق كشف البنك")
        )
        assertEquals(
            "and it resolves to that component's skill, not the other one",
            "plugin:rec-1:finance/skills/reconciliation/SKILL.md",
            chat.resolveSkillByToken("finance:reconciliation")?.id
        )
        assertEquals(
            "the second component's skill is reachable the same way",
            "plugin:rec-2:bookkeeping/skills/reconciliation/SKILL.md",
            chat.resolveSkillByToken("bookkeeping:reconciliation")?.id
        )
        assertEquals(
            "and an unambiguous bare name is untouched",
            "plugin:rec-1:finance/skills/journal-entry/SKILL.md",
            chat.resolveSkillByToken("journal-entry")?.id
        )
        assertEquals(
            "the token itself is what the composer inserts",
            "finance:reconciliation",
            SkillSelection.qualified("finance", "reconciliation")
        )
    }
}
