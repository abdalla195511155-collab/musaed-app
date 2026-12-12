package dev.musaed.app

import androidx.test.platform.app.InstrumentationRegistry
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.ChatMessage
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * A plain question gets a plain answer, with no tool run at all.
 *
 * The check is mechanical on purpose. The question has one right answer - the day after Saturday
 * 12 December 2026 is 2026-12-13 - so an answer that is fluent and wrong fails here, and so does a
 * turn that answers nothing. The audit log has to be empty when it is done: a conversational
 * message that reaches for Python is the failure this exists to catch.
 */
class PlainConversationTest : AppUiTest() {

    private val apiKey: String? by lazy {
        InstrumentationRegistry.getArguments().getString("musaedApiKey")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private val arg = { name: String, fallback: String ->
        InstrumentationRegistry.getArguments().getString(name)?.trim()
            ?.takeIf { it.isNotEmpty() } ?: fallback
    }

    private val baseUrl: String get() = arg("musaedBaseUrl", "https://integrate.api.nvidia.com/v1")
    private val model: String get() = arg("musaedModel", "nvidia/nemotron-3.5-lightning-30b-a3b")

    override val startRoute: String? get() = null
    override val manualClock: Boolean get() = true

    override fun onBeforeLaunch() {
        skipOnboarding()
    }

    @Test
    fun a_plain_question_is_answered_in_words_and_runs_nothing() {
        assumeTrue("no musaedApiKey was passed to the runner", apiKey != null)
        Graph.settings.update { it.copy(onboardingDone = true) }
        Graph.settings.upsertKey(
            ApiKey(label = "التجربة", baseUrl = baseUrl, model = model, apiKey = apiKey!!)
        )
        scenario.close()
        scenario = androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()

        // Nothing from an earlier run can be counted as this turn's work.
        Graph.audit.clear()
        val before = Graph.chat.messages.value.size

        waitForText("إيه اللي في دماغك")
        typeIntoField(
            0,
            "النهاردة السبت 12 ديسمبر 2026. اكتب بس تاريخ يوم الأحد اللي بعده بالصيغة yyyy-mm-dd."
        )
        tapDesc("إرسال")

        // Wait for the answer itself, not for the first message to appear. A streaming turn puts an
        // empty assistant message in the list the moment it starts, so counting messages passed in
        // one second on an empty placeholder and read that as "the app dropped the answer". That
        // was this test being wrong about what it was looking at.
        val answered = runCatching {
            awaitTrue(180_000) {
                Graph.chat.messages.value.drop(before).any {
                    it.role == ChatMessage.Role.ASSISTANT && it.content.contains("2026-12-13")
                }
            }
        }.isSuccess
        val answer = Graph.chat.messages.value
            .drop(before)
            .lastOrNull { it.role == ChatMessage.Role.ASSISTANT }
            ?.content
            .orEmpty()

        assertTrue(
            "the answer does not give 2026-12-13, so it is wrong however it reads. " +
                "messages=${Graph.chat.messages.value.size}, answer=[${answer.take(400)}]",
            answered
        )
        assertTrue(
            "a conversational question ran ${Graph.audit.entries.value.size} tool call(s): " +
                Graph.audit.entries.value.joinToString(", ") { it.tool },
            Graph.audit.entries.value.isEmpty()
        )
    }
}
