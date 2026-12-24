package dev.musaed.app

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatStatus
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * A connector configured in the app, and one of its tools called inside a finished chat turn.
 *
 * Everything before this proved a piece: the client speaks MCP to mcp.deepwiki.com from a JVM
 * probe, and the connectors screen adds, tests and saves a server against a mock. What has never
 * happened is the whole path in one run on a device - a real public MCP server typed into the
 * screen, its tools listed, a tool policy set to ask, the model choosing one of those tools in a
 * real turn, the approval card answered, and the tool's result reaching the answer.
 *
 * The server is mcp.deepwiki.com because it needs no credential and it is not ours, so a green run
 * is not the app agreeing with itself. It skips, not fails, when no key is handed to the runner,
 * and the model comes from the runner's own arguments, so an ordinary gate run stays green and
 * makes no network claim.
 */
class ConnectorLiveTurnTest : AppUiTest() {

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

    // The connectors screen is the subject of the first half, so the app opens on it; the chat is
    // underneath it, and back returns there, which is the stack a person has after tapping through.
    override val startRoute: String get() = "connectors"
    override val manualClock: Boolean get() = true

    override fun onBeforeLaunch() {
        skipOnboarding()
    }

    private fun step(name: String) {
        Log.i("MusaedConnector", "step: $name")
    }

