package dev.musaed.app.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * One real handshake against a public MCP server that needs no credential.
 *
 * Off by default so the fast gate never depends on the internet: run it with
 * `MCP_LIVE_PROBE=1 ./gradlew testDebugUnitTest --tests '*LiveConnectorProbeTest*'`.
 * When it is off, JUnit marks it skipped rather than passed, so a green gate is never read as
 * "the network path was proven".
 */
class LiveConnectorProbeTest {

    @Test
    fun `a public MCP server answers the real handshake`() = runBlocking {
        assumeTrue("set MCP_LIVE_PROBE=1 to run the live probe", System.getenv("MCP_LIVE_PROBE") == "1")
        val client = McpClient()
        val tools = client.listTools(ENDPOINT)
        println("live probe $ENDPOINT -> ${tools.size} tools: " + tools.take(8).joinToString { it.name })
        assertTrue("expected at least one tool", tools.isNotEmpty())
    }

    private companion object {
        const val ENDPOINT = "https://mcp.deepwiki.com/mcp"
    }
}
