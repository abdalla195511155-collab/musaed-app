package dev.musaed.app.data

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.toList
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * The streaming client against a real HTTP server, so the SSE parsing and the two wire shapes are
 * exercised end to end instead of only through the request body builders.
 */
class StreamParseTest {

    private lateinit var server: MockWebServer
    private val client = OpenAiClient()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun key(provider: Provider) = ApiKey(
        label = "test",
        apiKey = "sk-test",
        model = if (provider == Provider.ANTHROPIC) "claude-sonnet-4-5" else "gpt-4o-mini",
        baseUrl = server.url("/v1").toString(),
        provider = provider
    )

    private fun sse(vararg events: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "data: $it\n\n" })

    private fun events(provider: Provider): List<StreamEvent> = runBlocking {
        client.stream(
            key = key(provider),
            systemPrompt = "be brief",
            messages = listOf(ChatMessage(role = ChatMessage.Role.USER, content = "hi"))
        ).toList()
    }

    @Test
    fun `openai text deltas arrive in order`() {
        server.enqueue(
            sse(
                """{"choices":[{"delta":{"content":"مرح"}}]}""",
                """{"choices":[{"delta":{"content":"بتين"}}]}""",
                "[DONE]"
            )
        )
        val text = events(Provider.OPENAI).filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text }
        assertEquals("مرحبتين", text)
    }

    @Test
    fun `a reply cut at max_tokens drops the half written call and says so`() {
        server.enqueue(
            sse(
                """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"toolu_1","name":"write_file"}}""",
                """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\\"path\\":\\"notes.md\\",\\"content\\":\\"line one"}}""",
                """{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}"""
            )
        )
        val events = events(Provider.ANTHROPIC)
        assertTrue(
            "half a call must not be handed to the tool runner",
            events.filterIsInstance<StreamEvent.ToolUse>().isEmpty()
        )
        val cut = events.filterIsInstance<StreamEvent.Truncated>().single()
        assertEquals("the user is told which call was cut", "write_file", cut.toolName)
    }

    @Test
    fun `openai length finish reason is reported as truncation`() {
        server.enqueue(
            sse(
                """{"choices":[{"delta":{"content":"تمت المطا"}}]}""",
                """{"choices":[{"delta":{},"finish_reason":"length"}]}""",
                "[DONE]"
            )
        )
        val events = events(Provider.OPENAI)
        val cut = events.filterIsInstance<StreamEvent.Truncated>().single()
        assertTrue("no tool call was open, so no name", cut.toolName == null)
        val text = events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text }
        assertEquals("the words that did arrive are still shown", "تمت المطا", text)
    }

    @Test
    fun `openai tool call fragments are stitched into one call`() {
        server.enqueue(
            sse(
                """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"create_issue","arguments":"{\"repo\":"}}]}}]}""",
                """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"a/b\"}"}}]}}]}""",
                "[DONE]"
            )
        )
        val call = events(Provider.OPENAI).filterIsInstance<StreamEvent.ToolUse>().single()
        assertEquals("create_issue", call.name)
        assertEquals("call_1", call.callId)
        assertEquals("""{"repo":"a/b"}""", call.argumentsJson)
    }

    @Test
    fun `anthropic text and tool use both come through`() {
        server.enqueue(
            sse(
                """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"بص"}}""",
                """{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"toolu_1","name":"search"}}""",
                """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"q\":\"kotlin\"}"}}"""
            )
        )
        val all = events(Provider.ANTHROPIC)
        assertEquals("بص", all.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
        val call = all.filterIsInstance<StreamEvent.ToolUse>().single()
        assertEquals("search", call.name)
        assertEquals("toolu_1", call.callId)
        assertEquals("""{"q":"kotlin"}""", call.argumentsJson)
    }

    @Test
    fun `the request goes to the path each provider expects`() {
        server.enqueue(sse("[DONE]"))
        events(Provider.OPENAI)
        assertEquals("/v1/chat/completions", server.takeRequest().path)

        server.enqueue(sse("""{"type":"message_stop"}"""))
        events(Provider.ANTHROPIC)
        val request = server.takeRequest()
        assertEquals("/v1/messages", request.path)
        assertEquals("2023-06-01", request.getHeader("anthropic-version"))
        assertTrue(request.getHeader("x-api-key") == "sk-test")
    }

    @Test
    fun `a rejected key carries the status so failover can decide`() {
        server.enqueue(
            MockResponse().setResponseCode(401)
                .setBody("""{"error":{"message":"Incorrect API key provided"}}""")
        )
        try {
            events(Provider.OPENAI)
            fail("expected the key failure to be thrown")
        } catch (e: KeyFailureException) {
            assertTrue(e.message!!.contains("401"))
        }
    }

    @Test
    fun `a provider error inside the stream is not reported as success`() {
        server.enqueue(sse("""{"error":{"message":"context length exceeded"}}"""))
        try {
            events(Provider.OPENAI)
            fail("expected the provider error to be thrown")
        } catch (e: KeyFailureException) {
            assertTrue(e.message!!.contains("context length"))
        }
    }
}
