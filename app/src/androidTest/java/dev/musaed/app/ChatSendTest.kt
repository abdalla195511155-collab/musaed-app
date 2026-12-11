package dev.musaed.app

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The real send path against a mock provider: the app builds the request, streams the answer
 * into the transcript, and falls over to the next key when the first one fails.
 */
class ChatSendTest : AppUiTest() {

    private val provider = MockWebServer()
    private var requestCount = 0
    private var failFirst = false

    private fun sse(vararg chunks: String): MockResponse {
        val body = chunks.joinToString("") { "data: {\"choices\":[{\"delta\":{\"content\":\"$it\"}}]}\n\n" } +
            "data: [DONE]\n\n"
        return MockResponse()
            .setHeader("Content-Type", "text/event-stream")
            .setBody(body)
    }

    private fun startProvider() {
        provider.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestCount += 1
                return when {
                    requestCount == 1 && failFirst -> MockResponse().setResponseCode(500).setBody("boom")
                    requestCount == 1 -> sse("أهلاً", " بيك")
                    else -> sse("نسخة", " تانية")
                }
            }
        }
        provider.start()
    }

    @After
    fun stopProvider() {
        runCatching { provider.shutdown() }
    }

    private fun seedMockKeys(count: Int) {
        Graph.settings.update { it.copy(onboardingDone = true) }
        repeat(count) { index ->
            Graph.settings.upsertKey(
                dev.musaed.app.data.ApiKey(
                    label = if (index == 0) "الأول" else "التاني",
                    baseUrl = provider.url("").toString(),
                    model = "gpt-4o-mini",
                    apiKey = "sk-mock-$index"
                )
            )
        }
        // The activity was created before these keys existed, so start it again with the new state.
        scenario.close()
        scenario = androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
    }

    @Test
    fun sendAMessageAndGetAStreamedAnswer() {
        startProvider()
        seedMockKeys(1)

        waitForText("إيه اللي في دماغك")
        typeIntoField(0, "قول أهلاً")
        tapDesc("إرسال")
        waitForText("أهلاً بيك", 30_000)
        assertTrue(requestCount >= 1)
    }

    @Test
    fun aFailedKeyHandsOverToTheNextOne() {
        failFirst = true
        startProvider()
        seedMockKeys(2)

        waitForText("إيه اللي في دماغك")
        typeIntoField(0, "جرّب")
        tapDesc("إرسال")
        waitForText("نسخة تانية", 40_000)
        assertTrue("both keys should have been tried", requestCount >= 2)
    }

    @Test
    fun theVerifyButtonAsksAnotherKey() {
        startProvider()
        seedMockKeys(2)

        waitForText("إيه اللي في دماغك")
        typeIntoField(0, "سؤال")
        tapDesc("إرسال")
        waitForText("أهلاً بيك", 30_000)

        tap("تحقّق بمزوّد تاني")
        waitForText("نسخة تانية", 40_000)
    }
}
