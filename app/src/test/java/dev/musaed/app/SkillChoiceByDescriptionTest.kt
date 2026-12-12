package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.GitHubClient
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.OpenAiClient
import dev.musaed.app.data.ProjectStore
import dev.musaed.app.data.SettingsCrypto
import dev.musaed.app.data.SettingsStorage
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.SkillsRepository
import dev.musaed.app.data.extensions.ExtensionInstaller
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.ExtensionStore
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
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
 * A skill is chosen by what it does, not by whether its name happens to be in the message.
 *
 * Claude lists every skill's name and description and lets the model decide, and the body is read
 * only when it decides. Musaed used to do neither: the body was loaded when the raw message
 * contained the skill's name, and the prompt told the model it could only be invoked by typing
 * `/skill-name`. These cases drive real turns for two different plugins - finance, which is all
 * skills, and product-management, which also ships commands - and assert the line the model reads,
 * the file it can then read, and that the body no longer arrives by accident.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SkillChoiceByDescriptionTest {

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

    private lateinit var github: MockWebServer
    private lateinit var provider: MockWebServer
    private lateinit var settings: SettingsStore
    private lateinit var store: ExtensionStore
    private lateinit var skills: SkillsRepository
    private val bodies = mutableListOf<String>()

    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/fixtures/github/$name")!!.bufferedReader().use { it.readText() }

    private fun contents(plugin: String): Map<String, String> =
        Json.parseToJsonElement(fixture("$plugin-contents.json")).jsonObject
            .mapValues { it.value.toString() }

    @Before
    fun setUp() {
        val finance = contents("finance")
        val product = contents("product-management")
        val all = finance + product
        // One tree for the repository: the installer asks for the repo's tree, not per plugin.
        val financeTree = Json.parseToJsonElement(fixture("tree-finance.json")).jsonObject
        val productTree = Json.parseToJsonElement(fixture("tree-product-management.json")).jsonObject
        val mergedTree = kotlinx.serialization.json.JsonObject(
            mapOf(
                "sha" to kotlinx.serialization.json.JsonPrimitive("merged"),
                "truncated" to kotlinx.serialization.json.JsonPrimitive(false),
                "tree" to kotlinx.serialization.json.JsonArray(
                    (financeTree["tree"] as kotlinx.serialization.json.JsonArray).toList() +
                        (productTree["tree"] as kotlinx.serialization.json.JsonArray).toList()
                )
            )
        ).toString()

        github = MockWebServer()
        github.start()
        github.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = URLDecoder.decode(request.path.orEmpty().substringBefore('?'), "UTF-8")
                val body = when {
                    path.contains("/git/trees/") -> mergedTree
                    path.contains("/contents/") -> all[path.substringAfter("/contents/").trim('/')]
                    path.endsWith("/repos/anthropics/knowledge-work-plugins") ->
                        """{"full_name":"anthropics/knowledge-work-plugins","default_branch":"main","private":false}"""
                    path.contains("/commits/") -> """{"sha":"ac1fedc80c3113d3e2dee55b7c5a17ff887d0c25"}"""
                    else -> null
                } ?: return MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}""")
                return MockResponse().setHeader("Content-Type", "application/json").setBody(body)
            }
        }

        val context = ApplicationProvider.getApplicationContext<Application>()
        store = ExtensionStore(context.filesDir)
        val installer = ExtensionInstaller(
            github = GitHubClient(tokenProvider = { "" }, apiBase = github.url("/").toString().trimEnd('/')),
            appVersion = "1.48.0",
            store = store
        )
        for (url in listOf(
            "https://github.com/anthropics/knowledge-work-plugins/tree/main/finance",
            "https://github.com/anthropics/knowledge-work-plugins/tree/main/product-management"
        )) {
            val plan = runBlocking { installer.analyse(url) }
            assertTrue("$url has to be installable", plan.installable)
            store.install(plan)
        }

        skills = SkillsRepository(
            context,
            ExtensionSkills(
                records = { store.records.value },
                readFile = { record, path -> store.readInstalledFile(record, path) }
            )
        )

        provider = MockWebServer()
        provider.start()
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
        github.shutdown()
        provider.shutdown()
    }

    private fun chat(): ChatRepository {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val addOns = AddOnStore(app)
        val pluginSkills = ExtensionSkills(
            records = { store.records.value },
            readFile = { record, path -> store.readInstalledFile(record, path) }
        )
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

    private fun sse(vararg events: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "data: $it\n\n" })

    private fun toolCall(id: String, name: String, arguments: String): MockResponse = sse(
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$id","function":{"name":"$name",""" +
            """"arguments":${quote(arguments)}}}]}}]}""",
        "[DONE]"
    )

    private fun answer(text: String): MockResponse = sse(
        """{"choices":[{"delta":{"content":${quote(text)}}}]}""",
        "[DONE]"
    )

    private fun quote(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun script(vararg responses: () -> MockResponse) {
        val round = AtomicInteger(0)
        provider.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                bodies += request.body.readUtf8()
                val index = round.getAndIncrement()
                return responses.getOrElse(index) { responses.last() }()
            }
        }
    }

    /** The model reads a skill's file, and the body it gets back is the plugin's own. */
    private fun readsAndFollows(component: String, path: String, marker: String, message: String) {
        script(
            {
                toolCall(
                    "c1",
                    "musaed__read_skill_file",
                    """{"path":"$component/$path"}"""
                )
            },
            { answer("ماشي، هشتغل بالخطوات دي.") }
        )

        val chat = chat()
        runBlocking { chat.send(message) }

        val first = bodies.first()
        assertTrue(
            "the catalog has to name the file, or the model cannot choose: $first",
            first.contains("(read $component/$path)")
        )
        val second = bodies[1]
        assertTrue(
            "the skill's own text has to come back to the model: ${second.take(400)}",
            second.contains(marker)
        )
        assertTrue(
            "and the tool turn is in the transcript",
            chat.messages.value.any { it.role == ChatMessage.Role.TOOL && it.content.contains(marker) }
        )
    }

    @Test
    fun `the model chooses finance's reconciliation skill by what it does and reads its file`() {
        readsAndFollows(
            component = "finance",
            path = "skills/reconciliation/SKILL.md",
            marker = "GL to Subledger Reconciliation",
            message = "طابق كشف البنك مع دفتر الأستاذ لشهر نوفمبر"
        )
    }

    @Test
    fun `the same works for a second plugin with a different shape`() {
        readsAndFollows(
            component = "product-management",
            path = "skills/sprint-planning/SKILL.md",
            marker = "What I Need From You",
            message = "خطط السبرنت الجاي"
        )
    }

    @Test
    fun `a skill name in the message no longer drags the body in by itself`() {
        val chat = chat()
        val prompt = chat.buildSystemPrompt(userText = "اعمل reconciliation للشهر ده")

        assertTrue(
            "the list still names it, so the model can choose it: $prompt",
            prompt.contains("reconciliation")
        )
        assertFalse(
            "but the body is not in the prompt until the model asks for it",
            prompt.contains("GL to Subledger Reconciliation")
        )
    }
}
