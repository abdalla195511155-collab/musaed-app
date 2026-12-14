package dev.musaed.app

import android.util.Log
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatStatus
import dev.musaed.app.data.Provider
import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The run the owner asked for: two synthetic files in, one journal-entry workbook out.
 *
 * The two files are his own pair, pushed to the device's Downloads before the run rather than
 * packed into this APK: the comparison against Claude is only worth anything on the same input,
 * and a 477 KB chart of accounts carrying a company name does not belong in a repository that is
 * kept. `adb push` them under the names below and the harness reads them off the device.
 *
 * What it proves, when a key is handed to the runner: the app's own tool layer, end to end, with
 * a real model choosing the tools. The log lines name every call the turn made, in order, with its
 * arguments, its duration and whether it failed, so the report can say which route the model took
 * and which one it fell back to. It skips rather than fails when no key is supplied, so an
 * ordinary run of the gate stays green.
 *
 * The finance plugin is imported from github.com the way a person imports it, so the skill body
 * under test is the published one and not a copy in this file.
 */
class JournalEntryLiveTest : AppUiTest() {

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

    // The chat is the start; settings is never visited because the key is seeded directly.
    override val startRoute: String? get() = null

    // The composer and the approval card keep animations Espresso's idle check never sees settle.
    override val manualClock: Boolean get() = true

    override fun onBeforeLaunch() {
        skipOnboarding()
        val key = apiKey ?: return
        seedKey(label = "live", baseUrl = baseUrl, model = model, apiKey = key, provider = Provider.OPENAI)
    }

    private fun artifacts(): List<File> =
        File(app.filesDir, "artifacts").listFiles()?.filter { it.isFile }.orEmpty()

    private fun artifactListing(): String =
        artifacts().joinToString(", ") { "${it.name} ${it.length()} bytes" }

    /** Every call this turn made, in order: the route the model took, in the log. */
    private fun dumpCalls() {
        val calls = Graph.audit.entries.value.sortedBy { it.at }
        step("tool calls in this turn: ${calls.size}")
        calls.forEachIndexed { index, call ->
            step(
                "call ${index + 1}: ${call.tool} ${call.durationMs}ms error=${call.isError}" +
                    " decision=${call.decision} args=${call.argumentsJson.take(160)}" +
                    " result=${call.result.take(160)}"
            )
        }
    }

    /** The steps the panel ended with, including any that never reported. */
    private fun dumpSteps() {
        val progress = Graph.chat.progress.value
        step("panel: ${progress.steps.size} steps, failed=${progress.failed}, empty=${progress.empty}, unreported=${progress.unreported}")
        progress.steps.forEachIndexed { index, s ->
            step("step ${index + 1}: ${s.title} status=${s.status} failure=${s.failure} detail=${s.detail.take(120)}")
        }
        step("settled line: ${progress.summary}")
    }

    private fun exportArtifacts() {
        val target = File(app.filesDir, "exports").apply { mkdirs() }
        artifacts().forEach { file ->
            runCatching { file.copyTo(File(target, file.name), overwrite = true) }
        }
    }

