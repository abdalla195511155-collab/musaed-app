package dev.musaed.app

import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.ComponentRuntime
import dev.musaed.app.data.extensions.DeclaredConnector
import dev.musaed.app.data.extensions.ExtensionSource
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.signInLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `oauth` on a server means Claude opens a sign-in and keeps the token. This app does not, so a
 * connector behind it works only if the server answers without one.
 *
 * Dropping the block quietly imported it as a plain url and let the first tool call be where the
 * person finds out. The review says it instead, for the servers that ask, and says nothing about
 * the ones that do not.
 */
class OauthServerTest {

    private val mcp = """{
      "mcpServers": {
        "slack": {
          "type": "http",
          "url": "https://mcp.slack.example/mcp",
          "oauth": {"clientId": "abc.apps.example", "callbackPort": 33418}
        },
        "drive": {
          "type": "http",
          "url": "https://mcp.drive.example/mcp",
          "oauth": {"clientId": "def.apps.example"}
        },
        "wiki": {"type": "http", "url": "https://wiki.example/mcp"}
      }
    }"""

    private fun plan(connectors: List<DeclaredConnector>) = InstallPlan(
        source = ExtensionSource(owner = "anthropics", repo = "knowledge-work-plugins", path = "finance"),
        commit = "ac1fedc",
        kind = ComponentKind.PLUGIN,
        runtime = ComponentRuntime.PROMPT,
        name = "finance",
        connectors = connectors
    )

    @Test
    fun `the sign-in is read as a fact about the server`() {
        val connectors = ClaudePluginReader.parseMcpServers(mcp)
        assertTrue(connectors.first { it.name == "slack" }.oauth)
        assertFalse(connectors.first { it.name == "wiki" }.oauth)
    }

    @Test
    fun `every server that signs the user in is named on the review`() {
        val lines = plan(ClaudePluginReader.parseMcpServers(mcp)).signInLines()

        assertEquals("one line per signing server, and only those", 2, lines.size)
        assertTrue("slack is named: $lines", lines.any { it.contains("slack") })
        assertTrue("drive is named: $lines", lines.any { it.contains("drive") })
        assertTrue("the reason is stated: $lines", lines.all { it.contains("تسجيل دخول") })
        assertFalse("the plain server is not mentioned: $lines", lines.any { it.contains("wiki") })
    }

    @Test
    fun `a plugin whose servers ask for no sign-in says nothing`() {
        val plain = """{"mcpServers": {"wiki": {"type": "http", "url": "https://wiki.example/mcp"}}}"""
        assertEquals(emptyList<String>(), plan(ClaudePluginReader.parseMcpServers(plain)).signInLines())
    }
}
