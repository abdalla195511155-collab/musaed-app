package dev.musaed.app

import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.ComponentRuntime
import dev.musaed.app.data.extensions.ExtensionSource
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.headerLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A server that asks for headers is a server this app cannot talk to, and saying nothing about it
 * hands the person a connector that answers 401 with no explanation.
 *
 * Only the header names are read. A header value sitting in a repository is a secret someone
 * published, and copying it into the app would be the app's mistake, not the repository's.
 */
class HeaderHonestyTest {

    private val mcp = """{
      "mcpServers": {
        "crm": {
          "type": "http",
          "url": "https://crm.example/mcp",
          "headers": {"Authorization": "Bearer sk-live-abcdef123456"}
        },
        "wiki": {"type": "http", "url": "https://wiki.example/mcp"}
      }
    }"""

    private fun plan(connectors: List<dev.musaed.app.data.extensions.DeclaredConnector>) = InstallPlan(
        source = ExtensionSource(owner = "anthropics", repo = "knowledge-work-plugins", path = "sales"),
        commit = "ac1fedc",
        kind = ComponentKind.PLUGIN,
        runtime = ComponentRuntime.PROMPT,
        name = "sales",
        connectors = connectors
    )

    @Test
    fun `the header names are read and the values are not`() {
        val connectors = ClaudePluginReader.parseMcpServers(mcp)
        val crm = connectors.first { it.name == "crm" }

        assertEquals(listOf("Authorization"), crm.headerNames)
        assertFalse(
            "no value is carried anywhere: $crm",
            crm.toString().contains("sk-live")
        )
    }

    @Test
    fun `a server that asks for headers is named on the review, with what it asks for`() {
        val lines = plan(ClaudePluginReader.parseMcpServers(mcp)).headerLines()

        assertEquals("one line, for the one server that asks", 1, lines.size)
        assertTrue("the server is named: $lines", lines.first().contains("crm"))
        assertTrue("and the header it wants: $lines", lines.first().contains("Authorization"))
        assertTrue("with the consequence: $lines", lines.first().contains("ممكن يرفض الاتصال"))
        assertFalse("the plain server is not mentioned: $lines", lines.first().contains("wiki"))
    }

    @Test
    fun `a plugin whose servers ask for nothing says nothing`() {
        val plain = """{"mcpServers": {"wiki": {"type": "http", "url": "https://wiki.example/mcp"}}}"""
        assertEquals(emptyList<String>(), plan(ClaudePluginReader.parseMcpServers(plain)).headerLines())
    }
}
