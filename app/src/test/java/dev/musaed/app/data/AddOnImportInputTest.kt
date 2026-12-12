package dev.musaed.app.data

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64

/**
 * What the install dialog accepts. The dialog used to take owner/repo only and read a manifest at
 * the root, so the Claude plugin repository - which keeps every plugin in its own folder behind a
 * catalog - was refused with "no addon.json and no SKILL.md" on a real phone. These pin the input
 * forms the library screen already accepted, the plugins-in-folders answer, and the legacy import
 * that must keep working.
 */
class AddOnImportInputTest {

    private lateinit var server: MockWebServer
    private lateinit var installer: AddOnInstaller

    private var owner = "anthropics"
    private var repo = "knowledge-work-plugins"
    private var files: Map<String, String> = emptyMap()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        installer = AddOnInstaller(
            GitHubClient(tokenProvider = { "" }, apiBase = server.url("/").toString().trimEnd('/'))
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun json(body: String) = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun notFound() = MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}""")

    /** Serves a repository whose files are [contents], keyed by their path inside it. */
    private fun serve(ownerName: String, repoName: String, contents: Map<String, String>) {
        owner = ownerName
        repo = repoName
        files = contents
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val prefix = "/repos/$owner/$repo"
                if (!path.startsWith(prefix)) return notFound()
                val rest = path.removePrefix(prefix).substringBefore('?')
                return when {
                    rest.isEmpty() -> json(
                        """{"full_name":"$owner/$repo","description":"a repository","default_branch":"main"}"""
                    )
                    rest.startsWith("/commits/") -> json("""{"sha":"c0ffee0000000000000000000000000000000000"}""")
                    rest.startsWith("/git/trees/") -> json(tree())
                    rest.startsWith("/contents/") -> contents(rest.removePrefix("/contents/"))
                    else -> notFound()
                }
            }
        }
    }

    private fun tree(): String {
        val entries = files.entries.joinToString(",") { (path, text) ->
            """{"path":"$path","type":"blob","size":${text.toByteArray().size},"sha":"${"a".repeat(40)}"}"""
        }
        return """{"sha":"c0ffee","truncated":false,"tree":[$entries]}"""
    }

    private fun contents(path: String): MockResponse {
        files[path]?.let { text ->
            val encoded = Base64.getMimeEncoder().encodeToString(text.toByteArray())
            return json(
                """{"name":"${path.substringAfterLast('/')}","path":"$path","type":"file",""" +
                    """"size":${text.toByteArray().size},"encoding":"base64","content":"$encoded"}"""
            )
        }
        // The root listing has no prefix, so the children of "" are the first segment of every path.
        val prefix = if (path.isBlank()) "" else "$path/"
        val children = files.keys
            .filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix).substringBefore('/') }
            .distinct()
        if (children.isEmpty()) return notFound()
        val entries = children.joinToString(",") { name ->
            val isDir = files.keys.any { it.startsWith("$prefix$name/") }
            val type = if (isDir) "dir" else "file"
            val size = if (isDir) 0 else (files["$prefix$name"] ?: "").toByteArray().size
            val full = "$prefix$name"
            """{"name":"$name","path":"$full","type":"$type","size":$size}"""
        }
        return json("[$entries]")
    }

    private fun skill(name: String) = """
        ---
        name: $name
        description: does $name
        ---

