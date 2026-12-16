package dev.musaed.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import dev.musaed.app.data.extensions.Hashing
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.ComponentRuntime
import dev.musaed.app.data.extensions.ExtensionSource
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.PlannedFile
import dev.musaed.app.data.extensions.PluginAgent
import dev.musaed.app.data.extensions.PluginCommand
import java.util.Collections
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A plugin's command and its agent, run on the device through the app's own path.
 *
 * The command is typed the way a person types it, and the request the app sends has to carry the
 * command's own body with the words after the name where the body asked for them. The agent is
 * asked for by the model through the one tool, and the request that goes out has to carry the
 * agent's own file and the request, and nothing of the conversation.
 *
 * The provider is a mock on the device, so nothing here claims a real model answered. What it
 * proves is what this app sends and what it does with the answer.
 */
class CommandsAndAgentsDeviceTest : AppUiTest() {

    private val provider = MockWebServer()
    private val bodies: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private val commandBody = """
        ---
        description: Brainstorm a product idea
        argument-hint: "<topic>"
        ---
        Brainstorm the topic the user named: ${'$'}ARGUMENTS
        Start from the numbers they gave and say what is missing.
    """.trimIndent()

    private val agentBody = """
        ---
        name: quality-assurance
        description: >
          Checks content against the brand standards before it is shown.
        ---
        You check content against the brand standards. Reply with what is wrong, in one line.
    """.trimIndent()

    private fun text(answer: String): String =
        "data: {\"choices\":[{\"delta\":{\"content\":\"$answer\"}}]}\n\n" +
            "data: [DONE]\n\n"

    @After
    fun stopProvider() {
        runCatching { provider.shutdown() }
    }

