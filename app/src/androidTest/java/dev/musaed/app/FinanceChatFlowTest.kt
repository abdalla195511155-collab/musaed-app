package dev.musaed.app

import android.util.Base64
import androidx.compose.ui.test.onAllNodesWithContentDescription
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
    companion object {
        /**
         * The sheets the workbook must have, in order: the three the request names, the contract's
         * four, then the documentation sheet the owner approved. One list, used by the sheet-order
         * assertion and by the reader's count, so neither can drift from the other.
         */
        private val EXPECTED_SHEETS = listOf(
            "المطابقة", "ملخص", "شهري",
            "التسوية البنكية", "دفتر الأستاذ", "كشف البنك", "المطابقة اليومية",
            "مصادر الأرقام والمعادلات"
        )
    }

    override val manualClock = true
    private val provider = MockWebServer()
    private val device get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val xlsx = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    override fun onBeforeLaunch() {
        skipOnboarding()
        provider.start()
        // His model in the composer, with a fake key and a canned reply: the picture of a run should
        // look like his phone, and the label says "test" so it never claims a real provider answered.
        seedKey(
            baseUrl = provider.url("/").toString(),
            model = "nvidia/nemotron-3.5-super-vl-120b-a12b"
        )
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
        // Into screenshots, not exports: exports is streamed out as base64 in the log, screenshots
        // is uploaded as files, and a picture nobody can open is not evidence.
        val target = File(app.filesDir, "screenshots/$name.png")
        target.parentFile?.mkdirs()
        assertTrue("Could not capture $name", device.takeScreenshot(target))
    }

    /**
     * Clicks a file row in the picker, scrolling the list until the row is on screen.
     *
     * Downloads holds every finance fixture as well as the two statements, and the picker lists the
     * newest rows first: gl.xlsx and sep.pdf were pushed before them and sat below the fold, where
     * a plain findObject cannot see them. The window hierarchy captured at that failure shows the
     * picker open on Downloads with aug.pdf and the f1-f5 books, and neither gl.xlsx nor sep.pdf.
     */
    private fun pickerScrollTo(name: String, timeoutMs: Long) {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            val row = runCatching { device.findObject(By.text(name)) }.getOrNull()
            if (row != null) {
                row.click()
                return
            }
            device.swipe(
                device.displayWidth / 2,
                (device.displayHeight * 0.8f).toInt(),
                device.displayWidth / 2,
                (device.displayHeight * 0.3f).toInt(),
                24
            )
            pollPause(250)
        }
        throw AssertionError("The picker never listed $name, even after scrolling")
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
            pollPause(150)
        }
        throw AssertionError("Android file picker could not click $label (stale nodes: $staleCount)", lastStale)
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

    private fun attach(name: String, expected: Int) {
        try {
            tapDescExact("مرفق")
            if (!device.wait(Until.hasObject(By.text(name)), 4_000)) {
                // Downloads may already be visible; open roots only if it is not. The roots list
                // refreshes while opening and invalidates a UiObject2 held across that refresh.
                if (!device.hasObject(By.text("Downloads"))) {
                    pickerClick(By.descContains("Show roots"), "Show roots", 10_000)
                }
                pickerClick(By.text("Downloads"), "Downloads", 15_000)
            }
            pickerScrollTo(name, 20_000)
            // The picker is another app, and until it closes there is no Compose hierarchy to read:
            // a query that runs in that window throws "No compose hierarchies found in the app"
            // instead of waiting. On 8cba4b1 that is exactly how this test failed - the scroll put
            // the tap in earlier, and the await began while DocumentsUI was still in front.
            device.wait(Until.hasObject(By.pkg("dev.musaed.app")), 20_000)
            awaitTrue(45_000) {
                hasExactText(name) && compose.onAllNodesWithContentDescription("شيل المرفق", substring = true)
                    .fetchSemanticsNodes().size == expected
            }
        } catch (failure: Throwable) {
            captureEvidence("picker-failure-$expected")
            throw failure
        }
    }

    @Test
    fun finance_skill_writes_one_verified_workbook_and_reopens_its_chat_card() {
        val args = """{"bank_file":"sep.pdf","ledger_file":"gl.xlsx","date_window_days":3}"""
        val callId = "finance-flow-receipt"
        provider.enqueue(sse("""{"tool_calls":[{"index":0,"id":"$callId","function":{"name":"musaed__reconcile_files","arguments":${JsonPrimitive(args)}}}]}"""))
        provider.enqueue(sse("""{"content":"التسوية خلصت. افتح ملف التسوية من البطاقة."}"""))

        captureEvidence("00-finance-before-first-tap")
        tapDescExact("قائمة الإضافة")
        waitForText("إضافة للمحادثة")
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
        // «السماح للكل» is on by default now, so the reconciliation runs straight away and there is
        // no card to approve. This test waited thirty seconds for a question the app no longer asks
        // and failed on a screen that had already produced the workbook.
        assertTrue("allow-all is the default", Graph.settings.settings.value.allowAllTools)
        awaitTrue(60_000) { Graph.chat.status.value is ChatStatus.Idle &&
            Graph.artifacts.artifacts.value.any { it.conversationId == chatId } }
        assertTrue("a permission question was put in the chat", Graph.chat.approval.value == null)
        assertTrue("The progress panel did not record the reconciliation", Graph.chat.progress.value.steps.isNotEmpty())
        capture("02-reconciliation-progress")
        val approvedAt = android.os.SystemClock.elapsedRealtime()
        awaitTrue(60_000) { Graph.chat.status.value is ChatStatus.Idle &&
            Graph.chat.messages.value.any { it.role == ChatMessage.Role.ASSISTANT && it.content.contains("التسوية خلصت") } }
        val completedAt = android.os.SystemClock.elapsedRealtime()
        val persisted = ArtifactStore(app).artifacts.value.filter { it.conversationId == chatId }
        assertEquals("one saved workbook, not a redundant write", 1, persisted.size)
        val file = persisted.single()
        assertEquals(callId, file.callId)
        assertEquals(xlsx, file.mime)
        assertTrue("named for the ledger and the day: ${file.name}",
            file.name.startsWith("reconciliation-gl-") && file.name.endsWith(".xlsx"))
        val bytes = File(Graph.artifacts.pathOf(file))
        assertTrue(bytes.isFile && bytes.length() == file.sizeBytes && file.sizeBytes > 0)
        // The sheets by name, in order: the three the request asked for, then the contract's four.
        // A positional assertion - "sheet4.xml exists" - passed on a workbook that held seven and
        // said nothing about which sheet was which.
        ZipFile(bytes).use { zip ->
            val workbook = zip.getInputStream(zip.getEntry("xl/workbook.xml")).use { it.readBytes() }
                .toString(Charsets.UTF_8)
            val names = Regex("<sheet name=\"([^\"]+)\"").findAll(workbook)
                .map { it.groupValues[1] }.toList()
            assertEquals(
                // The owner approved an eighth sheet after this test was written: the one that
                // says where every number came from. It comes last, so the seven keep the order a
                // reader of the earlier workbooks expects.
                "the request's three sheets, the contract's four, then the documentation",
                EXPECTED_SHEETS,
                names
            )
        }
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
        android.util.Log.i("MusaedShots", "Finance flow synthetic timings: send-to-workbook=" +
            (approvedAt - sendStarted) + "ms, workbook-to-answer=" + (completedAt - approvedAt) +
            "ms, audited-tool=" + calls.single().durationMs + "ms, workbook=" + file.sizeBytes + " bytes")
        val first = provider.takeRequest(3, TimeUnit.SECONDS)!!.body.readUtf8()
        val second = provider.takeRequest(3, TimeUnit.SECONDS)!!.body.readUtf8()
        assertTrue("Selected Finance skill did not reach the provider", first.contains("Match the two attached files"))
        assertTrue("Receipt name was not sent back to the model", second.contains(file.name))
        assertFalse("A stale instruction survived", second.contains("pass them to write_file as they are"))

        // The card is at the end of a long message; give the list a moment to settle before
        // deciding it is not there. This asserted once and failed on a frame that was still moving.
        var cardShown = false
        awaitTrue(20_000) { cardShown = scrollToExactText(file.name); cardShown }
        assertTrue("File card was not shown", cardShown)
        waitForText("فتح باستخدام")
        capture("03-reconciliation-file-card")

        // The app's own preview of the workbook, opened the way he opens it: from المخرجات, not
        // by tapping the chat card. Tapping the card's own button hands the file to another app,
        // and the next assertion then ran with no Compose hierarchy at all.
        tapDescExact("القائمة")
        waitForText("المخرجات", 10_000)
        tapExact("المخرجات")
        awaitTrue(20_000) { hasText(file.name) }
        // A finger, not a semantic click: the row is what opens the file, and the name inside it
        // is not itself a clickable node, so performClick on the text did nothing and the picture
        // was of the list. UiAutomator taps the point on screen, which is what a person does.
        val row = device.wait(Until.findObject(By.text(file.name)), 10_000)
        assertNotNull("the workbook row was not on the outputs screen", row)
        row!!.click()
        // Photograph whatever the tap produced before judging it: a failed assertion with no
        // picture says only that something is wrong, not what the screen showed. The preview is
        // awaited first, because a fixed four seconds photographed the outputs list whenever the
        // viewer took longer, and the run then failed with a picture of the wrong screen.
        // The viewer lists the sheets in workbook order, and the first one is now the request's
        // «المطابقة». It waited for «التسوية البنكية», which is the fourth sheet and off the bottom
        // of the list on a seven-sheet workbook, so the picture was of a viewer that had opened.
        val previewed = runCatching { awaitTrue(30_000) { hasText("المطابقة") } }.isSuccess
        capture("07-workbook-preview-in-app")
        assertTrue("the workbook did not open in the app's own viewer", previewed)
        capture("07b-workbook-sheets")
        device.pressBack()
        awaitTrue(20_000) { hasText(file.name) }
        scenario.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.runOnIdle { Graph.chat.openChat(chatId) }
        waitForText("التسوية خلصت", 20_000)
        assertTrue("File card was lost on reopening the conversation", scrollToExactText(file.name))
        capture("04-file-card-after-reopen")
        tapExact("فتح باستخدام")
        val receiverPackage = "dev.musaed.app.test"
        val receiver = By.pkg(receiverPackage)
        val reader = By.text("Workbook test reader")
        try {
            // Android may show a chooser or launch its sole matching handler immediately.
            val deadline = android.os.SystemClock.elapsedRealtime() + 15_000
            while (!device.hasObject(receiver) && !device.hasObject(reader) &&
                android.os.SystemClock.elapsedRealtime() < deadline) {
                pollPause(150)
            }
            captureEvidence("05-android-workbook-chooser-or-auto-launch")
            if (!device.hasObject(receiver)) {
                pickerClick(reader, "Workbook test reader", 3_000)
                val once = By.text(Pattern.compile("(?i)just once"))
                if (device.wait(Until.hasObject(once), 1_000)) pickerClick(once, "Just once", 3_000)
            }
            assertTrue("The receiving APK did not read seven worksheets from the granted URI",
                // The count comes from the list above, so adding a sheet cannot leave this
                // assertion behind: the reader is required to have read exactly what was written.
                device.wait(
                    Until.hasObject(
                        By.pkg(receiverPackage).text("Workbook verified: " + EXPECTED_SHEETS.size + " sheets")
                    ),
                    15_000
                )
            )
        } catch (failure: Throwable) {
            captureEvidence("05-workbook-chooser-failure")
            android.util.Log.e("MusaedShots", "Workbook chooser failed: MIME=${file.mime}; foreground=${device.currentPackageName}", failure)
            throw failure
        }
        capture("06-reader-verifies-seven-sheets")
    }
}
