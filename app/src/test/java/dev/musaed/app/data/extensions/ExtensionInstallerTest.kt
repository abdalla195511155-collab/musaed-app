package dev.musaed.app.data.extensions

import dev.musaed.app.data.GitHubClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The whole import path against recorded GitHub responses: no test here touches the network.
 * Fixtures live in `src/test/resources/fixtures/github`.
 */
class ExtensionInstallerTest {

    private lateinit var server: MockWebServer
    private lateinit var installer: ExtensionInstaller

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        installer = ExtensionInstaller(
            github = GitHubClient(
                tokenProvider = { "gh-token" },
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

    private fun respond(vararg routes: Pair<String, String>) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val body = routes.firstOrNull { path.contains(it.first) }?.second
                    ?: return MockResponse().setResponseCode(404)
                        .setBody("""{"message":"Not Found"}""")
                return MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setBody(body)
            }
        }
    }

    /** The manifest text inside a recorded contents response, decoded. */
    private fun contentsText(name: String): String {
        val root = Json.parseToJsonElement(fixture(name)).jsonObject
        val content = root["content"]!!.jsonPrimitive.content
        return String(java.util.Base64.getMimeDecoder().decode(content), Charsets.UTF_8)
    }

    /** A recorded contents response for text we changed, so the API shape stays real. */
    private fun contentsJson(path: String, text: String): String {
        val encoded = java.util.Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))
        return """{"name":"${path.substringAfterLast('/')}","path":"$path","sha":"0123456789abcdef",""" +
            """"size":${text.toByteArray(Charsets.UTF_8).size},"type":"file","encoding":"base64",""" +
            """"content":"$encoded"}"""
    }

    private fun skillRepo() = respond(
        "contents/SKILL.md" to fixture("contents-skill-md.json"),
        "contents/references/matching-rules.md" to fixture("contents-ref.json"),
        "git/trees" to fixture("tree-skill.json"),
        "commits/" to fixture("commit.json"),
        "repos/acme/skills" to fixture("repo.json")
    )

    @Test
    fun `a skill repository becomes a plan with its files and its pinned commit`() = runBlocking {
        skillRepo()

        val plan = installer.analyse("https://github.com/acme/skills")

        assertEquals(ComponentKind.SKILL, plan.kind)
        assertEquals(ComponentRuntime.PROMPT, plan.runtime)
        assertEquals("مطابقة بنكية", plan.name)
        assertTrue(plan.installable)
        assertNull(plan.refusal)
        assertEquals("8c1f0d2b4a6e9f3c5d7b1a2e4f6c8d0b2a4c6e8f", plan.commit)

        val paths = plan.files.map { it.path }
        assertTrue(paths.contains("SKILL.md"))
        assertTrue(paths.contains("references/matching-rules.md"))
        // README.md is not declared and is not installed.
        assertFalse(paths.contains("README.md"))

        val entry = plan.files.first { it.path == "SKILL.md" }
        assertEquals(64, entry.sha256.length)
        assertEquals("entry", entry.role)
        assertTrue(entry.text.contains("المطابقة البنكية"))
    }

    @Test
    fun `the plan is not trusted and says so`() = runBlocking {
        skillRepo()
        val plan = installer.analyse("acme/skills")
        assertFalse(plan.verified)
        assertTrue(plan.warnings.any { it.contains("توقيع") })
        assertTrue(plan.warnings.any { it.contains("مجتمع") })
    }

    @Test
    fun `a repository of code is refused with a clear reason and an alternative`() = runBlocking {
        respond(
            "git/trees" to fixture("tree-code.json"),
            "commits/" to fixture("commit.json"),
            "repos/acme/runner" to fixture("repo-runner.json")
        )

        val plan = installer.analyse("acme/runner")

        assertFalse(plan.installable)
        val refusal = plan.refusal
        assertNotNull(refusal)
        assertTrue(refusal!!.reason.contains("main.py"))
        assertTrue(refusal.alternative.contains("MCP"))
        assertTrue(plan.files.isEmpty())
    }

    @Test
    fun `a repository root that holds components says where they are`() = runBlocking {
        respond(
            "git/trees" to fixture("tree-nested-skills.json"),
            "commits/" to fixture("commit.json"),
            "repos/acme/skills" to fixture("repo.json")
        )

        val plan = installer.analyse("acme/skills")

        assertFalse(plan.installable)
        // Both skill folders are importable: a skill that ships a script is supported now, and
        // the review says which of its files can run.
        assertEquals(listOf("skills/alpha", "skills/beta"), plan.candidates)
        assertNotNull(plan.refusal)
        assertTrue(plan.refusal!!.reason.contains("skills/alpha"))
        assertTrue(plan.refusal!!.alternative.contains("/tree/main/skills/alpha"))
    }

    @Test
    fun `a plugin manifest brings its permissions with the author's reasons`() = runBlocking {
        respond(
            "contents/musaed.extension.json" to fixture("contents-plugin-manifest.json"),
            "git/trees" to fixture("tree-plugin.json"),
            "commits/" to fixture("commit.json"),
            "repos/acme/rates" to fixture("repo-rates.json")
        )

        val plan = installer.analyse("acme/rates")

        assertEquals(ComponentKind.PLUGIN, plan.kind)
        assertEquals(ComponentRuntime.HTTP, plan.runtime)
        assertEquals("io.github.acme.rates", plan.id)
        assertEquals("0.9.0", plan.version)
        assertEquals("Apache-2.0", plan.license)
        assertTrue(plan.installable)

        val caps = plan.permissions.map { it.cap }
        assertEquals(listOf("net.host:api.acme.example", "secret.use:apiKey"), caps)
        assertEquals("نداء واجهة الأسعار", plan.permissions.first().reason)
        // The manifest asked for the badge; the app does not give it.
        assertFalse(plan.verified)
        assertTrue(plan.files.any { it.path == "musaed.extension.json" })
    }

    @Test
    fun `a manifest that asks for an unknown capability is refused`() = runBlocking {
        val broken = contentsJson(
            "musaed.extension.json",
            contentsText("contents-plugin-manifest.json").replace("net.host:api.acme.example", "device.admin")
        )
        respond(
            "contents/musaed.extension.json" to broken,
            "git/trees" to fixture("tree-plugin.json"),
            "commits/" to fixture("commit.json"),
            "repos/acme/rates" to fixture("repo-rates.json")
        )

        val plan = installer.analyse("acme/rates")

        assertFalse(plan.installable)
        assertNotNull(plan.refusal)
        assertEquals("المانيفست مرفوض", plan.refusal!!.title)
        assertTrue(plan.refusal!!.reason.contains("device.admin"))
    }

    @Test
    fun `a missing repository is a sentence, not a crash`() = runBlocking {
        respond() // every route 404s
        val thrown = runCatching { installer.analyse("acme/ghost") }.exceptionOrNull()
        assertTrue(thrown is ExtensionException)
        assertTrue(thrown!!.message!!.isNotBlank())
    }

    @Test
    fun `a malformed link never reaches the network`() = runBlocking {
        val thrown = runCatching { installer.analyse("https://gitlab.com/acme/skills") }
            .exceptionOrNull()
        assertTrue(thrown is ExtensionException)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a component that points at a file that is not there is refused`() = runBlocking {
        // A manifest that declares a resource the repository does not contain: the plan must
        // stop instead of installing a component that points at nothing.
        val manifest = contentsJson(
            "musaed.extension.json",
            contentsText("contents-plugin-manifest.json").replace(
                "\"permissions\":",
                "\"resources\": [{\"path\": \"references/missing.md\", \"bytes\": 10}],\n  \"permissions\":"
            )
        )
        respond(
            "contents/musaed.extension.json" to manifest,
            "git/trees" to fixture("tree-plugin.json"),
            "commits/" to fixture("commit.json"),
            "repos/acme/rates" to fixture("repo-rates.json")
        )

        val thrown = runCatching { installer.analyse("acme/rates") }.exceptionOrNull()
        assertTrue(thrown is ExtensionException)
        assertTrue(thrown!!.message!!.contains("missing.md"))
    }

    @Test
    fun `a token is sent for a private repository and the read still works`() = runBlocking {
        skillRepo()
        installer.analyse("acme/skills")
        val auth = (0 until server.requestCount)
            .mapNotNull { server.takeRequest().getHeader("Authorization") }
            .toSet()
        assertEquals(setOf("Bearer gh-token"), auth)
    }
}
