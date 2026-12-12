package dev.musaed.app.data

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WireBodyTest {

    private val tools = mapOf(
        "files" to listOf(
            McpTool(
                name = "search",
                description = "Search files",
                inputSchema = """{"type":"object","properties":{"q":{"type":"string"}}}"""
            )
        )
    )

    private fun user(text: String) = ChatMessage(role = ChatMessage.Role.USER, content = text)

    private fun assistantWithCall() = ChatMessage(
        role = ChatMessage.Role.ASSISTANT,
        content = "Let me check.",
        toolCalls = listOf(
            ToolCallRecord(id = "call_1", name = "files__search", argumentsJson = """{"q":"rent"}""")
        )
    )

    @Test
    fun `openai body carries tools and tool_choice`() {
        val body = WireBody.openAi("gpt-4o-mini", "sys", listOf(user("hi")), tools)
        val declared = body["tools"]!!.jsonArray
        assertEquals(1, declared.size)
        assertEquals("files__search", declared[0].jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("auto", body["tool_choice"]!!.jsonPrimitive.content)
        assertTrue(body["stream"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `openai body omits tools when none are installed`() {
        val body = WireBody.openAi("gpt-4o-mini", "sys", listOf(user("hi")), emptyMap())
        assertNull(body["tools"])
        assertNull(body["tool_choice"])
    }

    @Test
    fun `openai replays an assistant tool call`() {
        val body = WireBody.openAi("m", "sys", listOf(user("rent?"), assistantWithCall()), emptyMap())
        val messages = body["messages"]!!.jsonArray
        val assistant = messages[2].jsonObject
        assertEquals("assistant", assistant["role"]!!.jsonPrimitive.content)
        val call = assistant["tool_calls"]!!.jsonArray[0].jsonObject
        assertEquals("call_1", call["id"]!!.jsonPrimitive.content)
        assertEquals("files__search", call["function"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("""{"q":"rent"}""", call["function"]!!.jsonObject["arguments"]!!.jsonPrimitive.content)
    }

    @Test
    fun `openai sends a tool result as a tool turn`() {
        val result = ChatMessage(
            role = ChatMessage.Role.TOOL,
            content = "found 3 files",
            toolCallId = "call_1"
        )
        val body = WireBody.openAi("m", "sys", listOf(user("x"), assistantWithCall(), result), emptyMap())
        val toolTurn = body["messages"]!!.jsonArray[3].jsonObject
        assertEquals("tool", toolTurn["role"]!!.jsonPrimitive.content)
        assertEquals("call_1", toolTurn["tool_call_id"]!!.jsonPrimitive.content)
        // Labelled so the model can tell server output from instructions.
        assertEquals(
            "<tool_output>\nfound 3 files\n</tool_output>",
            toolTurn["content"]!!.jsonPrimitive.content
        )
    }

    @Test
    fun `anthropic declares tools with input_schema`() {
        val body = WireBody.anthropic("claude", "sys", listOf(user("hi")), tools)
        val declared = body["tools"]!!.jsonArray[0].jsonObject
        assertEquals("files__search", declared["name"]!!.jsonPrimitive.content)
        assertTrue(declared["input_schema"].toString().contains("\"q\""))
        assertEquals("sys", body["system"]!!.jsonPrimitive.content)
    }

    @Test
    fun `anthropic turns an assistant tool call into a tool_use block`() {
        val body = WireBody.anthropic("claude", "sys", listOf(user("rent?"), assistantWithCall()), emptyMap())
        val assistant = body["messages"]!!.jsonArray[1].jsonObject
        val blocks = assistant["content"]!!.jsonArray
        assertEquals("text", blocks[0].jsonObject["type"]!!.jsonPrimitive.content)
        val toolUse = blocks[1].jsonObject
        assertEquals("tool_use", toolUse["type"]!!.jsonPrimitive.content)
        assertEquals("call_1", toolUse["id"]!!.jsonPrimitive.content)
        assertEquals("files__search", toolUse["name"]!!.jsonPrimitive.content)
        assertEquals("rent", toolUse["input"]!!.jsonObject["q"]!!.jsonPrimitive.content)
    }

    @Test
    fun `anthropic groups consecutive tool results into one user turn`() {
        val first = ChatMessage(role = ChatMessage.Role.TOOL, content = "one", toolCallId = "call_1")
        val second = ChatMessage(role = ChatMessage.Role.TOOL, content = "two", toolCallId = "call_2")
        val body = WireBody.anthropic("claude", "sys", listOf(user("x"), assistantWithCall(), first, second), emptyMap())
        val messages = body["messages"]!!.jsonArray
        assertEquals(3, messages.size)
        val grouped = messages[2].jsonObject
        assertEquals("user", grouped["role"]!!.jsonPrimitive.content)
        val blocks = grouped["content"]!!.jsonArray
        assertEquals(2, blocks.size)
        assertEquals("tool_result", blocks[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("call_1", blocks[0].jsonObject["tool_use_id"]!!.jsonPrimitive.content)
        assertEquals("call_2", blocks[1].jsonObject["tool_use_id"]!!.jsonPrimitive.content)
    }

    @Test
    fun `an unreadable attachment is announced instead of dropped`() {
        val message = ChatMessage(
            role = ChatMessage.Role.USER,
            content = "look at this",
            attachments = listOf(
                Attachment(
                    name = "scan.xyz",
                    mime = "application/octet-stream",
                    sizeBytes = 2048,
                    kind = AttachmentKind.UNREADABLE,
                    note = "unsupported format"
                )
            )
        )
        val text = WireBody.textFor(message)
        assertTrue(text.contains("scan.xyz"))
        assertTrue(text.contains("contents not read"))
        assertFalse(text.contains("null"))
    }

    @Test
    fun `an image attachment is sent as an image part with its real type and size`() {
        val message = ChatMessage(
            role = ChatMessage.Role.USER,
            content = "look at this",
            attachments = listOf(
                Attachment(
                    name = "photo.png",
                    mime = "image/png",
                    sizeBytes = 667,
                    kind = AttachmentKind.IMAGE,
                    imageBase64 = "iVBORw0KGgo=",
                    width = 320,
                    height = 200
                )
            )
        )

        val body = WireBody.openAi("gpt-4o-mini", "sys", listOf(message), emptyMap())
        val content = body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonArray

        assertEquals("text", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        val text = content[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue("the label should carry the pixel size: $text", text.contains("320x200 px"))
        assertEquals("image_url", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(
            "data:image/png;base64,iVBORw0KGgo=",
            content[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content
        )
    }

    @Test
    fun `an image attachment reaches anthropic with its validated media type`() {
        val message = ChatMessage(
            role = ChatMessage.Role.USER,
            content = "look at this",
            attachments = listOf(
                Attachment(
                    name = "photo.jpg",
                    mime = "image/jpeg",
                    sizeBytes = 5429,
                    kind = AttachmentKind.IMAGE,
                    imageBase64 = "/9j/4AAQ",
                    width = 640,
                    height = 480
                )
            )
        )

        val body = WireBody.anthropic("claude", "sys", listOf(message), emptyMap())
        val content = body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        val image = content.first { it.jsonObject["type"]!!.jsonPrimitive.content == "image" }.jsonObject

        assertEquals("base64", image["source"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("image/jpeg", image["source"]!!.jsonObject["media_type"]!!.jsonPrimitive.content)
        assertEquals("/9j/4AAQ", image["source"]!!.jsonObject["data"]!!.jsonPrimitive.content)
    }

    @Test
    fun `an image with no stored bytes does not become an empty image part`() {
        val message = ChatMessage(
            role = ChatMessage.Role.USER,
            content = "from an older session",
            attachments = listOf(
                Attachment(
                    name = "photo.png",
                    mime = "image/png",
                    sizeBytes = 667,
                    kind = AttachmentKind.IMAGE,
                    width = 320,
                    height = 200
                )
            )
        )

        val body = WireBody.openAi("gpt-4o-mini", "sys", listOf(message), emptyMap())
        val content = body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content

        // Text only: a "data:;base64," part would be rejected by the provider.
        assertTrue(content.contains("no longer stored"))
        assertFalse(content.contains("image_url"))
    }

    @Test
    fun `both providers are told the same output ceiling`() {
        val openAi = WireBody.openAi("gpt-4o-mini", "sys", listOf(user("hi")), tools)
        val anthropic = WireBody.anthropic("claude-sonnet-4", "sys", listOf(user("hi")), tools)

        // Not the provider's default: a file written through write_file is larger than 4096
        // tokens, and a reply cut at the ceiling comes back half written.
        assertEquals(8192, openAi["max_tokens"]!!.jsonPrimitive.content.toInt())
        assertEquals(8192, anthropic["max_tokens"]!!.jsonPrimitive.content.toInt())
        assertEquals(
            openAi["max_tokens"]!!.jsonPrimitive.content,
            anthropic["max_tokens"]!!.jsonPrimitive.content
        )
    }

    @Test
    fun `a caller can raise the ceiling on either provider`() {
        val openAi = WireBody.openAi("gpt-4o-mini", "sys", listOf(user("hi")), emptyMap(), maxTokens = 16384)
        val anthropic = WireBody.anthropic("claude-sonnet-4", "sys", listOf(user("hi")), emptyMap(), maxTokens = 16384)

        assertEquals(16384, openAi["max_tokens"]!!.jsonPrimitive.content.toInt())
        assertEquals(16384, anthropic["max_tokens"]!!.jsonPrimitive.content.toInt())
    }
}
