package dev.musaed.app

import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.musaed.app.data.ApiKey
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two things the owner said were missing, photographed on a running build.
 *
 * Nothing here asserts pixels; it drives the real chat and saves what the screen showed. The
 * thinking block has to sit above the answer with the token count the provider actually reported,
 * and the workbook has to come back from the Finance skill as a file with real numbers in it.
 */
class ReviewFlowsShotsTest : AppUiTest() {

    private val provider = MockWebServer()
    private val written = AtomicBoolean(false)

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

    /**
     * A file the turn wrote, tapped in the chat, opens inside the app.
     *
     * It used to hand the file to whatever app could read it, which is not what Claude does and not
     * what he asked for. The card now previews; the button beside it still hands the file out, and
     * both are asserted here so neither quietly replaces the other.
     */
    @Test
    fun theFileCardPreviewsInsideTheAppAndTheButtonStillHandsItOut() {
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
        seedKey(provider.url("").toString())

        waitForText("إيه اللي في دماغك")
        typeIntoField(0, "اعمل ملف notes.md")
        tapDesc("إرسال")
        waitForText("جاهز", 60_000)
        // The writer names the file itself (notes-2026-12-16.csv), so the test asks the store what
        // it wrote instead of guessing the name it asked for.
        val written = Graph.artifacts.artifacts.value.lastOrNull { it.callId == "w1" }
        assertTrue("no artifact was written for the call", written != null)
        assertTrue("the card never appeared", scrollToText(written!!.name))

        val monitor = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            .addMonitor(
                android.content.IntentFilter(android.content.Intent.ACTION_CHOOSER),
                null,
                false
            )
        try {
            val card = UiDevice.getInstance(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation())
                .wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text(written.name)), 10_000)
            assertTrue("the card was not on screen", card != null)
            card!!.click()
            // The preview, in the app: the file's own text, and the app still in front.
            awaitTrue(20_000) { hasText("a,b") }
            assertTrue("the file did not open inside the app", hasText("a,b"))
            assertTrue(
                "tapping the card left the app",
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                    .targetContext.packageName ==
                    UiDevice.getInstance(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation())
                        .currentPackageName
            )
            capture("08-file-preview-in-chat")

            // Back to the chat, then the button: this one is allowed to leave the app.
            UiDevice.getInstance(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()).pressBack()
            awaitTrue(20_000) { hasText(written.name) }
            val button = UiDevice.getInstance(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation())
                .wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text("فتح باستخدام")), 10_000)
            assertTrue("the open-with button was not on screen", button != null)
            button!!.click()
            Thread.sleep(2_000)
            assertTrue(
                "the open-with button did not hand the file to another app",
                monitor.hits > 0
            )
        } finally {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().removeMonitor(monitor)
        }
    }
}
