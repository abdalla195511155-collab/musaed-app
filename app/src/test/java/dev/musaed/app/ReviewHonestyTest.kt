package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.GitHubClient
import dev.musaed.app.data.extensions.ExtensionInstaller
import dev.musaed.app.data.extensions.ExtensionStore
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.NotImported
import dev.musaed.app.data.extensions.notImportedLines
import java.net.URLDecoder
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

/**
 * The review screen has to say what it cannot do before the install, not after.
 *
 * A Claude plugin can ship commands, agents and hooks. Musaed keeps their files and runs none of
 * them. A review that lists only what it imports promises the rest by saying nothing, and the
 * person finds out when a command they saw in the plugin's README does nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReviewHonestyTest {

    private lateinit var github: MockWebServer
    private lateinit var store: ExtensionStore

    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/fixtures/github/$name")!!.bufferedReader().use { it.readText() }

    private fun contents(plugin: String): Map<String, String> =
        Json.parseToJsonElement(fixture("$plugin-contents.json")).jsonObject
            .mapValues { it.value.toString() }

    @Before
    fun setUp() {
        val all = contents("finance") + contents("product-management")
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
    }

    @After
    fun tearDown() {
        github.shutdown()
    }

    private fun plan(path: String): InstallPlan {
        val installer = ExtensionInstaller(
            github = GitHubClient(tokenProvider = { "" }, apiBase = github.url("/").toString().trimEnd('/')),
            appVersion = "1.48.0",
            store = store
        )
        return runBlocking {
            installer.analyse("https://github.com/anthropics/knowledge-work-plugins/tree/main/$path")
        }
    }

    @Test
    fun `a plugin with a command says so before it is installed`() {
        val plan = plan("product-management")
        assertTrue("the plugin has to be installable first", plan.installable)

        val commands = plan.notImported.firstOrNull { it.kind == NotImported.COMMANDS }
        assertTrue("product-management ships commands/brainstorm.md, and the plan must know it", commands != null)
        assertEquals(1, commands!!.count)
        assertTrue(
            "and name the file it found: ${commands.example}",
            commands.example.endsWith("commands/brainstorm.md")
        )
        val lines = plan.notImportedLines()
        assertTrue(
            "the review says it in words the user reads: $lines",
            lines.any { it.contains("الأوامر: 1") && it.contains("مش بتشتغل كأوامر لسه") }
        )
    }

    @Test
    fun `a plugin with no commands and no hooks says nothing extra`() {
        val plan = plan("finance")
        assertTrue("finance has to be installable", plan.installable)
        assertFalse(
            "nothing is claimed about commands that do not exist: ${plan.notImportedLines()}",
            plan.notImported.any { it.kind == NotImported.COMMANDS }
        )
        assertEquals(emptyList<String>(), plan.notImportedLines())
    }
}
