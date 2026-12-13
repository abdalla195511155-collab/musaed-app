package dev.musaed.app.data

import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class McpParsingTest {

    @Test
    fun `tools are read from a plain json response`() {
        val body = """
            {"jsonrpc":"2.0","id":2,"result":{"tools":[
              {"name":"search","description":"Search notes",
               "inputSchema":{"type":"object","properties":{"q":{"type":"string"}}}},
              {"name":"fetch","inputSchema":{"type":"object"}}
            ]}}
        """.trimIndent()
        val tools = McpJson.parseTools(body)
        assertEquals(2, tools.size)
        assertEquals("search", tools[0].name)
        assertEquals("Search notes", tools[0].description)
        assertTrue(tools[0].inputSchema.contains("\"q\""))
    }

    @Test
    fun `tools are read from an sse stream`() {
        val body = """
            event: message
            data: {"jsonrpc":"2.0","method":"notifications/progress","params":{}}

            data: {"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"ping","description":"d"}]}}

        """.trimIndent()
        assertEquals("ping", McpJson.parseTools(body).single().name)
    }

    @Test
    fun `tool result text is joined`() {
        val body = """{"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text","text":"line one"},{"type":"text","text":"line two"}]}}"""
        val result = McpJson.parseToolResult(body)
        assertEquals("line one\nline two", result.text)
        assertEquals(false, result.isError)
    }

    @Test
    fun `tool error flag is honoured`() {
        val body = """{"jsonrpc":"2.0","id":3,"result":{"isError":true,"content":[{"type":"text","text":"nope"}]}}"""
        assertTrue(McpJson.parseToolResult(body).isError)
    }

    @Test(expected = McpException::class)
    fun `a call reply with no result object is malformed, not an empty success`() {
        // Neither a result nor an error: this used to come back as McpToolResult("", false), which
        // the panel drew as a finished step with nothing on it.
        McpJson.parseToolResult("""{"jsonrpc":"2.0","id":3}""")
    }

    @Test(expected = McpException::class)
    fun `jsonrpc error raises`() {
        McpJson.parseToolResult("""{"jsonrpc":"2.0","id":3,"error":{"code":-32601,"message":"no such tool"}}""")
    }

    @Test
    fun `request is well formed`() {
        val request = McpJson.request(7, "tools/list", null)
        assertTrue(request.contains("\"jsonrpc\":\"2.0\""))
        assertTrue(request.contains("\"id\":7"))
        assertTrue(request.contains("\"method\":\"tools/list\""))
    }
}

class ToolBridgeTest {

    private val tools = mapOf(
        "notes" to listOf(
            McpTool("search", "Search notes", """{"type":"object","properties":{"q":{"type":"string"}}}""")
        )
    )

    @Test
    fun `openai tools are namespaced and keep the schema`() {
        val json = ToolBridge.openAiTools(tools)
        assertTrue(json.contains("\"name\":\"notes__search\""))
        assertTrue(json.contains("\"type\":\"function\""))
        assertTrue(json.contains("\"q\""))
    }

    @Test
    fun `anthropic tools use input_schema`() {
        val json = ToolBridge.anthropicTools(tools)
        assertTrue(json.contains("\"name\":\"notes__search\""))
        assertTrue(json.contains("\"input_schema\""))
    }

    @Test
    fun `qualified names split back into server and tool`() {
        val (server, tool) = ToolBridge.split("notes__search")!!
        assertEquals("notes", server)
        assertEquals("search", tool)
    }

    @Test
    fun `unknown tool names are rejected`() {
        assertNull(ToolBridge.split("search"))
    }

    @Test
    fun `a provider tool call parses into an mcp call`() {
        val call = ToolBridge.parseCall("notes__search", """{"q":"rent"}""")
        assertEquals("notes", call?.server)
        assertEquals("search", call?.tool)
        assertEquals("rent", call?.arguments?.get("q")?.jsonPrimitive?.content)
    }

    @Test
    fun `bad arguments are rejected instead of throwing`() {
        assertNull(ToolBridge.parseCall("notes__search", "not json"))
    }

    @Test
    fun `server names are sanitised`() {
        assertEquals("my_notes__search", ToolBridge.qualified("My Notes", "search"))
    }
}

class McpPaginationTest {

    @Test
    fun `nextCursor is read when the server paginates`() {
        val body = """{"jsonrpc":"2.0","id":2,"result":{"tools":[],"nextCursor":"page-2"}}"""
        assertEquals("page-2", McpJson.nextCursor(body))
    }

    @Test
    fun `a last page has no cursor`() {
        val body = """{"jsonrpc":"2.0","id":2,"result":{"tools":[]}}"""
        assertNull(McpJson.nextCursor(body))
    }

    @Test
    fun `a huge tool result is truncated with a marker`() {
        val big = "x".repeat(40_000)
        val body = """{"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text","text":"$big"}]}}"""
        val result = McpJson.parseToolResult(body)
        assertTrue(result.text.length < 33_000)
        assertTrue(result.text.contains("اتقصّ"))
    }

    @Test
    fun `a server error becomes an exception with its message`() {
        val body = """{"jsonrpc":"2.0","id":4,"error":{"code":-32601,"message":"Method not found"}}"""
        try {
            McpJson.parseTools(body)
            fail("expected McpException")
        } catch (e: McpException) {
            assertEquals("Method not found", e.message)
        }
    }
}
