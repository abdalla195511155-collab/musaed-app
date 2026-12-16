package dev.musaed.app

import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.musaed.app.data.ApiKey
import java.io.File
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The thinking block, above the answer, with the provider's own token count.
 *
 * Its own class because the app keeps conversations on disk: a second test in the same class read
 * the first one's chat, and the answer it waited for was never the one on screen.
 */
class ThinkingBlockShotsTest : AppUiTest() {

    private val provider = MockWebServer()

    private fun capture(name: String) {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "screenshots")
            .apply { mkdirs() }
        assertTrue("the picture $name was not taken", device.takeScreenshot(File(dir, "$name.png")))
    }

    @After
    fun stopProvider() {
        runCatching { provider.shutdown() }
    }

    private fun seedKey(baseUrl: String) {
        Graph.settings.update { it.copy(onboardingDone = true) }
        Graph.settings.upsertKey(
            ApiKey(
                label = "NVIDIA",
                baseUrl = baseUrl,
                model = "nvidia/nemotron-3.5-super-vl-120b-a12b",
                apiKey = "nvapi-review-test"
            )
        )
        scenario.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
        runCatching { Graph.chat.newChat() }
        compose.waitForIdle()
    }

    /**
     * A turn the way his model answers it: reasoning first, then the answer, then one last chunk
     * that carries the provider's own token counts instead of words.
     */
    private fun thinkingTurn(): MockResponse {
        val body = buildString {
            append("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"الشخص بيسأل عن فرق \"}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"بين رقمين، فأنا محتاج \"}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"أطرح الأول من التاني.\"}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"الفرق \"}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"١٤٥٠ جنيه.\"}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{}}],\"usage\":{\"prompt_tokens\":812,\"completion_tokens\":340,\"total_tokens\":1152}}\n\n")
            append("data: [DONE]\n\n")
        }
        return MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)
    }

    private fun sse(payload: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody("data: $payload\n\ndata: [DONE]\n\n")

    private fun startProvider() {
        provider.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path.orEmpty().endsWith("/chat/completions") && written.compareAndSet(false, true)) {
                    // One tool call, then a plain answer: a file card bound to a real write.
                    val args = """{"name":"notes.md","format":"csv","content":"a,b\n1,2"}"""
                    val call = """{"tool_calls":[{"index":0,"id":"w1","function":{"name":"musaed__write_file","arguments":${JsonPrimitive(args)}}}]}"""
                    sse("""{"choices":[{"delta":$call}]}""")
                } else {
                    sse("""{"choices":[{"delta":{"content":"جاهز"}}]}""")
                }
        }
        provider.start()
    }

    private fun seedKey(baseUrl: String) {
        Graph.settings.update { it.copy(onboardingDone = true) }
        Graph.settings.upsertKey(
            ApiKey(
                label = "NVIDIA",
                baseUrl = baseUrl,
                model = "nvidia/nemotron-3.5-super-vl-120b-a12b",
                apiKey = "nvapi-review-test"
            )
        )
        scenario.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
        // The app keeps the previous test's conversation on disk, and the second test then read
        // the first one's answer. A new chat per test is what a person does anyway.
        runCatching { Graph.chat.newChat() }
        compose.waitForIdle()
    }

    @Test
    fun theThinkingSitsAboveTheAnswerWithTheProvidersOwnTokens() {
        startProvider()
        seedKey(provider.url("").toString())

        waitForText("إيه اللي في دماغك")
        typeIntoField(0, "الفرق بين ٣٢٠٠ و ١٧٥٠ كام؟")
        tapDesc("إرسال")

        // The answer arrives, and the reasoning with it.
        waitForText("الفرق ١٤٥٠ جنيه", 40_000)
        awaitTrue(20_000) { hasText("التفكير") }
        capture("10-thinking-and-answer")

        // The count under the answer is the provider's own 1,152, not a guess from the text length.
        awaitTrue(20_000) { hasText("1152") }
        capture("11-token-count")

        val answer = Graph.chat.messages.value.last { it.content.contains("الفرق") }
        assertTrue("the reasoning reached the message: ${answer.thinking}", answer.thinking.contains("أطرح"))
        assertTrue("the provider's prompt tokens were kept: ${answer.inputTokens}", answer.inputTokens == 812)
        assertTrue("the provider's completion tokens were kept: ${answer.outputTokens}", answer.outputTokens == 340)

        // The request itself asked for the reasoning and for the usage figure.
        val sent = provider.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)?.body?.readUtf8().orEmpty()
        assertTrue("the turn never reached the provider", sent.isNotBlank())
        assertTrue("usage was not requested", sent.contains("include_usage"))
        assertTrue("his model was not the one asked", sent.contains("nemotron-3.5-super-vl"))
    }
}
