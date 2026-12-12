package dev.musaed.app.data.extensions

import dev.musaed.app.data.GitHubClient
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.URLDecoder
import java.util.Base64

/**
 * `plugin@owner/repo`: the install unit Claude uses, resolved against the repository's catalog.
 *
 * Claude writes `plugin@marketplace` because it keeps a list of marketplaces it added. This app
 * has no such list - the only thing it can reach is a repository - so the marketplace half is the
 * repository and the plugin half is looked up in that repository's own catalog. The cases that
 * matter are the three answers it can give: install that folder, it lives elsewhere, no such name.
 */
class PluginAtMarketplaceTest {

    private lateinit var server: MockWebServer
    private lateinit var installer: ExtensionInstaller

    private val commit = "ac1fedc80c3113d3e2dee55b7c5a17ff887d0c25"

    private val marketplace = """{
      "name": "knowledge-work-plugins",
      "plugins": [
        {"name": "finance", "displayName": "Finance", "source": "./finance", "description": "Books and close."},
        {"name": "noibu", "displayName": "Noibu", "source": {
          "source": "git-subdir",
          "url": "https://github.com/Noibu/ai-plugin.git",
          "path": "src",
          "ref": "main",
          "sha": "9fa2eddc3a86937b7956dedfaab32fac6cabf868"
        }},
        {"name": "audit", "displayName": "Audit", "source": {
          "source": "git-subdir",
          "url": "https://github.com/acme/audit-plugin",
          "path": "plugins/audit",
          "sha": "1111222233334444555566667777888899990000"
        }}
      ]
    }"""

    private val files = mapOf(
        "finance/.claude-plugin/plugin.json" to """{"name":"finance","version":"1.3.0","description":"Books and close."}""",
        "finance/skills/report/SKILL.md" to "# Report\n\nWrite the report.\n",
        "finance/CONNECTORS.md" to "# Connectors\n\nNone.\n"
    )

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

    /** Another repository the catalog points at, at the sha it pins. */
    private val elsewhere = mapOf(
        "noibu" to Elsewhere(
            repo = "Noibu/ai-plugin",
            sha = "9fa2eddc3a86937b7956dedfaab32fac6cabf868",
            prefix = "src",
            skill = "sessions",
            name = "noibu"
        ),
        "audit" to Elsewhere(
            repo = "acme/audit-plugin",
            sha = "1111222233334444555566667777888899990000",
            prefix = "plugins/audit",
            skill = "findings",
            name = "audit"
        )
    )

    private data class Elsewhere(
        val repo: String,
        val sha: String,
        val prefix: String,
        val skill: String,
        val name: String
    )

