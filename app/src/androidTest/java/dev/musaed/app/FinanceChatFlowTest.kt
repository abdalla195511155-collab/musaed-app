package dev.musaed.app

import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatStatus
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.ComponentRuntime
import dev.musaed.app.data.extensions.ExtensionSource
import dev.musaed.app.data.extensions.Hashing
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.PlannedFile
import dev.musaed.app.data.extensions.PluginSkill
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/** Deterministic provider, actual Android picker, app arithmetic, workbook, card and reopen. */
class FinanceChatFlowTest : AppUiTest() {
    override val manualClock = true
    private val provider = MockWebServer()
    private val device get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val xlsx = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    override fun onBeforeLaunch() {
        skipOnboarding()
        provider.start()
        seedKey(baseUrl = provider.url("/").toString())
        val body = "Match the two attached files with reconcile_files. Report only the file receipt."
        val entry = "finance/skills/reconciliation/SKILL.md"
        Graph.extensions.install(InstallPlan(
            source = ExtensionSource("anthropics", "knowledge-work-plugins", "main", "finance"),
            commit = "test-fixture",
            kind = ComponentKind.PLUGIN,
            runtime = ComponentRuntime.PROMPT,
            name = "finance",
            description = "Synthetic Finance test component",
            version = "test",
            componentId = "anthropics/knowledge-work-plugins/finance",
            files = listOf(PlannedFile(entry, body.toByteArray().size.toLong(), Hashing.sha256(body), body, "skill")),
            skills = listOf(PluginSkill("reconciliation", "Match bank and ledger", "finance/skills/reconciliation", entry))
        ))
    }

    @After fun stopProvider() { provider.shutdown() }

    private fun sse(delta: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":$delta}]}\n\ndata: [DONE]\n\n")

    private fun capture(name: String) {
        val target = File(app.filesDir, "exports/$name.png")
        target.parentFile?.mkdirs()
        assertTrue("Could not capture $name", device.takeScreenshot(target))
    }

    private fun attach(name: String, expected: Int) {
        tapDescExact("مرفق")
        if (!device.wait(Until.hasObject(By.text(name)), 4_000)) {
            device.findObject(By.descContains("Show roots"))?.click()
            device.wait(Until.findObject(By.text("Downloads")), 15_000)?.click()
        }
        val file = device.wait(Until.findObject(By.text(name)), 20_000)
        assertNotNull("The Android picker does not show $name", file)
        file!!.click()
        awaitTrue(45_000) {
            compose.onAllNodesWithContentDescription("شيل المرفق", substring = true)
                .fetchSemanticsNodes().size == expected
        }
    }

    @Test
    fun finance_skill_writes_one_verified_workbook_and_reopens_its_chat_card() {
        val args = """{"bank_file":"sep.pdf","ledger_file":"gl.xlsx","date_window_days":3}"""
        val callId = "finance-flow-receipt"
        provider.enqueue(sse("""{"tool_calls":[{"index":0,"id":"$callId","function":{"name":"musaed__reconcile_files","arguments":${JsonPrimitive(args)}}}]}"""))
        provider.enqueue(sse("""{"content":"التسوية خلصت. افتح ملف التسوية من البطاقة."}"""))

        tapDescExact("قائمة الإضافة")
        waitForText("إضافة للمحادثة")
        tapExact("الإضافات")
        tap("finance")
        waitForText("reconciliation")
        capture("01-finance-skill-picker")
        tapExact("reconciliation")
        awaitTrue(20_000) { Graph.chat.selectedSkill.value?.name == "reconciliation" }
        attach("gl.xlsx", 1)
        attach("sep.pdf", 2)
        typeIntoField(0, "طابق كشف البنك مع دفتر الأستاذ المرفق")
        Graph.audit.clear()
        val chatId = Graph.chat.currentId.value
        tapDescExact("إرسال")
        awaitTrue(30_000) { Graph.chat.approval.value?.tool == "reconcile_files" }
        assertTrue("A workbook appeared before approval", Graph.artifacts.artifacts.value.none { it.conversationId == chatId })
        assertTrue("The progress panel did not record the reconciliation", Graph.chat.progress.value.steps.isNotEmpty())
        capture("02-reconciliation-progress")
        compose.runOnIdle { Graph.chat.resolveApproval(allow = true) }
        awaitTrue(60_000) { Graph.chat.status.value is ChatStatus.Idle &&
            Graph.chat.messages.value.any { it.role == ChatMessage.Role.ASSISTANT && it.content.contains("التسوية خلصت") } }
        val persisted = ArtifactStore(app).artifacts.value.filter { it.conversationId == chatId }
        assertEquals("one saved workbook, not a redundant write", 1, persisted.size)
        val file = persisted.single()
        assertEquals(callId, file.callId)
        assertEquals(xlsx, file.mime)
        assertEquals("reconciliation-gl.xlsx", file.name)
        val bytes = File(Graph.artifacts.pathOf(file))
        assertTrue(bytes.isFile && bytes.length() == file.sizeBytes && file.sizeBytes > 0)
        ZipFile(bytes).use { zip -> assertNotNull(zip.getEntry("xl/worksheets/sheet4.xml")) }
        assertEquals(listOf("reconcile_files"), Graph.audit.entries.value.filter { it.connector == "musaed" }.map { it.tool })
        val first = provider.takeRequest(3, TimeUnit.SECONDS)!!.body.readUtf8()
        val second = provider.takeRequest(3, TimeUnit.SECONDS)!!.body.readUtf8()
        assertTrue("Selected Finance skill did not reach the provider", first.contains("Match the two attached files"))
        assertTrue("Receipt name was not sent back to the model", second.contains(file.name))
        assertFalse("A stale instruction survived", second.contains("pass them to write_file as they are"))

        assertTrue("File card was not shown", scrollToExactText(file.name))
        waitForText("فتح باستخدام")
        capture("03-reconciliation-file-card")
        scenario.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.runOnIdle { Graph.chat.openChat(chatId) }
        waitForText("التسوية خلصت", 20_000)
        assertTrue("File card was lost on reopening the conversation", scrollToExactText(file.name))
        capture("04-file-card-after-reopen")
        tapExact("فتح باستخدام")
        val reader = device.wait(Until.findObject(By.text("Workbook test reader")), 15_000)
        assertNotNull("Android did not offer the compatible workbook reader", reader)
        capture("05-android-workbook-chooser")
        reader!!.click()
        device.findObject(By.textMatches("(?i)just once"))?.click()
        assertTrue("The receiving APK did not read four worksheets from the granted URI",
            device.wait(Until.hasObject(By.text("Workbook verified: 4 sheets")), 15_000))
        capture("06-reader-verifies-four-sheets")
    }
}
