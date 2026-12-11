package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.Attachment
import dev.musaed.app.data.AttachmentKind
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.GitHubClient
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.OpenAiClient
import dev.musaed.app.data.ProjectStore
import dev.musaed.app.data.Provider
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.SkillsRepository
import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.data.extract.TextExtraction
import dev.musaed.app.data.composer.SkillSelection
import dev.musaed.app.data.extensions.ExtensionInstaller
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.ExtensionStore
import java.io.File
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URLDecoder

/**
 * The whole thing the owner asked for, on one turn: the real Claude finance plugin is imported,
 * reconciliation is picked from it, a bank statement is uploaded through the app's own file
 * reader, and the request that leaves the device is inspected: it must carry the plugin's own
 * SKILL.md in the system prompt and the statement's rows in the user message, and it must not
 * carry the `/reconciliation` token as words the user never wrote.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReconciliationUploadTest {

    private lateinit var server: MockWebServer
    private val commit = "ac1fedc80c3113d3e2dee55b7c5a17ff887d0c25"
    private val chatBodies = mutableListOf<String>()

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

                if (path.contains("/chat/completions")) {
                    chatBodies += request.body.readUtf8()
                    val stream = buildString {
                        append("data: {\"id\":\"1\",\"choices\":[{\"delta\":{\"content\":\"تمام\"}}]}\n\n")
                        append("data: [DONE]\n\n")
                    }
                    return MockResponse()
                        .setHeader("Content-Type", "text/event-stream")
                        .setBody(stream)
                }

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
    fun `an uploaded statement and the finance skill reach the model in the same turn`() = runBlocking {
        serve()
        val context = ApplicationProvider.getApplicationContext<Application>()

        // 1. The real plugin, through the real importer.
        val store = ExtensionStore(context.filesDir)
        val installer = ExtensionInstaller(
            github = GitHubClient(tokenProvider = { "" }, apiBase = server.url("/").toString().trimEnd('/')),
            appVersion = "1.48.0",
            store = store
        )
        val plan = installer.analyse("https://github.com/anthropics/knowledge-work-plugins/tree/main/finance")
        assertTrue("the finance plugin has to be installable", plan.installable)
        val record = store.install(plan)
        assertEquals(8, record.skills.size)

        // 2. The statement, read by the same reader the paperclip and the "+" use.
        val csv = File(context.cacheDir, "bank-statement-nov.csv")
        csv.writeText(
            "date,description,amount\n" +
                "2026-11-01,Opening balance,12500.00\n" +
                "2026-11-04,Transfer in,3000.00\n" +
                "2026-11-09,Supplier payment,-1450.75\n" +
                "2026-11-15,Card settlement,-820.40\n" +
                "2026-11-30,Bank charges,-35.00\n"
        )
        // The reader's own text path, the one a picked CSV goes through. (The URI half of
        // AttachmentReader needs a content provider, which this JVM test does not have.)
        val extracted = TextExtraction.extract(csv.readBytes(), "text/csv", csv.name)
        assertTrue("a CSV has to be readable", extracted.isUsable)
        val attachment = Attachment(
            name = csv.name,
            mime = "text/csv",
            sizeBytes = csv.length(),
            kind = AttachmentKind.TEXT,
            text = extracted.text
        )
        assertTrue(attachment.text.contains("Supplier payment"))

        // 3. The app wired to the installed copy, with a key that points at this test's server.
        val pluginSkills = ExtensionSkills(
            records = { store.records.value },
            readFile = { rec, path -> store.readInstalledFile(rec, path) }
        )
        val settings = SettingsStore(context)
        val key = ApiKey(
            label = "test",
            baseUrl = server.url("/v1").toString().trimEnd('/'),
            apiKey = "test-key",
            model = "gpt-4o-mini",
            provider = Provider.OPENAI
        )
        settings.upsertKey(key)
        settings.setActiveKey(key.id)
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

        // 4. Pick reconciliation the way the plugin page picks it, then send with the file attached.
        val reconciliation = record.skills.first { it.name == "reconciliation" }
        chat.selectSkill(
            SelectedSkill(
                id = SkillSelection.pluginSkillId(record.id, reconciliation.entryPath),
                name = reconciliation.name,
                componentName = record.name
            )
        )
        chat.send("/reconciliation طابق كشف البنك مع دفتر الأستاذ لشهر نوفمبر", listOf(attachment))

        // 5. What actually left the device.
        assertEquals("one chat request", 1, chatBodies.size)
        val body = chatBodies.single()

        assertTrue("the statement's rows must be in the request", body.contains("Supplier payment"))
        assertTrue("and the whole file, not a summary", body.contains("2026-11-30,Bank charges,-35.00"))
        assertTrue("the file must be labelled for the model", body.contains("bank-statement-nov.csv"))

        val installedBody = store.readInstalledFile(record, reconciliation.entryPath)!!
        val fingerprint = installedBody.lines().map { it.trim() }
            .first { it.length > 40 && !it.startsWith("#") }
        assertTrue(
            "the plugin's own SKILL.md has to be in the request, looked for: ${fingerprint.take(60)}",
            body.contains(fingerprint)
        )
        assertTrue(body.contains("## Skill: reconciliation"))
        assertTrue(body.contains("## Skill in play for this conversation"))

        assertFalse(
            "the /reconciliation token is not words the user wrote and must not be sent",
            body.contains("/reconciliation")
        )
    }
}
