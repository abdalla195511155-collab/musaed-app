package dev.musaed.app

import android.util.Base64
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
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
import dev.musaed.app.ui.chat.CHAT_MESSAGES_TAG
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
import java.util.regex.Pattern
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

    private fun pickerClick(selector: BySelector, label: String, timeoutMs: Long) {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        var staleCount = 0
        var lastStale: StaleObjectException? = null
        while (android.os.SystemClock.elapsedRealtime() < deadline && staleCount < 3) {
            try {
                val current = device.findObject(selector)
                if (current != null) {
                    current.click()
                    return
                }
            } catch (stale: StaleObjectException) {
                staleCount++
                lastStale = stale
            }
            Thread.sleep(150)
        }
        throw AssertionError("could not click $label on the device (stale nodes: $staleCount)", lastStale)
    }

    private fun captureEvidence(label: String) {
        val exports = File(app.filesDir, "exports").apply { mkdirs() }
        runCatching { capture(label) }.onFailure {
            android.util.Log.w("MusaedShots", "Could not capture $label", it)
        }
        runCatching { device.dumpWindowHierarchy(File(exports, "$label.xml")) }.onFailure {
            android.util.Log.w("MusaedShots", "Could not dump the hierarchy for $label", it)
        }
    }

    // Emit only this synthetic test's evidence while it is alive. A separate log tag keeps
    // the data readable by the CI host even after Gradle clears or uninstalls the app.
    private fun stageFinanceEvidence() {
        File(app.filesDir, "exports").listFiles().orEmpty().filter {
            it.isFile && it.name.matches(Regex("(?:0[0-6][a-z]?-|picker-failure-|finance-combined-verified)[a-zA-Z0-9._-]*"))
        }.forEach { file ->
            val buffer = ByteArray(2048)
            var part = 0
            file.inputStream().use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    val data = Base64.encodeToString(buffer, 0, count, Base64.NO_WRAP)
                    android.util.Log.i("MusaedExport", "PART ${file.name} $part $data")
                    part++
                }
            }
            android.util.Log.i("MusaedExport", "DONE ${file.name} $part ${file.length()}")
        }
    }

    @After fun exportSyntheticFinanceEvidence() {
        runCatching { stageFinanceEvidence() }.onFailure {
            android.util.Log.w("MusaedShots", "Could not stage the synthetic finance evidence", it)
        }
    }

    /**
     * The fixture goes in without the system picker.
     *
     * It used to be tapped through DocumentsUI, which meant this test's first real step depended on
     * another app's layout: "Show roots" is a different node on different Android versions, the
     * first run shows an access prompt, and the recent view can already be showing Downloads. Every
     * one of those differences cost a full run. The bytes are now read off the device through the
     * shell and handed to the composer as the uri a picked file arrives as, so the app code under
     * test is the same code a person's tap runs and nothing outside the app is in the way.
     */
    private fun attach(name: String, expected: Int) {
        try {
            attachFromDevice(name, expected)
        } catch (failure: Throwable) {
            captureEvidence("attach-failure-$expected")
            throw failure
        }
    }

    @Test
    fun finance_skill_writes_one_verified_workbook_and_reopens_its_chat_card() {
        val args = """{"bank_file":"sep.pdf","ledger_file":"gl.xlsx","date_window_days":3}"""
        val callId = "finance-flow-receipt"
        provider.enqueue(sse("""{"tool_calls":[{"index":0,"id":"$callId","function":{"name":"musaed__reconcile_files","arguments":${JsonPrimitive(args)}}}]}"""))
        // These figures belong to the generated fixture. The separate workbook checks below
        // still inspect the emitted file and the real reconcile_files receipt, not this answer.
        val tableAnswer = """
            التسوية خلصت. افتح ملف التسوية من البطاقة.

            | البيان | العدد |
            | --- | ---: |
            | حركات مطابقة | 240 |
            | في البنك فقط | 360 |
            | الإجمالي | 600 |
        """.trimIndent()
        provider.enqueue(sse("""{"content":${JsonPrimitive(tableAnswer)}}"""))

        captureEvidence("00-finance-before-first-tap")
        tapDescExact("قائمة الإضافة")
        waitForText("المهارات والإضافات")
        tapExact("المهارات والإضافات")
        tap("finance")
        waitForText("reconciliation")
        capture("01-finance-skill-picker")
        tapExact("reconciliation")
        assertTrue("The skill applied before explicit confirmation", Graph.chat.selectedSkill.value == null)
        tapExact("استخدم المهارة")
        awaitTrue(20_000) { Graph.chat.selectedSkill.value?.name == "reconciliation" }
        waitForDesc("شيل المهارة")
        capture("01b-selected-skill-chip")
        tapDescExact("شيل المهارة")
        assertTrue("Removing the skill chip did not clear the skill", Graph.chat.selectedSkill.value == null)
        tapDescExact("قائمة الإضافة")
        tapExact("المهارات والإضافات")
        tap("finance")
        tapExact("reconciliation")
        tapExact("استخدم المهارة")
        attach("gl.xlsx", 1)
        attach("sep.pdf", 2)
        typeIntoField(0, "طابق كشف البنك مع دفتر الأستاذ المرفق")
        Graph.audit.clear()
        val chatId = Graph.chat.currentId.value
        val sendStarted = android.os.SystemClock.elapsedRealtime()
        tapDescExact("إرسال")
        awaitTrue(30_000) { Graph.chat.approval.value?.tool == "reconcile_files" }
        assertTrue("A workbook appeared before approval", Graph.artifacts.artifacts.value.none { it.conversationId == chatId })
        assertTrue("The progress panel did not record the reconciliation", Graph.chat.progress.value.steps.isNotEmpty())
        capture("02-reconciliation-progress")
        val approvedAt = android.os.SystemClock.elapsedRealtime()
        val allow = device.wait(Until.findObject(By.text("السماح مرة")), 15_000)
        assertNotNull("The explicit approval button was not reachable", allow)
        allow!!.click()
        awaitTrue(60_000) { Graph.chat.status.value is ChatStatus.Idle &&
            Graph.chat.messages.value.any { it.role == ChatMessage.Role.ASSISTANT && it.content.contains("التسوية خلصت") } }
        val completedAt = android.os.SystemClock.elapsedRealtime()
        val persisted = ArtifactStore(app).artifacts.value.filter { it.conversationId == chatId }
        assertEquals("one saved workbook, not a redundant write", 1, persisted.size)
        val file = persisted.single()
        assertEquals(callId, file.callId)
        assertEquals(xlsx, file.mime)
        assertEquals("reconciliation-gl.xlsx", file.name)
        val bytes = File(Graph.artifacts.pathOf(file))
        assertTrue(bytes.isFile && bytes.length() == file.sizeBytes && file.sizeBytes > 0)
        ZipFile(bytes).use { zip -> assertNotNull(zip.getEntry("xl/worksheets/sheet4.xml")) }
        val calls = Graph.audit.entries.value.filter { it.connector == "musaed" }
        assertEquals(listOf("reconcile_files"), calls.map { it.tool })
        val receipt = Graph.chat.messages.value.single { it.role == ChatMessage.Role.TOOL && it.toolCallId == callId }.content
        assertTrue("Statement controls missing", receipt.contains("statement: 600 rows rebuilt from 63 page(s)"))
        assertTrue("Ledger controls missing", receipt.contains("ledger: 314 posting(s)"))
        assertTrue("Ledger closing total missing", receipt.contains("846394.80"))
        File(app.filesDir, "exports/finance-combined-verified.xlsx").let {
            it.parentFile?.mkdirs()
            bytes.copyTo(it, overwrite = true)
        }
        android.util.Log.i("MusaedShots", "Finance flow synthetic timings: send-to-approval=" +
            (approvedAt - sendStarted) + "ms, approval-to-answer=" + (completedAt - approvedAt) +
            "ms, audited-tool=" + calls.single().durationMs + "ms, workbook=" + file.sizeBytes + " bytes")
        val first = provider.takeRequest(3, TimeUnit.SECONDS)!!.body.readUtf8()
        val second = provider.takeRequest(3, TimeUnit.SECONDS)!!.body.readUtf8()
        assertTrue("Selected Finance skill did not reach the provider", first.contains("Match the two attached files"))
        assertTrue("Receipt name was not sent back to the model", second.contains(file.name))
        assertFalse("A stale instruction survived", second.contains("pass them to write_file as they are"))

        val messages = Graph.chat.messages.value
        val toolIndex = messages.indexOfFirst { it.role == ChatMessage.Role.TOOL && it.toolCallId == callId }
        val resultIndex = messages.indexOfLast { it.role == ChatMessage.Role.ASSISTANT && it.content == tableAnswer }
        val callIndex = messages.indexOfFirst { message -> message.toolCalls.any { it.id == callId } }
        assertTrue("The call, receipt and final answer must all be in the transcript",
            callIndex >= 0 && toolIndex > callIndex && resultIndex > toolIndex)
        // The message list by name, not "the first scrollable on the screen": a composer or a
        // sheet with its own scroll container used to make this ambiguous.
        val conversation = compose.onNodeWithTag(CHAT_MESSAGES_TAG)
        fun showMessage(messageIndex: Int) {
            // Conversation starts with a spacer. The exact index also works with the manual clock.
            conversation.performScrollToIndex(messageIndex + 1)
            settle()
        }
        fun assertNoWireOrRawToolText() {
            listOf("musaed__reconcile_files", "statement: 600 rows rebuilt", "ledger: 314 posting(s)",
                "It holds the four sheets already", receipt.lineSequence().first { it.isNotBlank() }.trim())
                .forEach { raw -> assertFalse("Chat exposed a wire name or raw tool text", hasText(raw)) }
        }
        val label = "مطابقة الكشف مع دفتر الأستاذ · sep.pdf + gl.xlsx"
        showMessage(callIndex)
        assertTrue("Assistant tool call has no readable label", hasExactText(label))
        assertNoWireOrRawToolText()
        showMessage(toolIndex)
        assertTrue("Tool result has no readable label", hasExactText(label))
        tapExact("التفاصيل")
        assertTrue("Expanded facts need a note that the counts come from tool text",
            hasExactText("الأرقام دي من نص نتيجة الأداة، مش من بيانات منظمة"))
        assertNoWireOrRawToolText()
        capture("02b-readable-tool-details")
        tapExact("أقل")
        showMessage(resultIndex)
        listOf("البيان", "العدد", "حركات مطابقة", "240", "في البنك فقط", "360", "الإجمالي", "600").forEach { cell ->
            assertTrue("Arabic result table did not display cell: $cell", compose.onNodeWithText(cell).isDisplayed())
        }
        assertFalse("The response showed pipe markup rather than cells", hasText("| البيان |"))
        assertNoWireOrRawToolText()
        capture("03b-arabic-result-table")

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
        val receiverPackage = "dev.musaed.app.test"
        try {
            // The card asks which app first, and the sheet lists the apps this phone really has.
            // The test's own receiver is one of them, so the file still reaches a real reader - by
            // a row with its name on it rather than by a system chooser the app no longer opens.
            captureEvidence("05-open-with-sheet")
            pickerClick(By.text("Workbook test reader"), "Workbook test reader", 20_000)
            val once = By.text(Pattern.compile("(?i)just once"))
            if (device.wait(Until.hasObject(once), 1_000)) pickerClick(once, "Just once", 3_000)
            assertTrue("The receiving APK did not read four worksheets from the granted URI",
                device.wait(Until.hasObject(By.pkg(receiverPackage).text("Workbook verified: 4 sheets")), 15_000))
        } catch (failure: Throwable) {
            captureEvidence("05-open-with-failure")
            android.util.Log.e("MusaedShots", "Open-with failed: MIME=${file.mime}; foreground=${device.currentPackageName}", failure)
            throw failure
        }
        capture("06-reader-verifies-four-sheets")
    }
}