        Steps for $name.
    """.trimIndent()

    // ---- the legacy import that has to keep working --------------------------------

    @Test
    fun `an add-on with a manifest at the repository root still imports`() = runBlocking {
        serve(
            "acme", "addons",
            mapOf(
                "addon.json" to """{"name":"Weekly review","description":"turns notes into a plan","type":"مهارة","version":"1.2.0"}""",
                "SKILL.md" to skill("weekly")
            )
        )

        val addOn = installer.inspect("acme/addons")

        assertEquals("acme/addons", addOn.id)
        assertEquals("acme/addons", addOn.source)
        assertEquals("Weekly review", addOn.name)
        assertEquals("1.2.0", addOn.version)
        assertTrue("the skill body has to come with it", addOn.skills.isNotEmpty())
    }

    @Test
    fun `a full github link without a suffix still imports`() = runBlocking {
        serve(
            "acme", "addons",
            mapOf(
                "addon.json" to """{"name":"Weekly review","type":"مهارة"}""",
                "SKILL.md" to skill("weekly")
            )
        )

        val addOn = installer.inspect("https://github.com/acme/addons")

        assertEquals("acme/addons", addOn.id)
        assertTrue(addOn.skills.isNotEmpty())
    }

    // ---- the input the user pasted, and the repository it points at -----------------

    @Test
    fun `the clone url with the git suffix reaches the one plugin in the repository`() = runBlocking {
        serve(
            "anthropics", "knowledge-work-plugins",
            mapOf(
                "README.md" to "plugins live in folders",
                ".claude-plugin/marketplace.json" to """{"plugins":[{"name":"finance","source":"./finance"}]}""",
                "finance/.claude-plugin/plugin.json" to """{"name":"finance"}""",
                "finance/skills/bank-reconcile/SKILL.md" to skill("bank-reconcile")
            )
        )

        val addOn = installer.inspect("https://github.com/anthropics/knowledge-work-plugins.git")

        assertEquals("anthropics/knowledge-work-plugins/finance", addOn.id)
        assertEquals("anthropics/knowledge-work-plugins/finance", addOn.source)
        assertTrue("the plugin's own skills have to come with it", addOn.skills.isNotEmpty())
    }

    @Test
    fun `a folder link reads that folder`() = runBlocking {
        serve(
            "anthropics", "knowledge-work-plugins",
            mapOf(
                ".claude-plugin/marketplace.json" to """{"plugins":[{"name":"finance","source":"./finance"}]}""",
                "finance/.claude-plugin/plugin.json" to """{"name":"finance"}""",
                "finance/skills/bank-reconcile/SKILL.md" to skill("bank-reconcile")
            )
        )

        val addOn = installer.inspect(
            "https://github.com/anthropics/knowledge-work-plugins/tree/main/finance"
        )

        assertEquals("anthropics/knowledge-work-plugins/finance", addOn.id)
        assertEquals("bank-reconcile", addOn.skills.first().name)
    }

    @Test
    fun `a repository of several plugins answers with the choices, not a refusal`() = runBlocking {
        serve(
            "anthropics", "knowledge-work-plugins",
            mapOf(
                ".claude-plugin/marketplace.json" to
                    """{"plugins":[{"name":"finance","source":"./finance"},{"name":"legal","source":"./legal"}]}""",
                "finance/.claude-plugin/plugin.json" to """{"name":"finance"}""",
                "finance/skills/bank-reconcile/SKILL.md" to skill("bank-reconcile"),
                "legal/.claude-plugin/plugin.json" to """{"name":"legal"}""",
                "legal/skills/contracts/SKILL.md" to skill("contracts")
            )
        )

        val failure = runCatching {
            installer.inspect("https://github.com/anthropics/knowledge-work-plugins")
        }.exceptionOrNull()

        assertTrue("expected the choices, got $failure", failure is AddOnInstaller.ChoicesNeeded)
        val choices = failure as AddOnInstaller.ChoicesNeeded
        assertEquals("anthropics/knowledge-work-plugins", choices.repo)
        assertEquals(listOf("finance", "legal"), choices.options.map { it.name }.sorted())
    }

    @Test
    fun `a repository with nothing to install still says so`() = runBlocking {
        serve("acme", "empty", mapOf("README.md" to "nothing here"))

        val failure = runCatching { installer.inspect("acme/empty") }.exceptionOrNull()

        assertTrue(
            "expected the plain refusal, got $failure",
            failure is GitHubException && failure.message.orEmpty().contains("No addon.json")
        )
    }
}
