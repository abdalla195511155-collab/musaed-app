package dev.musaed.app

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

    @Test
    fun theCommandBodyReachesTheRequestWithItsArguments() {
        waitForText("إيه اللي في دماغك")
        typeIntoField(0, "/brainstorm ربحية الربع")
        tapDesc("إرسال")

        waitForText("خلصت", 60_000)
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
