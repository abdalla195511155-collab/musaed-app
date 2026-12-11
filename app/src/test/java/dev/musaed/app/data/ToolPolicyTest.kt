package dev.musaed.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolPolicyTest {

    private fun tool(name: String, readOnly: Boolean) = McpTool(
        name = name,
        description = "",
        inputSchema = "{}",
        readOnly = readOnly
    )

    @Test
    fun `a read only tool with an honest name runs without asking`() {
        assertFalse(ToolBridge.needsApproval(tool("search", readOnly = true), policy = null))
        assertFalse(ToolBridge.needsApproval(tool("list_files", readOnly = true), policy = "ask"))
    }

    @Test
    fun `a write sounding name asks even when the server claims read only`() {
        assertTrue(ToolBridge.needsApproval(tool("delete_page", readOnly = true), policy = null))
        assertTrue(ToolBridge.needsApproval(tool("send_email", readOnly = true), policy = null))
        assertTrue(ToolBridge.needsApproval(tool("update_profile", readOnly = true), policy = null))
    }

    @Test
    fun `a tool without the annotation always asks`() {
        assertTrue(ToolBridge.needsApproval(tool("get_weather", readOnly = false), policy = null))
    }

    @Test
    fun `an allow policy skips the card and a block policy keeps it`() {
        assertFalse(ToolBridge.needsApproval(tool("delete_page", readOnly = false), policy = "allow"))
        assertTrue(ToolBridge.needsApproval(tool("search", readOnly = true), policy = "block"))
    }

    @Test
    fun `write words are matched as whole tokens only`() {
        assertFalse(ToolBridge.looksLikeWrite("get_address"))
        assertFalse(ToolBridge.looksLikeWrite("list_runs"))
        assertTrue(ToolBridge.looksLikeWrite("create_branch"))
        assertTrue(ToolBridge.looksLikeWrite("pay"))
    }

    @Test
    fun `readOnlyHint is read from the tool list payload`() {
        val body = """
            {"jsonrpc":"2.0","id":1,"result":{"tools":[
              {"name":"search","description":"find","inputSchema":{"type":"object"},
               "annotations":{"readOnlyHint":true}},
              {"name":"delete","description":"remove","inputSchema":{"type":"object"}}
            ]}}
        """.trimIndent()
        val tools = McpJson.parseTools(body)
        assertTrue(tools.first { it.name == "search" }.readOnly)
        assertFalse(tools.first { it.name == "delete" }.readOnly)
    }

    @Test
    fun `qualified names are namespaced and reversible`() {
        val name = ToolBridge.qualified("My Files!", "search")
        assertTrue(name == "my_files__search")
        val (server, tool) = ToolBridge.split(name)!!
        assertTrue(server == "my_files")
        assertTrue(tool == "search")
    }
}
