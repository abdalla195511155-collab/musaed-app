package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.Attachment
import dev.musaed.app.data.AttachmentKind
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.ChatStatus
import dev.musaed.app.data.GitHubClient
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.OpenAiClient
import dev.musaed.app.data.ProjectStore
import dev.musaed.app.data.SettingsCrypto
import dev.musaed.app.data.SettingsStorage
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.SkillsRepository
import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.data.composer.SkillSelection
import dev.musaed.app.data.extensions.ExtensionInstaller
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.ExtensionStore
import java.io.File
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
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

/**
 * The turn a person makes by picking a skill and attaching a file, without typing anything.
 *
 * The skill's body is the instruction and the file is what it works on, so there is nothing left
 * for the user to write. The empty-message guard used to drop that turn: the token was refused
 * because it had no words around it, and the file never left the phone. This drives the real send
 * path with a blank text field and asserts what the provider actually receives.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SkillOnlyTurnTest {

    private lateinit var server: MockWebServer
    private lateinit var chat: ChatRepository
    private lateinit var store: ExtensionStore
    private val commit = "ac1fedc80c3113d3e2dee55b7c5a17ff887d0c25"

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

    /** The provider's answer, as a stream, so a turn can finish. */
    private fun answer(text: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(
            """data: {"choices":[{"delta":{"content":"$text"}}]}""" + "\n\n" +
                "data: [DONE]\n\n"
        )

    private val statementRows =
        "date,description,amount\n" +
            "2026-11-01,Opening balance,12500.00\n" +
            "2026-11-09,Supplier payment,-1450.75\n"

    private val xlsxMime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val context = ApplicationProvider.getApplicationContext<Application>()

        // The real plugin, through the real importer, on the fixture GitHub.
        val pluginServer = MockWebServer()
        pluginServer.start()
        val previous = server
        server = pluginServer
        serve()
        store = ExtensionStore(context.filesDir)
        val installer = ExtensionInstaller(
            github = GitHubClient(tokenProvider = { "" }, apiBase = pluginServer.url("/").toString().trimEnd('/')),
            appVersion = "1.48.0",
            store = store
        )
        val plan = runBlocking {
            installer.analyse("https://github.com/anthropics/knowledge-work-plugins/tree/main/finance")
        }
        assertTrue("the finance plugin has to be installable", plan.installable)
        store.install(plan)
        pluginServer.shutdown()
        server = previous

        val settings = SettingsStore(MemoryStorage(), FakeCrypto())
        settings.upsertKey(
            ApiKey(id = "k1", label = "Provider", apiKey = "sk-test", baseUrl = server.url("/v1").toString())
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
            audit = AuditStore(context),
            pluginSkills = ExtensionSkills(
                records = { store.records.value },
                readFile = { rec, path -> store.readInstalledFile(rec, path) }
            )
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun pickReconciliation(): SelectedSkill {
        val record = store.records.value.first()
        val reconciliation = record.skills.first { it.name == "reconciliation" }
        val picked = SelectedSkill(
            id = SkillSelection.pluginSkillId(record.id, reconciliation.entryPath),
            name = reconciliation.name,
            componentName = record.name
        )
        chat.selectSkill(picked)
        return picked
    }

    private fun attachment(): Attachment {
        val file = File(
            ApplicationProvider.getApplicationContext<Application>().cacheDir,
            "bank-statement-nov.csv"
        )
        file.writeText(statementRows)
        val extracted = dev.musaed.app.data.extract.TextExtraction.extract(
            file.readBytes(), "text/csv", file.name
        )
        return Attachment(
            name = file.name,
            mime = "text/csv",
            sizeBytes = file.length(),
            kind = AttachmentKind.TEXT,
            text = extracted.text
        )
    }

    @Test
    fun `a picked skill and a file, with nothing typed, still goes out with both`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = answer("تمت المطابقة")
        }
        val picked = pickReconciliation()
        val file = attachment()

        // No typed words at all: the skill and the file are the whole instruction.
        chat.send("", listOf(file))

        val request = server.takeRequest(5, TimeUnit.SECONDS)
        assertNotNull("the turn has to reach the provider, not be dropped by the guard", request)
        val body = request!!.body.readUtf8()

        // The file the user attached is in the request, with its rows and its name.
        assertTrue("the attached file's rows must be in the request", body.contains("Supplier payment"))
        assertTrue("the whole file, not a summary", body.contains("2026-11-09,Supplier payment,-1450.75"))
        assertTrue("the file must be labelled for the model", body.contains("bank-statement-nov.csv"))

        // The skill's own body is in the request, so the model knows what to do with the file.
        val record = store.records.value.first()
        val reconciliation = record.skills.first { it.name == "reconciliation" }
        val installed = store.readInstalledFile(record, reconciliation.entryPath)!!
        val fingerprint = installed.lines().map { it.trim() }
            .first { it.length > 40 && !it.startsWith("#") }
        assertTrue(
            "the skill's SKILL.md has to travel with the turn, looked for: ${fingerprint.take(60)}",
            body.contains(fingerprint)
        )
        assertTrue("under the heading that says it is this turn's skill", body.contains("## Skill: reconciliation"))

        // The turn is a real user message with words that name what arrived, not an empty bubble.
        val user = chat.messages.value.last { it.role == ChatMessage.Role.USER }
        assertTrue("the message the user sees names the file", user.content.contains("bank-statement-nov.csv"))
        assertTrue("and the skill it is for", user.content.contains(picked.name))
        assertTrue("the turn must not end in a failure: ${chat.status.value}", chat.status.value is ChatStatus.Idle)
        assertEquals(
            "تمت المطابقة",
            chat.messages.value.last { it.role == ChatMessage.Role.ASSISTANT }.content
        )
    }

    @Test
    fun `a bare token with nothing attached is still refused`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = answer("لا")
        }
        pickReconciliation()
        val before = chat.messages.value.size

        // The token names the skill, but with no words and no file there is nothing to do with it.
        chat.send("/reconciliation", emptyList())

        assertEquals("nothing may be sent", null, server.takeRequest(1, TimeUnit.SECONDS))
        assertEquals("and no message may be added", before, chat.messages.value.size)
        assertFalse(
            "the token is not words the user wrote",
            chat.messages.value.any { it.content.contains("/reconciliation") }
        )
    }
}
