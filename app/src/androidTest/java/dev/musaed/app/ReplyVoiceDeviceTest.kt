package dev.musaed.app

import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatStatus
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The assistant answers like a person, and the rule that says so reaches the model on a real turn.
 *
 * His words: «وحاول تتظاهر انك شخص حقيقى». The failure on screen was an Arabic word glued to an
 * English sentence and then a bulleted breakdown of figures he can open himself. Nothing in the app
 * rewrites the model's words, so the only place this can be held is the prompt every turn carries -
 * and a stored prompt from an older build would never have heard it, which is why the rule is
 * appended on read rather than shipped in the default alone.
 *
 * Two things are asserted here, and neither of them claims the model obeyed: the request the app
 * actually sent carries the rule, and a reply written the way a person would write it arrives on
 * screen as one short line with no heading structure around it. Whether his model writes like that
 * is answered by his own run on his phone, not by a canned reply.
 */
class ReplyVoiceDeviceTest : AppUiTest() {

    private val provider = MockWebServer()

    private val reply = "خلّصت التسوية، الملف فيه 4 شيتات، افتحه من البطاقة."

    override fun onBeforeLaunch() {
        skipOnboarding()
        provider.start()
        seedKey(baseUrl = provider.url("/").toString())
    }

    @After
    fun stopProvider() {
        provider.shutdown()
    }

    private fun sse(delta: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":$delta}]}\n\ndata: [DONE]\n\n")

    @Test
    fun the_voice_rule_reaches_the_model_and_a_human_reply_stays_one_line() {
        provider.enqueue(sse("""{"content":"$reply"}"""))

        runBlocking { Graph.chat.send("خلصت التسوية؟") }
        awaitTrue(30_000) { Graph.chat.status.value is ChatStatus.Idle && !Graph.chat.messages.value.last().streaming }

        // Any request the app sent for this turn, not just the first: a second call for a title or
        // a summary would otherwise be the one read and the rule would look missing.
        val bodies = (1..3).mapNotNull {
            provider.takeRequest(10, TimeUnit.SECONDS)?.body?.readUtf8()
        }
        assertTrue("the turn reached the provider", bodies.isNotEmpty())
        val sent = bodies.firstOrNull { it.contains("## How you talk") } ?: bodies.first()
        assertTrue("the request carries the voice rule", sent.contains("## How you talk"))
        assertTrue("and the rule says Egyptian Arabic", sent.contains("Egyptian Arabic"))
        assertTrue("and that headings are out", sent.contains("No headings"))
        assertTrue("and no closing offer", sent.contains("Do not close with an offer"))

        val answers = Graph.chat.messages.value.filter { it.role == ChatMessage.Role.ASSISTANT && it.content.isNotBlank() }
        val answer = answers.last().content.trim()
        assertTrue("the answer is on screen", answer.contains("خلّصت التسوية"))
        assertTrue("one short line, not a report: $answer", answer.length < 200)
        assertFalse("no heading was added around it: $answer", answer.contains("## "))
        assertFalse("no bulleted breakdown: $answer", answer.contains("\n- "))
    }
}
