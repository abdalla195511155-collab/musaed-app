package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.GitHubClient
import dev.musaed.app.data.SkillsRepository
import dev.musaed.app.data.extensions.ExtensionInstaller
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.ExtensionStore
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `read_skill_file` on a file that belongs to an imported component.
 *
 * An imported plugin's skill body points at files next to it, and those files are in the
 * component's installed copy. The tool only looked in the app's own skills folder and the bundled
 * assets, so it answered "no file at that path" about a file that was on disk the whole time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PluginSkillFileTest {

    private lateinit var server: MockWebServer
    private lateinit var store: ExtensionStore
    private lateinit var skills: SkillsRepository

    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/fixtures/github/$name")!!
            .bufferedReader()
            .use { it.readText() }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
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
                    path.contains("/commits/") -> """{"sha":"ac1fedc80c3113d3e2dee55b7c5a17ff887d0c25"}"""
                    else -> null
                } ?: return MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}""")
                return MockResponse().setHeader("Content-Type", "application/json").setBody(body)
            }
        }

        val context = ApplicationProvider.getApplicationContext<Application>()
        store = ExtensionStore(context.filesDir)
        val installer = ExtensionInstaller(
            github = GitHubClient(tokenProvider = { "" }, apiBase = server.url("/").toString().trimEnd('/')),
            appVersion = "1.48.0",
            store = store
        )
        val plan = runBlocking {
            installer.analyse("https://github.com/anthropics/knowledge-work-plugins/tree/main/finance")
        }
        assertTrue("the finance plugin has to be installable", plan.installable)
        store.install(plan)

        skills = SkillsRepository(
            context,
            ExtensionSkills(
                records = { store.records.value },
                readFile = { record, path -> store.readInstalledFile(record, path) }
            )
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `a file inside an imported component can be read by component-name and path`() {
        val result = skills.readSkillFile("finance/CONNECTORS.md")
        assertTrue("the file is on disk, so it has to be readable: $result", result.isSuccess)

        // Pinned to the file the component actually shipped, not to "some text came back": any
        // fifty characters used to pass, which would also pass for the wrong file.
        val record = store.records.value.first()
        val onDisk = store.readInstalledFile(record, "finance/CONNECTORS.md")
        assertNotNull("the component ships the file this path names", onDisk)
        assertEquals(
            "the tool hands back that file, character for character",
            onDisk,
            result.getOrThrow()
        )
    }

    @Test
    fun `the tool call itself answers with the file, not with a refusal`() {
        val result = skills.readSkillFileTool(
            "read_skill_file",
            """{"path":"finance/CONNECTORS.md"}"""
        )

        assertTrue("the tool must not fail on a file that exists: ${result.text}", !result.isError)
        val onDisk = store.readInstalledFile(store.records.value.first(), "finance/CONNECTORS.md")
        assertEquals("and answers with that file, not a summary of it", onDisk, result.text)
    }

    @Test
    fun `a path that is nowhere says what form it expected`() {
        val result = skills.readSkillFile("finance/nope/missing.md")

        assertTrue("a missing file is a failure", result.isFailure)
        val message = result.exceptionOrNull()?.message.orEmpty()
        assertTrue("the message names the component form: $message", message.contains("<"))
        assertTrue("and keeps the path the model asked for: $message", message.contains("finance/nope/missing.md"))
    }
}
