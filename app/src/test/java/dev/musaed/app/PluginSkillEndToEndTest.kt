package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.GitHubClient
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.OpenAiClient
import dev.musaed.app.data.ProjectStore
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.SkillsRepository
import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.data.composer.SkillSelection
import dev.musaed.app.data.extensions.ExtensionInstaller
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.ExtensionStore
import dev.musaed.app.ui.chat.ChatViewModel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
import java.net.URLDecoder

/**
 * The proof that a real Claude plugin is imported, chosen and used: the recorded finance folder
 * from anthropics/knowledge-work-plugins goes through the real importer, the reconciliation skill
 * is picked the way the skills screen picks it, and the text that reaches the system prompt is
 * that plugin's own SKILL.md and nothing else.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PluginSkillEndToEndTest {

    private lateinit var server: MockWebServer

    private val commit = "ac1fedc80c3113d3e2dee55b7c5a17ff887d0c25"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/fixtures/github/$name")!!
            .bufferedReader()
            .use { it.readText() }

    private fun serve() {
        val contents = Json.parseToJsonElement(fixture("finance-contents.json")).jsonObject
            .mapValues { it.value.toString() }
        val tree = fixture("tree-finance.json")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = URLDecoder.decode(request.path.orEmpty().substringBefore('?'), "UTF-8")
                val body = when {
                    path.contains("/git/trees/") -> tree
                    path.contains("/contents/") -> contents[path.substringAfter("/contents/").trim('/')]
                    path.endsWith("/repos/anthropics/knowledge-work-plugins") ->
                        """{"full_name":"anthropics/knowledge-work-plugins","default_branch":"main","private":false}"""

                    path.contains("/commits/") -> """{"sha":"$commit"}"""
                    else -> null
                } ?: return MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}""")
                return MockResponse().setHeader("Content-Type", "application/json").setBody(body)
            }
        }
    }

    @Test
    fun `a skill from a real imported plugin is what reaches the system prompt`() = runBlocking {
        serve()
        val context = ApplicationProvider.getApplicationContext<Application>()

        // 1. Import the finance folder through the real importer and install it.
        val store = ExtensionStore(context.filesDir)
        val installer = ExtensionInstaller(
            github = GitHubClient(tokenProvider = { "" }, apiBase = server.url("/").toString().trimEnd('/')),
            appVersion = "1.47.0",
            store = store
        )
        val plan = installer.analyse("https://github.com/anthropics/knowledge-work-plugins/tree/main/finance")
        assertTrue("the finance plugin has to be installable", plan.installable)
        val record = store.install(plan)
        assertEquals("finance", record.name)
        assertEquals(8, record.skills.size)

        // 2. Wire the app's own repositories to that installed copy.
        val pluginSkills = ExtensionSkills(
            records = { store.records.value },
            readFile = { rec, path -> store.readInstalledFile(rec, path) }
        )
        val settings = SettingsStore(context)
        val addOns = AddOnStore(context)
        val skills = SkillsRepository(context)
        val projects = ProjectStore(context)
        val chat = ChatRepository(
            context = context,
            client = OpenAiClient(),
            settings = settings,
            skills = skills,
            addOns = addOns,
            mcp = McpRuntime(addOns, settings),
            projects = projects,
            audit = AuditStore(context),
            pluginSkills = pluginSkills
        )
        val viewModel = ChatViewModel(
            chat = chat,
            store = settings,
            skillsRepository = skills,
            addOns = addOns,
            projectStore = projects,
            artifactStore = ArtifactStore(context),
            ingestor = dev.musaed.app.data.FileIngestor(
                dev.musaed.app.data.FileRecordStore(context),
                dev.musaed.app.data.ContentStore(context)
            ),
            pluginSkills = pluginSkills
        )

        // 3. Pick reconciliation exactly as the skills screen does: component + skill.
        val reconciliation = record.skills.first { it.name == "reconciliation" }
        val picked = SelectedSkill(
            id = SkillSelection.pluginSkillId(record.id, reconciliation.entryPath),
            name = reconciliation.name,
            componentName = record.name
        )
        chat.selectSkill(picked)
        assertEquals(picked, viewModel.selectedSkill.value)

        // 4. The composer says the skill is in the message, in its own words.
        val token = SkillSelection.token(picked.name)
        val typed = "/$token اعمل مطابقة الحسابات الشهر ده"
        val status = viewModel.skillTokenStatus(typed)
        assertNotNull(status)
        assertEquals(token, status!!.token)
        assertTrue("the composer must say the skill is usable", status.available)
        assertEquals("reconciliation", status.name)

        // 5. The turn is sent: the body that reaches the system prompt is this plugin's SKILL.md.
        val prompt = chat.buildSystemPrompt(userText = typed, mentionedSkill = token)
        val installedBody = store.readInstalledFile(record, reconciliation.entryPath)
        assertNotNull("the installed copy must hold reconciliation's SKILL.md", installedBody)
        val fingerprint = installedBody!!.lines()
            .map { it.trim() }
            .first { it.length > 40 && !it.startsWith("#") }
        assertTrue(
            "the prompt must carry the installed SKILL.md, found: ${fingerprint.take(60)}",
            prompt.contains(fingerprint)
        )
        assertTrue(prompt.contains("## Skill: reconciliation"))

        // Nothing else came along for the ride: no other skill's body.
        val others = record.skills.filter { it.name != "reconciliation" }
        assertTrue(others.isNotEmpty())
        for (other in others) {
            val body = store.readInstalledFile(record, other.entryPath) ?: continue
            val line = body.lines().map { it.trim() }.firstOrNull { it.length > 40 && !it.startsWith("#") }
            if (line != null) {
                assertFalse(
                    "only the picked skill may load, but ${other.name} came too",
                    prompt.contains(line)
                )
            }
        }
        assertFalse("a missing-skill notice must not appear", prompt.contains("مش متاحة"))
    }
}