    /**
     * A picture of whatever is on the screen.
     *
     * The device's own screenshot, not the Compose root: the approval card and the picker are
     * windows Compose does not own, and two failures were reported with no image at all because
     * the capture looked for a Compose hierarchy that was not there.
     */
    private fun captureScreen(name: String) {
        val target = File(app.filesDir, "screenshots/$name.png")
        target.parentFile?.mkdirs()
        val taken = runCatching {
            UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).takeScreenshot(target)
        }.getOrDefault(false)
        Log.i("MusaedShots", "device picture $name = $taken")
        step("picture: $name (device=$taken)")
    }

    /** Waits, and on a timeout says what was on screen instead of only that a condition failed. */
    private fun await(what: String, timeoutMs: Long, condition: () -> Boolean) {
        val reached = runCatching { awaitTrue(timeoutMs, condition) }
        if (reached.isFailure) {
            captureScreen("failed-" + what.replace(' ', '-'))
            throw AssertionError(
                "$what never happened in ${timeoutMs / 1000}s: " +
                    (reached.exceptionOrNull()?.message ?: "") + "; on screen: " + screenText().take(400)
            )
        }
    }

    @Test
    fun aConnectorToolIsCalledInsideARealTurn() {
        assumeTrue("no musaedApiKey was passed to the runner", apiKey != null)
        // The key is not what this test is about, and the key screen has its own tests: it goes in
        // through the store so the run spends its time on the connector.
        seedKey(label = "مفتاح التجربة", baseUrl = baseUrl, model = model, apiKey = apiKey!!)

        // 1. The connector, typed into the real screen, tested against the real server.
        step("connectors screen")
        waitForText("ضيف كونكتور")
        typeIntoField(0, "deepwiki")
        typeIntoField(1, ENDPOINT)
        step("test the connection against mcp.deepwiki.com")
        tap("اختبار الاتصال")
        await("the connection test", 90_000) { hasText("اتصل بنجاح") }
        captureScreen("connector-connected")
        step("save")
        tapExact("حفظ")
        await("the connector saved", 30_000) {
            Graph.settings.settings.value.mcpServers.any { it.url == ENDPOINT }
        }

        // 2. Its tools. Every deepwiki tool arrives without a read-only hint, so the app classifies
        // all three as writes, and its default for a write is to ask: the approval card is the path
        // this turn has to go through. Nothing is set here on purpose. The policy chips sit inside a
        // scrollable that never settles under Espresso's idle check on this emulator, and scrolling
        // to one hung a run for the whole eighty-minute ceiling; what the screen offers is proven by
        // ConnectorsTest, and what this test proves is the path a turn actually takes.
        step("open the tool list")
        tap("الأدوات")
        await("the server's tools listed", 30_000) { hasText("ask_wiki_question") }
        captureScreen("connector-tools")
        step("policies on disk: ${Graph.settings.settings.value.toolPolicies}")

        // 3. Back to the chat, and one turn that needs the tool.
        step("back to the chat")
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        await("the chat is in front", 30_000) { hasText("إيه اللي في دماغك") || hasText("اسأل أي حاجة") }

        // The approval switch, off. It defaults to ON, and with it on nothing ever asks: the call
        // runs and the audit row says "allow_all". That is the fact this test has to control,
        // because the path being proven is the one where the app stops and asks the person.
        step("the approval switch off")
        Graph.settings.setAllowAllTools(false)

        Graph.audit.clear()
        val before = Graph.chat.messages.value.size
        step("send the turn")
        typeIntoField(
            0,
            "لازم تستخدم كونكتور deepwiki: نادي أداة ask_wiki_question على الريبو " +
                "Kotlin/kotlinx.coroutines واسألها عن إيه، وبعدين لخّص اللي رجع في سطرين."
        )

        // The tap on send is the one gesture in this test that fails silently: a tap delivered
        // while the composer is still settling is swallowed, and the run then waits three minutes
        // for a card from a turn that never started - which is exactly how 9dd2d69 ended, with the
        // prompt typed in the field and the chat still empty. So the message appearing is what says
        // the send landed, and a second tap is the retry.
        await("the send button", 15_000) { hasDesc("إرسال") }
        tapDesc("إرسال")
        val sent = runCatching {
            awaitTrue(20_000) { Graph.chat.messages.value.any { it.role == ChatMessage.Role.USER } }
        }.isSuccess
        if (!sent) {
            step("the first send did not take, tapping again")
            tapDesc("إرسال")
        }
        await("the message sent", 30_000) {
            Graph.chat.messages.value.any { it.role == ChatMessage.Role.USER }
        }
        step("message sent")

        // 4. The model asks for the tool, the app stops and asks the person, and the call runs only
        // after the answer. That card is what makes this a turn and not a shortcut.
        step("wait for the approval card")
        await("the approval card", 180_000) { hasText("السماح مرة") }
        // The card is the last thing in the conversation, and the list is still settling on the
        // thinking block above it: a picture taken on the same frame shows the reasoning and not
        // the question. One beat, then the picture.
        pollPause(2_000)
        captureScreen("connector-approval")
        step("approve the tool call")
        tap("السماح مرة")

        await("the connector call", 120_000) {
            Graph.audit.entries.value.any { it.tool.contains("ask_wiki_question") }
        }
        val call = Graph.audit.entries.value.first { it.tool.contains("ask_wiki_question") }
        step(
            "call: ${call.tool} ${call.durationMs}ms error=${call.isError} " +
                "decision=${call.decision} args=${call.argumentsJson.take(160)}"
        )
        assertTrue(
            "the connector's call failed: ${call.tool} error=${call.isError} " +
                "decision=${call.decision} args=${call.argumentsJson.take(200)}",
            !call.isError
        )
        assertTrue(
            "the call did not go through the approval path (decision=${call.decision})",
            call.decision.isNotBlank() && call.decision != "blocked"
        )

        // 5. And the turn finishes. Not "an answer is streaming": a turn that is still running has
        // an assistant message with text in it, and on ebf2acb that is what the test read as the
        // answer - the picture taken at that moment shows the stop button, not a finished turn.
        await("the turn to finish", 240_000) {
            val status = Graph.chat.status.value
            (status is ChatStatus.Idle || status is ChatStatus.Failed) &&
                Graph.chat.messages.value.drop(before).none { it.streaming } &&
                // And the button a person reads: it is «إيقاف» while the turn runs and «إرسال»
                // when it is over. The state said Idle on e1dfe1d while the screen still showed
                // the stop button, so the screen is part of the condition, not decoration.
                hasDesc("إرسال") && !hasDesc("إيقاف")
        }
        val answer = Graph.chat.messages.value.drop(before)
            .lastOrNull { it.role == ChatMessage.Role.ASSISTANT }?.content.orEmpty()
        captureScreen("connector-answer")
        step("answer: " + answer.replace('\n', ' ').take(300))
        assertTrue(
            "the turn ran the connector but answered nothing: [$answer]",
            answer.trim().length > 40
        )
    }

    private companion object {
        /** A public MCP server nobody here wrote, and one that needs no credential. */
        const val ENDPOINT = "https://mcp.deepwiki.com/mcp"
    }
}