    private fun serve() {
        val tree = """{"truncated":false,"tree":[
            ${files.keys.joinToString(",") { """{"path":"$it","type":"blob","size":10,"sha":"sha"}""" }},
            {"path":".claude-plugin/marketplace.json","type":"blob","size":10,"sha":"sha"}
        ]}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = URLDecoder.decode(request.path.orEmpty().substringBefore('?'), "UTF-8")
                val other = elsewhere.values.firstOrNull { path.contains("/repos/${it.repo}") }
                if (other != null) {
                    val otherTree = """{"truncated":false,"tree":[
                        {"path":"${other.prefix}/.claude-plugin/plugin.json","type":"blob","size":10,"sha":"sha"},
                        {"path":"${other.prefix}/skills/${other.skill}/SKILL.md","type":"blob","size":10,"sha":"sha"}
                    ]}"""
                    val body = when {
                        path.contains("/git/trees/") -> otherTree
                        path.contains("/contents/") -> {
                            val relative = path.substringAfter("/contents/").trim('/')
                            val text = when (relative) {
                                "${other.prefix}/.claude-plugin/plugin.json" ->
                                    """{"name":"${other.name}","version":"0.1.0","description":"From another repo."}"""
                                "${other.prefix}/skills/${other.skill}/SKILL.md" ->
                                    "# ${other.skill}\n\nDo the thing.\n"
                                else -> null
                            }
                            text?.let {
                                """{"size":${it.length},"encoding":"base64","content":"${Base64.getEncoder().encodeToString(it.toByteArray())}"}"""
                            }
                        }
                        path.endsWith("/repos/${other.repo}") ->
                            """{"full_name":"${other.repo}","default_branch":"main","stargazers_count":1,"language":"Markdown","private":false}"""
                        path.contains("/commits/") -> """{"sha":"${other.sha}"}"""
                        else -> null
                    } ?: return MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}""")
                    return MockResponse().setHeader("Content-Type", "application/json").setBody(body)
                }
                val body = when {
                    path.contains("/git/trees/") -> tree
                    path.contains("/contents/") -> {
                        val relative = path.substringAfter("/contents/").trim('/')
                        val text = if (relative == MARKETPLACE_CATALOG) marketplace else files[relative]
                        text?.let {
                            """{"size":${it.length},"encoding":"base64","content":"${Base64.getEncoder().encodeToString(it.toByteArray())}"}"""
                        }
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
    fun `a name and a repository install that plugin's folder`() = runBlocking {
        serve()
        val plan = installer.analyse("finance@anthropics/knowledge-work-plugins")

        assertNull("nothing refused: ${plan.refusal?.title}", plan.refusal)
        assertEquals("finance", plan.name)
        assertEquals(ComponentKind.PLUGIN, plan.kind)
        assertEquals(commit, plan.commit)
        assertTrue("its skill is in the plan", plan.skills.any { it.name == "report" })
    }

    @Test
    fun `a name whose files live elsewhere is read there, at the sha the catalog pins`() = runBlocking {
        serve()
        val plan = installer.analyse("noibu@anthropics/knowledge-work-plugins")

        assertNull("not refused: ${plan.refusal?.title}", plan.refusal)
        assertEquals("Noibu/ai-plugin", plan.source.fullName)
        assertEquals("9fa2eddc3a86937b7956dedfaab32fac6cabf868", plan.commit)
        assertEquals("src", plan.source.path)
        assertEquals("noibu", plan.name)
        assertTrue("its own skill came with it", plan.skills.any { it.name == "sessions" })
    }

    @Test
    fun `a second plugin from a second repository proves it is not one name's case`() = runBlocking {
        serve()
        val plan = installer.analyse("audit@anthropics/knowledge-work-plugins")

        assertNull("not refused: ${plan.refusal?.title}", plan.refusal)
        assertEquals("acme/audit-plugin", plan.source.fullName)
        assertEquals("1111222233334444555566667777888899990000", plan.commit)
        assertEquals("plugins/audit", plan.source.path)
        assertTrue("its own skill came with it", plan.skills.any { it.name == "findings" })
    }

    @Test
    fun `a name the catalog does not have is refused with the names it does have`() = runBlocking {
        serve()
        val plan = installer.analyse("ledger@anthropics/knowledge-work-plugins")

        val refusal = plan.refusal
        assertNotNull("the import is refused", refusal)
        assertTrue("the missing name is quoted: ${refusal!!.title}", refusal.title.contains("ledger"))
        assertTrue("and what is there is listed: ${refusal.reason}", refusal.reason.contains("finance"))
    }

    @Test
    fun `only the plugin-at-repository form is that form`() {
        assertEquals(
            "finance",
            ExtensionUrl.parsePluginSpec("finance@anthropics/knowledge-work-plugins")?.plugin
        )
        assertEquals(
            "anthropics/knowledge-work-plugins",
            ExtensionUrl.parsePluginSpec("finance@anthropics/knowledge-work-plugins")?.source?.fullName
        )
        assertNull("a plain repo is not a plugin spec", ExtensionUrl.parsePluginSpec("anthropics/knowledge-work-plugins"))
        assertNull(
            "a link is a link, not a spec",
            ExtensionUrl.parsePluginSpec("https://github.com/anthropics/knowledge-work-plugins")
        )
        assertNull("two at-signs are not a spec", ExtensionUrl.parsePluginSpec("a@b@c/d"))
        assertNull("an empty name is not a spec", ExtensionUrl.parsePluginSpec("@anthropics/knowledge-work-plugins"))
        assertNull("a name with no repository is not a spec", ExtensionUrl.parsePluginSpec("finance@"))
    }
}
