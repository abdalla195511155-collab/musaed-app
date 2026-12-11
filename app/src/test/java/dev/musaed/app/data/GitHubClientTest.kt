package dev.musaed.app.data

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.Base64

class GitHubClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: GitHubClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = GitHubClient(
            tokenProvider = { "gh-token" },
            apiBase = server.url("/").toString().trimEnd('/')
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun json(body: String) = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    @Test
    fun `a repo link is parsed into owner and name`() {
        assertEquals(RepoRef("abdalla", "musaed"), client.parseRepoInput("https://github.com/abdalla/musaed"))
        assertEquals(RepoRef("abdalla", "musaed"), client.parseRepoInput("abdalla/musaed"))
        assertEquals(RepoRef("abdalla", "musaed"), client.parseRepoInput("github.com/abdalla/musaed.git"))
        assertEquals(null, client.parseRepoInput("not a repo"))
    }

    @Test
    fun `repo info reads the default branch and stars`() = runBlocking {
        server.enqueue(
            json("""{"full_name":"abdalla/musaed","description":"agent","default_branch":"main","stargazers_count":12,"language":"Kotlin","private":false}""")
        )
        val info = client.repo(RepoRef("abdalla", "musaed"))
        assertEquals("abdalla/musaed", info.fullName)
        assertEquals("main", info.defaultBranch)
        assertEquals(12, info.stars)
        assertEquals("Kotlin", info.language)
        // the token is sent when one is configured
        assertEquals("Bearer gh-token", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun `entries put folders first and keep their paths`() = runBlocking {
        server.enqueue(
            json(
                """[{"name":"SKILL.md","path":"skills/SKILL.md","type":"file","size":120},
                    {"name":"skills","path":"skills","type":"dir","size":0}]"""
            )
        )
        val entries = client.entries(RepoRef("abdalla", "musaed"), "", "main")
        assertEquals(listOf("skills", "SKILL.md"), entries.map { it.name })
        assertTrue(entries.first().isDir)
    }

    @Test
    fun `file contents are decoded from base64`() = runBlocking {
        val text = "# مهارة\n\nخطوات."
        val encoded = Base64.getEncoder().encodeToString(text.toByteArray())
        server.enqueue(json("""{"encoding":"base64","content":"$encoded","size":${text.length}}"""))
        val blob = client.file(RepoRef("abdalla", "musaed"), "skills/SKILL.md", "main")
        assertEquals(text, blob.text)
        assertFalse(blob.isBinary)
    }

    @Test
    fun `a missing repo is reported, not swallowed`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))
        try {
            client.repo(RepoRef("nobody", "nothing"))
            fail("expected a GitHubException")
        } catch (e: GitHubException) {
            assertTrue(e.message!!.contains("not found", ignoreCase = true))
        }
    }
}