    /** A step in the run, in logcat and in a file the workflow pulls with the workbook. */
    private fun step(name: String) {
        Log.i("MusaedJournal", "step: $name")
        println("MUSAED_STEP $name")
        runCatching {
            File(File(app.filesDir, "exports").apply { mkdirs() }, "journal-steps.log").appendText(
                java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()) +
                    "  " + name + "\n"
            )
        }
    }

    /** The import screen, reached the way a person reaches it: the drawer, then the row. */
    private fun openImportScreen() {
        val hint = "الصق لينك ريبو GitHub"
        for (attempt in 1..3) {
            if (hasText(hint)) return
            step("import screen: attempt $attempt")
            if (hasText("تسجيل الخروج") || hasText("بحث في المحادثات")) {
                back()
                if (manualClock) compose.mainClock.advanceTimeBy(600)
                compose.waitForIdle()
            }
            openDrawer()
            if (manualClock) compose.mainClock.advanceTimeBy(600)
            compose.waitForIdle()
            tapLast("استيراد من GitHub")
            if (manualClock) compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            val up = runCatching { awaitTrue(20_000) { hasText(hint) } }.isSuccess
            step("import screen attempt $attempt up=$up")
            if (up) return
        }
        throw AssertionError("the import screen never came up; on screen: " + screenText())
    }

    private fun clickOnDevice(label: String): Boolean {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.findObject(By.text(label))?.let { node ->
            node.click()
            return true
        }
        repeat(4) {
            val list = device.findObject(By.scrollable(true)) ?: return false
            list.scroll(Direction.DOWN, 0.9f)
            device.wait(Until.findObject(By.text(label)), 1_500)?.let { node ->
                node.click()
                return true
            }
        }
        return false
    }

    @Test
    fun journal_entry_prep_writes_a_workbook_from_the_two_attached_files() {
        assumeTrue("no musaedApiKey handed to the runner", apiKey != null)
        step("key seeded for $baseUrl model=$model")

        // 1. The finance plugin, imported over the real network, the way a person imports it.
        openImportScreen()
        awaitTrue(15_000) { fieldCount() > 0 }
        typeIntoField(0, "https://github.com/anthropics/knowledge-work-plugins/tree/main/finance")
        var scanned = false
        for (attempt in 1..2) {
            step("scan the repository: attempt $attempt")
            tap("افحص")
            scanned = runCatching { awaitTrue(120_000) { hasText("تثبيت") } }.isSuccess
            step("scan attempt $attempt finished=$scanned")
            if (scanned) break
        }
        assertTrue("the scan did not reach the review screen; the app says: " + hasText("GitHub رفض الطلب"), scanned)
        scrollToExactText("تثبيت")
        if (manualClock) compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onAllNodesWithText("تثبيت", substring = false).onFirst().performClick()
        val installed = runCatching {
            awaitTrue(45_000) { Graph.extensions.records.value.any { it.name == "finance" } }
        }.isSuccess
        assertTrue("the finance plugin did not install", installed)
        step("installed: ${Graph.extensions.records.value.joinToString(",") { it.name }}")

        // 2. Back on the chat, with the two synthetic files attached. The import screen is a full
        //    screen with its own back arrow, and one back press has been enough to leave the app
        //    on other runs, so the way back is a loop that checks the composer is really there.
        var onComposer = false
        for (attempt in 1..3) {
            if (hasText("اختار مهارة")) { onComposer = true; break }
            if (hasDesc("رجوع")) tapDesc("رجوع") else back()
            if (manualClock) compose.mainClock.advanceTimeBy(600)
            compose.waitForIdle()
            if (hasText("اختار مهارة")) { onComposer = true; break }
            openDrawer()
            if (manualClock) compose.mainClock.advanceTimeBy(600)
            compose.waitForIdle()
            tapLast("محادثة جديدة")
            if (manualClock) compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            onComposer = runCatching { awaitTrue(20_000) { hasText("اختار مهارة") } }.isSuccess
            step("back on the composer: attempt $attempt up=$onComposer")
            if (onComposer) break
        }
        assertTrue("the composer never came back; on screen: " + screenText(), onComposer)
        step("attach the statement and the chart of accounts")
        // The names the run pushes to /sdcard/Download; nothing here is in the APK.
        attachFromDevice("expense-statement.xlsx", 1)
        attachFromDevice("chart-of-accounts.pdf", 2)

        // 3. The skill by its own token, then the request in the words the owner would use.
        typeIntoField(
            0,
            "/journal-entry-prep اصنع قيد اليومية من كشف المصروفات ودليل الحسابات المرفقين، " +
                "كملف إكسل بنفس التنسيق والورقات والألوان"
        )
        awaitTrue(20_000) { hasDesc("شيل المهارة") }
        Graph.audit.clear()
        step("tool log cleared before the turn")
        val sentAt = System.currentTimeMillis()
        tapDesc("إرسال")

        // 4. The turn, waited for by watching the app stop streaming rather than by sleeping, and
        //    answering the approval card the way a person does, once per card.
        val waitingFrom = System.currentTimeMillis()
        var lastNote = waitingFrom
        var approvals = 0
        var runningShot = false
        val answered = runCatching {
            awaitTrue(1_200_000) {
                if (hasText(ALLOW_ONCE) && approvals < 40) {
                    approvals++
                    val clicked = runCatching { clickOnDevice(ALLOW_ONCE) }.getOrDefault(false)
                    if (clicked) {
                        step("approving the tool call: #$approvals by tapping the card")
                    } else {
                        Graph.chat.resolveApproval(allow = true)
                        step("approving the tool call: #$approvals through the app, not the device")
                    }
                }
                val messages = Graph.chat.messages.value
                val done = messages.isNotEmpty() && messages.none { it.streaming } &&
                    Graph.chat.status.value is ChatStatus.Idle
                val now = System.currentTimeMillis()
                // One picture of the panel while the turn is still working: the owner asked to see
                // it behaving, and a settled panel cannot show the collapse, the running row or
                // the approval card that a live turn has on screen.
                if (!done && !runningShot && now - waitingFrom > 20_000) {
                    runningShot = true
                    shoot("journal-panel-running")
                    step("panel captured while running: " + (Graph.chat.progress.value.runningStep?.title ?: "no running row"))
                }
                if (!done && now - lastNote > 15_000) {
                    lastNote = now
                    val progress = Graph.chat.progress.value
                    step(
                        "waiting: ${(now - waitingFrom) / 1000}s, messages=${messages.size}" +
                            ", streaming=${messages.count { it.streaming }}" +
                            ", status=${Graph.chat.status.value::class.simpleName}" +
                            ", rounds=${progress.rounds}, tools=${progress.toolCalls}" +
                            ", running=" + (progress.runningStep?.let {
                                it.title + " (" + ((now - it.startedAt) / 1000) + "s)"
                            } ?: "none")
                    )
                }
                done
            }
        }.isSuccess
        if (!answered) {
            shoot("journal-no-answer")
            dumpCalls()
            dumpSteps()
            val state = "messages=${Graph.chat.messages.value.size}" +
                ", status=${Graph.chat.status.value::class.simpleName}" +
                ", approvals=$approvals, cardWaiting=${hasText(ALLOW_ONCE)}"
            step("no answer: $state")
            throw AssertionError("the turn never finished: $state")
        }

        val answer = Graph.chat.messages.value.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }
        assertNotNull("the model has to answer", answer)
        step("answer: ${answer?.content?.take(500)}")
        dumpCalls()
        dumpSteps()

        // 5. A file, not only a sentence. This is the whole point of the run.
        val wrote = runCatching { awaitTrue(180_000) { artifacts().isNotEmpty() } }.isSuccess
        if (!wrote) {
            shoot("journal-no-artifact")
            throw AssertionError(
                "the turn answered but wrote no file. artifacts=[${artifactListing()}]" +
                    " answer=${answer?.content?.take(400)}"
            )
        }
        step("artifact written after ${(System.currentTimeMillis() - sentAt) / 1000}s: ${artifactListing()}")

        // 6. The screen, and the file itself, out where the workflow can pull them.
        shoot("journal-entry-answer")
        exportArtifacts()
    }

    private companion object {
        const val ALLOW_ONCE = "السماح مرة"
    }
}
