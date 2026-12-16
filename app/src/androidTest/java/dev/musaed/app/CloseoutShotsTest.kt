package dev.musaed.app

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Test

/**
 * The picture of a turn that stops, and the line the app writes itself.
 *
 * The model is made to fail the same call three times, which is what the repeat guard stops, and
 * then to fail the closing request as well - the exact case that used to end on «وقفت عند حد 40
 * جولة أدوات» and nothing else. What the screenshot has to show is that the bubble now says why it
 * stopped and what was produced.
 *
 * The provider is a mock on the device, so nothing here claims a real model answered.
 */
class CloseoutShotsTest : AppUiTest() {

    private val provider = MockWebServer()

    @After
    fun stopProvider() {
        runCatching { provider.shutdown() }
    }

    override fun onBeforeLaunch() {
        skipOnboarding()
        provider.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                return if (body.contains("\"tools\"")) {
                    // A call that cannot succeed, repeated by the model until the guard stops it.
                    MockResponse()
                        .setHeader("Content-Type", "text/event-stream")
                        .setBody(
                            "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0," +
                                "\"id\":\"c1\",\"function\":{\"name\":\"musaed__read_skill_file\"," +
                                "\"arguments\":\"{\\\"path\\\":\\\"missing.md\\\"}\"}}]}}]}\n\n" +
                                "data: [DONE]\n\n"
                        )
                } else {
                    // And the closing call fails too, so the app has to write the last line.
                    MockResponse().setResponseCode(500).setBody("{\"error\":{\"message\":\"boom\"}}")
                }
            }
        }
        provider.start()
        seedKey(baseUrl = provider.url("").toString(), apiKey = "sk-mock")
        Graph.settings.setAllowAllTools(true)
    }

    @Test
    fun theAppSaysWhatTheTurnProducedWhenTheModelCannot() {
        waitForText("إيه اللي في دماغك")
        typeIntoField(0, "اقرا الملف ده")
        tapDesc("إرسال")

        waitForText("وقفت", 60_000)
        shoot("closeout-line")
    }
}
