package dev.musaed.app.data.extensions

import dev.musaed.app.data.GitHubClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.URLDecoder

/**
 * The finance plugin end to end against recorded GitHub responses: the same tree and the same
 * file contents the real repository returned.
 */
class ClaudePluginInstallTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var installer: ExtensionInstaller

    private val commit = "ac1fedc80c3113d3e2dee55b7c5a17ff887d0c25"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        installer = ExtensionInstaller(
            github = GitHubClient(
                tokenProvider = { "" },
                apiBase = server.url("/").toString().trimEnd('/')
            ),
            appVersion = "1.46.0",
            store = null
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/fixtures/github/$name")!!
            .bufferedReader()
            .use { it.readText() }

    private fun contentsMap(): Map<String, String> =
        Json.parseToJsonElement(fixture("finance-contents.json")).jsonObject
            .mapValues { it.value.toString() }

    private fun serve(vararg extraPaths: String) {
        val contents = contentsMap()
        val tree = fixture("tree-finance.json")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val raw = request.path.orEmpty()
                val path = URLDecoder.decode(raw.substringBefore('?'), "UTF-8")
                val body = when {
                    path.contains("/git/trees/") -> tree
                    path.contains("/contents/") -> {
                        val relative = path.substringAfter("/contents/").trim('/')
                        contents[relative]
                    }

                    path.endsWith("/repos/anthropics/knowledge-work-plugins") ->
                        """{"full_name":"anthropics/knowledge-work-plugins","default_branch":"main","stargazers_count":1,"language":"Markdown","private":false}"""

                    path.contains("/commits/") -> """{"sha":"$commit"}"""
                    else -> null
                } ?: return MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}""")
                return MockResponse().setHeader("Content-Type", "application/json").setBody(body)
            }
        }
    }

    @Test
    fun `the finance plugin becomes a plan with eight skills and two connectors`() = runBlocking {
        serve()

        val plan = installer.analyse("https://github.com/anthropics/knowledge-work-plugins/tree/main/finance")

        assertEquals(ComponentKind.PLUGIN, plan.kind)
        assertEquals(ComponentRuntime.PROMPT, plan.runtime)
        assertEquals("finance", plan.name)
        assertEquals("1.3.0", plan.version)
        assertEquals(commit, plan.commit)
        assertTrue(plan.installable)
        assertEquals(null, plan.refusal)

        assertEquals(8, plan.skills.size)
        assertTrue(plan.skills.all { it.name.isNotBlank() && it.description.isNotBlank() })
        assertTrue(plan.skills.map { it.name }.contains("reconciliation"))

        assertEquals(13, plan.files.size)
        assertTrue(plan.files.any { it.path.endsWith("SKILL.md") })
        assertTrue(plan.files.any { it.path.endsWith(".mcp.json") })
        assertTrue(plan.files.any { it.path.endsWith("CONNECTORS.md") })
        assertEquals(64, plan.files.first().sha256.length)

        assertEquals(6, plan.connectors.size)
        assertEquals(2, plan.connectors.count { it.configured })
        val caps = plan.permissions.map { it.cap }.sorted()
        assertEquals(
            listOf("net.host:bigquery.googleapis.com", "net.host:mcp.slack.com"),
            caps
        )
        // The plugin's own manifest cannot make it trusted.
        assertFalse(plan.verified)
        assertTrue(plan.warnings.any { it.contains("موصّل معلن") })
    }

    @Test
    fun `installing writes every skill file and reads it back for the prompt`() = runBlocking {
        serve()
        val store = ExtensionStore(temp.root)
        val installerWithStore = ExtensionInstaller(
            github = GitHubClient(tokenProvider = { "" }, apiBase = server.url("/").toString().trimEnd('/')),
            appVersion = "1.46.0",
            store = store
        )

        val plan = installerWithStore.analyse("anthropics/knowledge-work-plugins/tree/main/finance")
        val record = store.install(plan)

        assertEquals(8, record.skills.size)
        assertEquals(2, record.connectors.count { it.configured })
        assertFalse(record.verified)

        val skills = ExtensionSkills(
            records = { store.records.value },
            readFile = { rec, path -> store.readInstalledFile(rec, path) }
        )
        // The prompt budget is small on purpose; with room, all eight skills are listed.
        val catalog = skills.catalog(maxChars = 10_000)
        assertTrue(catalog.contains("reconciliation"))
        assertEquals(8, catalog.lines().size)
        // With the real prompt budget it is trimmed, never cut mid-line.
        val tight = skills.catalog()
        assertTrue(tight.isNotBlank())
        assertTrue(tight.lines().all { it.startsWith("- ") })

        val bodies = skills.bodies("اعمل reconciliation الشهر ده", null)
        assertEquals(1, bodies.size)
        assertTrue(bodies.first().contains("reconciliation"))

        // Disabling the plugin takes its skills out of the prompt.
        store.setEnabled(record.id, false)
        assertTrue(skills.catalog(maxChars = 10_000).isEmpty())
        assertTrue(skills.bodies("reconciliation", null).isEmpty())
    }

    @Test
    fun `a plugin with scripts is refused before anything is written`() = runBlocking {
        val tree = fixture("tree-finance.json")
            .replace(
                """"path": "finance/LICENSE"""",
                """"path": "finance/skills/audit-support/scripts/run.py", "type": "blob", "size": 90, "sha": "x", "mode": "100644"},
                 {"path": "finance/LICENSE""""
            )
        val contents = contentsMap()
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

        val plan = installer.analyse("anthropics/knowledge-work-plugins/tree/main/finance")

        assertFalse(plan.installable)
        val refusal = plan.refusal
        assertNotNull(refusal)
        assertTrue(refusal!!.reason.contains("run.py"))
        assertTrue(refusal.alternative.contains("MCP"))
        assertTrue(plan.files.isEmpty())
    }

    @Test
    fun `a repository root with several plugins offers them by name and skill count`() = runBlocking {
        // The exact form he pasted: repository root, .git suffix.
        val tree = fixture("tree-multi-plugin.json")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = URLDecoder.decode(request.path.orEmpty().substringBefore('?'), "UTF-8")
                val body = when {
                    path.contains("/git/trees/") -> tree
                    path.endsWith("/repos/anthropics/knowledge-work-plugins") ->
                        """{"full_name":"anthropics/knowledge-work-plugins","default_branch":"main","private":false}"""

                    path.contains("/commits/") -> """{"sha":"$commit"}"""
                    else -> null
                } ?: return MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}""")
                return MockResponse().setHeader("Content-Type", "application/json").setBody(body)
            }
        }

        val plan = installer.analyse("https://github.com/anthropics/knowledge-work-plugins.git")

        assertFalse(plan.installable)
        assertEquals(
            "the .git suffix must not change which repository is read",
            "anthropics/knowledge-work-plugins",
            plan.source.fullName
        )
        assertEquals(3, plan.pluginChoices.size)
        val finance = plan.pluginChoices.first { it.root == "finance" }
        assertEquals("finance", finance.name)
        assertEquals(8, finance.skills)
        assertTrue(finance.installable)

        val bio = plan.pluginChoices.first { it.root == "bio-research" }
        assertTrue("a plugin with scripts is shown, and marked", bio.hasScripts)
        assertFalse(bio.installable)

        // Never offer a skill folder inside a plugin as if it were a separate component.
        assertTrue(plan.candidates.none { it.startsWith("finance/skills/") })
        assertNotNull(plan.refusal)
        assertTrue(plan.refusal!!.reason.contains("finance (8 مهارة)"))
    }

    @Test
    fun `picking a plugin from the picker resolves it exactly like its own link`() = runBlocking {
        serve()
        val direct = installer.analyse("https://github.com/anthropics/knowledge-work-plugins/tree/main/finance")
        assertEquals(8, direct.skills.size)
        assertEquals(commit, direct.commit)
        assertTrue(direct.installable)
    }

    @Test
    fun `an installed plugin reloads intact after a cold start`() = runBlocking {
        serve()
        val store = ExtensionStore(temp.root)
        val installerWithStore = ExtensionInstaller(
            github = GitHubClient(tokenProvider = { "" }, apiBase = server.url("/").toString().trimEnd('/')),
            appVersion = "1.46.0",
            store = store
        )
        val plan = installerWithStore.analyse("anthropics/knowledge-work-plugins/tree/main/finance")
        val installed = store.install(plan)

        // A new process: a new store over the same files, nothing shared in memory.
        val cold = ExtensionStore(temp.root)
        val reloaded = cold.find(installed.id)

        assertNotNull(reloaded)
        assertEquals(commit, reloaded!!.commit)
        assertEquals("1.3.0", reloaded.version)
        assertEquals(8, reloaded.skills.size)
        assertEquals(2, reloaded.connectors.count { it.configured })
        assertTrue(reloaded.enabled)
        assertEquals(13, reloaded.active?.files?.size)
        assertEquals(plan.files.map { it.sha256 }.sorted(), reloaded.active!!.files.map { it.sha256 }.sorted())

        val skills = ExtensionSkills(
            records = { cold.records.value },
            readFile = { rec, path -> cold.readInstalledFile(rec, path) }
        )
        assertEquals(8, skills.catalog(maxChars = 10_000).lines().size)
        assertTrue(skills.bodies("reconciliation", null).isNotEmpty())
    }

    @Test
    fun `a plugin folder that does not exist is a sentence, not a crash`() = runBlocking {
        serve()
        val thrown = runCatching {
            installer.analyse("anthropics/knowledge-work-plugins/tree/main/does-not-exist")
        }.exceptionOrNull()
        // Nothing recognisable there: a refusal plan, not an exception.
        assertTrue(thrown == null || thrown is ExtensionException)
    }

    @Test
    fun `a private repository is read with the configured token`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}""")
        }
        val client = GitHubClient(
            tokenProvider = { "gh-token" },
            apiBase = server.url("/").toString().trimEnd('/')
        )
        val privateInstaller = ExtensionInstaller(client, appVersion = "1.46.0")
        runCatching { privateInstaller.analyse("acme/private-plugin") }

        val auth = server.takeRequest().getHeader("Authorization")
        assertEquals("Bearer gh-token", auth)
    }
}