    override fun onBeforeLaunch() {
        skipOnboarding()
        provider.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                bodies += body
                // Decided by what the request carries, not by counting: the agent's own file is
                // the nested run, the command's body is the command turn, the agent's answer
                // coming back is the turn that finishes, and anything else is the first request
                // of the agent test, which asks for the agent.
                val stream = when {
                    body.contains("You check content against the brand standards") ->
                        text("نتيجة الوكيل: سليم")
                    body.contains("Brainstorm the topic the user named") -> text("خلصت")
                    body.contains("نتيجة الوكيل: سليم") -> text("خلصت")
                    else -> "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\"," +
                        "\"function\":{\"name\":\"musaed__run_agent\",\"arguments\":" +
                        "\"{\\\"agent\\\":\\\"quality-assurance\\\",\\\"request\\\":\\\"check the draft\\\"}\"}}]}}]}\n\n" +
                        "data: [DONE]\n\n"
                }
                return MockResponse()
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(stream)
            }
        }
        provider.start()
        seedKey(baseUrl = provider.url("").toString(), apiKey = "sk-mock")
        Graph.settings.setAllowAllTools(true)
        Graph.extensions.install(pluginPlan())
    }

    private fun pluginPlan(): InstallPlan {
        fun file(path: String, text: String, role: String) = PlannedFile(
            path = path,
            bytes = text.toByteArray(Charsets.UTF_8).size.toLong(),
            sha256 = Hashing.sha256(text),
            text = text,
            role = role
        )
        return InstallPlan(
            source = ExtensionSource("anthropics", "knowledge-work-plugins", "main", "brand-voice"),
            commit = "ac1fedc80c3113d3e2dee55b7c5a17ff887d0c25",
            kind = ComponentKind.PLUGIN,
            runtime = ComponentRuntime.PROMPT,
            name = "brand-voice",
            description = "Brand voice",
            version = "1.0.0",
            componentId = "anthropics/knowledge-work-plugins/brand-voice",
            files = listOf(
                file("brand-voice/commands/brainstorm.md", commandBody, "command"),
                file("brand-voice/agents/quality-assurance.md", agentBody, "agent")
            ),
            commands = listOf(
                PluginCommand(
                    name = "brainstorm",
                    description = "Brainstorm a product idea",
                    argumentHint = "<topic>",
                    entryPath = "brand-voice/commands/brainstorm.md"
                )
            ),
            agents = listOf(
                PluginAgent(
                    name = "quality-assurance",
                    description = "Checks content against the brand standards before it is shown.",
                    entryPath = "brand-voice/agents/quality-assurance.md"
                )
            )
        )
    }

    /**
     * The drawn line of a node, read back from the layout rather than from the text it was given:
     * where each character ended up is the thing a person sees, and it is the thing that was wrong.
     */
    private fun laidOut(node: androidx.compose.ui.test.SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertTrue("the node had no layout to read", results.isNotEmpty())
        return results.first()
    }

    /**
     * The command reads `/name` with the slash in front of it, in a line whose other words are
     * Arabic. Before the isolate went in, the same line drew as `name/` with the slash pushed to the
     * far end of the run, which is what the picture of the review and of the bubble both showed.
     */
    private fun assertCommandReadsLeftToRight(layout: TextLayoutResult, where: String) {
        val shown = layout.layoutInput.text.text
        // The code points go into every message: a directional mark is invisible in a log, and
        // "the string looks right" is exactly the judgement that let this defect through twice.
        val codes = shown.map { it.code }.joinToString(" ")
        val slash = shown.indexOf('/')
        assertTrue("$where: the line carries the command at all: $shown ($codes)", slash >= 0)
        assertTrue(
            "$where: the command is drawn as its own left-to-right run: $shown ($codes)",
            shown.contains('\u2066')
        )
        val name = shown.substring(slash + 1).takeWhile { it.isLetterOrDigit() || it == '-' || it == '_' }
        assertTrue("$where: the name is on the line: $shown", name.isNotEmpty())

        assertEquals(
            "$where: the slash and the name are on one line: $shown",
            layout.getLineForOffset(slash),
            layout.getLineForOffset(slash + 1)
        )
        val slashBox = layout.getBoundingBox(slash)
        val firstBox = layout.getBoundingBox(slash + 1)
        assertTrue(
            "$where: the slash sits in front of the name, not behind it: $shown",
            slashBox.right <= firstBox.left + 1f
        )
        for (i in slash + 2..slash + name.length) {
            val previous = layout.getBoundingBox(i - 1)
            val current = layout.getBoundingBox(i)
            assertTrue(
                "$where: the name reads left to right at character $i: $shown",
                current.left > previous.left
            )
        }
        val arabic = shown.indexOfFirst { it.code in 0x0600..0x06FF }
        if (arabic >= 0) {
            val argument = layout.getBoundingBox(arabic)
            val lastOfName = layout.getBoundingBox(slash + name.length)
            assertTrue(
                "$where: the Arabic argument sits outside the name, not inside it: $shown",
                argument.left < slashBox.left || argument.left > lastOfName.right
            )
        }
    }

    @Test
    fun theCommandBodyReachesTheRequestWithItsArguments() {
        waitForText("إيه اللي في دماغك")
        typeIntoField(0, "/brainstorm ربحية الربع")
        // What the field draws while the command is still being typed: the same defect, in the same
        // place a person sees it first.
        assertCommandReadsLeftToRight(
            laidOut(compose.onAllNodes(hasSetTextAction()).onFirst()),
            "the composer"
        )
        shoot("command-in-composer")
        tapDesc("إرسال")

        waitForText("خلصت", 60_000)
        // The bubble, not the field: the field carries a set-text action and the bubble does not,
        // and the argument's own words are what only the bubble holds once the command has been
        // sent and the field is empty again.
        assertCommandReadsLeftToRight(
            laidOut(
                compose.onAllNodes(
                    androidx.compose.ui.test.hasText("ربحية الربع", substring = true) and
                        !hasSetTextAction()
                ).onFirst()
            ),
            "the bubble"
        )
        shoot("command-in-chat")
        val sent = bodies.firstOrNull { it.contains("Brainstorm the topic the user named") }
        assertTrue("the command's own body reached the model: ${bodies.size} requests", sent != null)
        assertTrue(
            "and the words after the name are where the body asked for them: $sent",
            sent!!.contains("Brainstorm the topic the user named: ربحية الربع")
        )
        assertTrue(
            "the token itself is not sent as words: $sent",
            !sent.contains("/brainstorm")
        )
        assertTrue(
            "the command's front matter is not sent as instruction: $sent",
            !sent.contains("argument-hint") && !sent.contains("description: Brainstorm")
        )
        assertTrue(
            "and nothing that is only drawn for the screen reaches the request: $sent",
            !sent.contains('\u2066') && !sent.contains('\u2069')
        )
    }

    @Test
    fun theAgentRunsInItsOwnContextAndItsAnswerComesBack() {
        waitForText("إيه اللي في دماغك")
        typeIntoField(0, "راجع المسودة")
        tapDesc("إرسال")

        waitForText("خلصت", 90_000)
        val nested = bodies.firstOrNull { it.contains("You check content against the brand standards") }
        assertTrue("the agent's own file was sent: ${bodies.size} requests", nested != null)
        assertTrue("with the request it was given: $nested", nested!!.contains("check the draft"))
        assertTrue(
            "and not the conversation it was asked from: $nested",
            !nested.contains("راجع المسودة")
        )
    }
}
