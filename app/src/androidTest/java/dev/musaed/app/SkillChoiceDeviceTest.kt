package dev.musaed.app

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.ComponentRuntime
import dev.musaed.app.data.extensions.ExtensionSource
import dev.musaed.app.data.extensions.Hashing
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.PlannedFile
import dev.musaed.app.data.extensions.PluginSkill
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app chooses the skill from the request, and the choice is visible and correctable.
 *
 * Claude's method is that he types the request and the skill is picked for him; our app made him
 * open a menu and pick by hand, which is a different thing to use. The prompt has told the model to
 * read a skill's SKILL.md and follow it for a while - that read is now recorded as the choice and
 * shown in the chip, the same chip the menu fills.
 *
 * Against the mock provider on purpose: what is being proved is the app's behaviour - that a read
 * becomes the skill in play, that the chip says so, and that his own pick overrules it - not the
 * model's judgement, which only his phone can answer for.
 */
class SkillChoiceDeviceTest : AppUiTest() {

    private val provider = MockWebServer()
    private val device get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private val prepEntry = "finance/skills/journal-entry-prep/SKILL.md"
    private val auditEntry = "finance/skills/audit-support/SKILL.md"

    override fun onBeforeLaunch() {
        skipOnboarding()
        provider.start()
        seedKey(
            baseUrl = provider.url("/").toString(),
            model = "nvidia/nemotron-3.5-super-vl-120b-a12b"
        )
        val prep = "Prepare the journal entry from the attached statement and the chart of accounts."
        val audit = "Build the audit support pack from the attached documents."
        Graph.extensions.install(InstallPlan(
            source = ExtensionSource("anthropics", "knowledge-work-plugins", "main", "finance"),
            commit = "test-fixture",
            kind = ComponentKind.PLUGIN,
            runtime = ComponentRuntime.PROMPT,
            name = "finance",
            description = "Synthetic Finance test component",
            version = "test",
            componentId = "anthropics/knowledge-work-plugins/finance",
            files = listOf(
                PlannedFile(prepEntry, prep.toByteArray().size.toLong(), Hashing.sha256(prep), prep, "skill"),
                PlannedFile(auditEntry, audit.toByteArray().size.toLong(), Hashing.sha256(audit), audit, "skill")
            ),
            skills = listOf(
                PluginSkill("journal-entry-prep", "Prepare a journal entry", "finance/skills/journal-entry-prep", prepEntry),
                PluginSkill("audit-support", "Audit support pack", "finance/skills/audit-support", auditEntry)
            )
        ))
    }

    @After
    fun stopProvider() {
        provider.shutdown()
    }

    private fun sse(delta: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":$delta}]}\n\ndata: [DONE]\n\n")

    private fun toolCall(name: String, arguments: String, id: String) = sse(
        """{"tool_calls":[{"index":0,"id":"$id","function":{"name":"musaed__$name","arguments":${
            kotlinx.serialization.json.JsonPrimitive(arguments)
        }}}]}"""
    )

    private fun capture(name: String) {
        val target = File(app.filesDir, "screenshots/$name.png")
        target.parentFile?.mkdirs()
        assertTrue("Could not capture $name", device.takeScreenshot(target))
    }

    @Test
    fun a_request_with_no_skill_chosen_is_given_the_skill_the_model_read() {
        // The model reads the skill's own file, then answers: that read is the choice.
        provider.enqueue(toolCall("read_skill_file", """{"path":"$prepEntry"}""", "read-1"))
        provider.enqueue(sse("""{"content":"جهزت القيد."}"""))

        runBlocking { Graph.chat.send("اعمل قيد يومية للمصروفات دي") }
        awaitTrue(30_000) {
            Graph.chat.selectedSkill.value?.name == "journal-entry-prep" &&
                Graph.chat.status.value is dev.musaed.app.data.ChatStatus.Idle
        }

        val chosen = Graph.chat.selectedSkill.value
        assertEquals("the skill the model read is in play", "journal-entry-prep", chosen?.name)
        assertTrue("and it is marked as the app's choice", chosen?.auto == true)
        waitForText("journal-entry-prep")
        capture("skill-choice-app-picked")

        // His own pick overrules it, and the app's pick is gone rather than fighting it.
        Graph.chat.selectSkill(
            SelectedSkill(id = chosen!!.id, name = chosen.name, componentName = chosen.componentName)
        )
        assertTrue("a pick of his own is his", Graph.chat.selectedSkill.value?.auto == false)
    }

    @Test
    fun a_wrong_pick_is_visible_and_replaced_without_starting_over() {
        // The model reaches for the wrong skill first: audit-support, not the journal entry.
        provider.enqueue(toolCall("read_skill_file", """{"path":"$auditEntry"}""", "read-2"))
        provider.enqueue(sse("""{"content":"فتحت دعم المراجعة."}"""))

        runBlocking { Graph.chat.send("اعمل قيد يومية للمصروفات دي") }
        awaitTrue(30_000) { Graph.chat.selectedSkill.value?.name == "audit-support" }

        assertEquals("the wrong pick is shown, not hidden", "audit-support",
            Graph.chat.selectedSkill.value?.name)
        waitForText("audit-support")
        capture("skill-choice-wrong-pick")

        // Correcting it is picking another skill: no restart, no re-send.
        // The same resolution the menu uses: the installed skill, by the file that holds it.
        val prep = Graph.extensionSkills.chosenBy(prepEntry)
        assertTrue("the journal entry skill is offered", prep != null)
        Graph.chat.selectSkill(prep)
        awaitTrue(10_000) { Graph.chat.selectedSkill.value?.name == "journal-entry-prep" }
        assertEquals("journal-entry-prep", Graph.chat.selectedSkill.value?.name)
        assertNull("and the app is not overriding his pick", Graph.chat.selectedSkill.value?.takeIf { it.auto })
        capture("skill-choice-corrected")
    }
}
