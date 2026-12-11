package dev.musaed.app.data

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The audit found that an add-on could hand itself the trusted badge: `addon.json` carried
 * `"verified": true` and the installer copied it into the install record. These tests pin the fix.
 */
class AddOnTrustTest {

    private lateinit var server: MockWebServer
    private lateinit var installer: AddOnInstaller

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val client = GitHubClient(
            tokenProvider = { "" },
            apiBase = server.url("/").toString().trimEnd('/')
        )
        installer = AddOnInstaller(client)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/fixtures/github/$name")!!
            .bufferedReader()
            .use { it.readText() }

    private fun respond() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val body = when {
                    path.contains("contents/addon.json") -> fixture("contents-addon.json")
                    path.contains("contents/SKILL.md") -> fixture("contents-addon-skill.json")
                    path.contains("contents/") && path.contains("ref=main") ->
                        fixture("contents-root-addon.json")
                    path.contains("git/trees") -> fixture("tree-addon.json")
                    path.contains("commits/") -> fixture("commit.json")
                    path.contains("repos/acme/addons") -> fixture("repo.json")
                    else -> null
                } ?: return MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}""")
                return MockResponse().setHeader("Content-Type", "application/json").setBody(body)
            }
        }
    }

    @Test
    fun `a manifest claiming verified does not make the add-on verified`() = runBlocking {
        respond()

        val addOn = installer.inspect("acme/addons")

        assertFalse("the manifest must not be able to vouch for itself", addOn.verified)
        assertTrue(addOn.skills.isNotEmpty())
    }

    @Test
    fun `the parser still reads the field, but nothing trusts it`() {
        // Kept for compatibility with published add-ons; the install path ignores it.
        val manifest = AddOnParser.parseManifest("""{"name":"x","verified":true}""")
        assertTrue(manifest?.verified == true)
        assertFalse(dev.musaed.app.data.extensions.TrustPolicy.isVerified("someone/else"))
    }

    @Test
    fun `only the app's own publisher list is verified`() {
        assertTrue(dev.musaed.app.data.extensions.TrustPolicy.isVerified("musaed/addons"))
        assertFalse(dev.musaed.app.data.extensions.TrustPolicy.isVerified("acme/addons"))
        assertFalse(dev.musaed.app.data.extensions.TrustPolicy.isVerified(""))
    }
}
