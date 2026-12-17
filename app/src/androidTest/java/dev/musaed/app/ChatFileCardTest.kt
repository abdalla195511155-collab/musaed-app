package dev.musaed.app

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.musaed.app.data.ApiKey
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A file the turn wrote, tapped in the chat, opens inside the app.
 *
 * It used to hand the file to whatever app could read it, which is not what Claude does and not
 * what he asked for. The card now previews; the button beside it still hands the file out, and
 * both are asserted here so neither quietly replaces the other. Its own class, because the app
 * keeps its conversations on disk and a second test in the same class read the first one's chat.
 */
class ChatFileCardTest : AppUiTest() {

    private val provider = MockWebServer()
    private val written = AtomicBoolean(false)

    private fun sse(payload: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody("data: $payload\n\ndata: [DONE]\n\n")

    private fun capture(name: String) {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "screenshots")
            .apply { mkdirs() }
        assertTrue("the picture $name was not taken", device.takeScreenshot(File(dir, "$name.png")))
    }

    private fun seedKey(baseUrl: String) {
        Graph.settings.update { it.copy(onboardingDone = true) }
        Graph.settings.upsertKey(
            ApiKey(
                label = "test",
                baseUrl = baseUrl,
                model = "nvidia/nemotron-3.5-super-vl-120b-a12b",
                apiKey = "nvapi-review-test"
            )
        )
        scenario.close()
        scenario = androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
        runCatching { Graph.chat.newChat() }
        compose.waitForIdle()
    }

    @After
    fun stopProvider() {
        runCatching { provider.shutdown() }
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
        val artifact = Graph.artifacts.artifacts.value.lastOrNull { it.callId == "w1" }
        assertTrue("no artifact was written for the call", artifact != null)
        assertTrue("the card never appeared", scrollToText(artifact!!.name))
        // The turn itself, before the file is opened: one collapsed line above the reply carrying
        // the thinking, the step count and the tokens together.
        capture("09-one-line-above-the-reply")

        val monitor = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            .addMonitor(
                android.content.IntentFilter(android.content.Intent.ACTION_CHOOSER),
                null,
                false
            )
        try {
            val card = UiDevice.getInstance(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation())
                .wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text(artifact.name)), 10_000)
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
            awaitTrue(20_000) { hasText(artifact.name) }
            val button = UiDevice.getInstance(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation())
                .wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text("فتح باستخدام")), 10_000)
            assertTrue("the open-with button was not on screen", button != null)
            button!!.click()
            // A fixed two seconds was a guess at how long another app takes to open, and a guess
            // is what turns a slow device into a red run that says nothing. The monitor knows the
            // moment the file is handed over, so the test waits for that and says what never
            // happened if it does not.
            val handedOver = runCatching { awaitTrue(15_000) { monitor.hits > 0 } }.isSuccess
            assertTrue(
                "the open-with button did not hand the file to another app",
                handedOver
            )
        } finally {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().removeMonitor(monitor)
        }
    }
}
