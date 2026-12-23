package dev.musaed.app

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatStatus
import dev.musaed.app.data.python.CodeRequest
import dev.musaed.app.data.python.PythonRuntime
import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The live proof: a real key typed on the real add-key screen, the finance plugin imported from
 * github.com over the real network, a workbook attached from the device's Downloads, one turn
 * sent, and the streamed answer waited for by watching the app's own state.
 *
 * It skips, not fails, when no key is handed to the runner, so an ordinary run of the gate stays
 * green: the workflow maps a repository secret to the `musaedApiKey` runner argument.
 *
 * The skill is invoked by typing its `/reconciliation` token, which is the app's own documented
 * way to call a skill from the keyboard: the composer shows "المهارة في الرسالة: reconciliation"
 * and the send path loads that plugin's SKILL.md from the installed copy. The picker screens are
 * covered by ComposerAddOnsFlowTest and ComposerScreensTest.
 */
class LiveReconciliationTest : AppUiTest() {

    private val apiKey: String? by lazy {
        InstrumentationRegistry.getArguments().getString("musaedApiKey")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private val arg = { name: String, fallback: String ->
        InstrumentationRegistry.getArguments().getString(name)?.trim()
            ?.takeIf { it.isNotEmpty() } ?: fallback
    }

    /** The endpoint and model the supplied key belongs to; the workflow can override both. */
    private val baseUrl: String get() = arg("musaedBaseUrl", "https://integrate.api.nvidia.com/v1")
    private val model: String get() = arg("musaedModel", "nvidia/nemotron-3.5-lightning-30b-a3b")

    // The chat is the real start; settings is reached the way a person reaches it, through the
    // drawer and the account row, so back from settings returns to the chat instead of closing
    // the app (starting on settings made back() kill the activity).
    override val startRoute: String? get() = null

    // The composer, the import screen and the picker all keep animations that Espresso's idle
    // check never sees settle on this emulator, so the clock is the test's.
    override val manualClock: Boolean get() = true

    override fun onBeforeLaunch() {
        skipOnboarding()
        // The GitHub token is CI plumbing, not the flow being proven: it exists so the scan is not
        // rate limited on a shared runner IP. Scrolling the settings screen to its field blocks the
        // main thread on this emulator, so it is put in the store before the app starts. The API
        // key still goes in through the real add-key screen, which is the screen being proven.
        val githubToken = InstrumentationRegistry.getArguments().getString("musaedGithubToken")
            ?.trim().orEmpty()
        if (githubToken.isNotEmpty()) {
            Graph.settings.update { it.copy(githubToken = githubToken) }
        }
    }

    @Test
    fun aLiveTurnThroughTheImportedFinancePlugin() {
        assumeTrue("no musaedApiKey was passed to the runner", apiKey != null)
        val key = apiKey!!

        // 1. The real add-key screen, typed into like a person would.
        step("open settings")
        openSettings()

        tapDesc("ضيف مفتاح")
        waitForText("مفتاح API")
        // By label, not by index: the dialog gained a model picker, the indexes below it moved,
        // and this run typed the model into the API-key field and the key into a field that does
        // not exist, so the store held a key the runner never gave it. KeysTest learned the same
        // lesson first and says so in its own comment.
        typeIntoLabelledField("الاسم", "مفتاح التجربة")
        typeIntoLabelledField("الرابط الأساسي", baseUrl)
        typeIntoLabelledField("مفتاح API", key)
        // The model comes from the app's own list, through the route a person takes: the row is a
        // picker, and its sheet offers "not in the list? type it" for exactly this case.
        tapDesc("اختَر الموديل")
        // The row is already on screen, so waiting for its own description waits for nothing and
        // passes on the screen from before the tap. The sheet's own row is what says it opened.
        awaitTrue(20_000) { hasText("مش في القائمة؟ اكتبه") }
        tap("مش في القائمة؟ اكتبه")
        typeIntoLabelledField("الموديل", model)
        // And the sheet has to be gone before the dialog's button is tapped: a tap on a sheet that
        // is still closing left the dialog open, the save taken, and every step after it running
        // against a Settings screen that never changed.
        awaitTrue(20_000) { !hasText("مش في القائمة؟ اكتبه") }
        tap("حفظ")
        awaitTrue(30_000) { Graph.settings.settings.value.enabledKeys.any { it.apiKey == key } }
        step("key saved")

        // The save closes the dialog. Back with it still up closes the dialog instead of leaving
        // settings, and every step after that then looks for the drawer on the wrong screen, so
        // the state is waited for and named rather than assumed: a dialog that never closes is
        // the screen the failure should point at.
        // The dialog's own title is what says it closed. "no dialog is open" was satisfied by a
        // screen where the model sheet had closed and the key dialog had not, and the run then
        // walked on through Settings believing it had left.
        awaitTrue(30_000) { !hasText("ضيف مفتاح API") }
        step("key dialog closed")


        // 2. The finance plugin, imported from github.com over the real network.
        // Settings is a full screen with a back arrow, not the drawer: back to the chat first.
        // Only from settings, though. A back press on the chat screen leaves the app, and the run
        // then waits on an empty screen with no text at all - which is how it failed: zero
        // characters on screen right after the key was saved, and nothing naming why.
        if (hasText("المفاتيح والموديل")) {
            // The screen's own back arrow, not a system back press: a system back here left the
            // activity and the run then waited on nothing at all, with no text to quote.
            tapDesc("رجوع")
            awaitTrue(15_000) { !hasText("المفاتيح والموديل") }
            step("left settings")
        } else {
            step("already off settings, no back press")
        }
        step("import screen")
        openImportScreen()
        awaitTrue(15_000) { fieldCount() > 0 }
        typeIntoField(0, "https://github.com/anthropics/knowledge-work-plugins/tree/main/finance")
        // The scan reaches github.com from a shared runner, so it can be slow, refused, or hang
        // with nothing on screen: one run sat here for two minutes with no review screen and no
        // refusal, which is a lost request rather than an answer. Ask again once before giving up.
        var scanned = false
        for (attempt in 1..2) {
            step("scan the repository: attempt $attempt")
            tap("افحص")
            scanned = runCatching {
                awaitTrue(120_000) { hasText("تثبيت") || hasText("GitHub رفض الطلب") }
            }.isSuccess
            step(
                "scan attempt $attempt finished=" + scanned +
                    ", refused=" + hasText("GitHub رفض الطلب")
            )
            if (scanned) break
        }
        if (!(scanned && hasText("تثبيت"))) {
            // The app's own words and a picture, not "nothing": the scan's failure is rendered on
            // the screen, and the earlier message only looked for two strings and called the rest
            // nothing. A red that carries its evidence is worth three greens.
            shoot("import-scan-failed")
            val onScreen = screenText()
            // The runner's network is not the app's import. A resolution failure is reported as
            // one, so a red is attributed to the emulator rather than to the plugin path.
            val network = listOf("Network error", "Failed to connect", "Unable to resolve host")
                .any { onScreen.contains(it) }
            throw AssertionError(
                (if (network) "the emulator could not resolve github.com, so this is the runner's network, not the import: "
                else "the scan did not reach the review screen in two attempts; the app says: ") +
                    onScreen.take(600)
            )
        }
        step("review screen is up")
        // The install button sits at the end of the review list, under the skills, the connectors
        // and the permissions: scroll it into view and tap the button itself, not the first node
        // that happens to contain the word.
        // scrollToText matches substrings, and "تثبيت" is inside the section title
        // "الفحص قبل التثبيت", so it returns without scrolling and the button at the end of the
        // list is never composed. Scroll to the exact label instead.
        scrollToExactText("تثبيت")
        // The button is reached by a programmatic scroll, so the frame that re-places the list has
        // to happen before the touch: on a run that clicked straight after the scroll, the tap
        // landed on nothing - the button was still on screen afterwards, no install error was
        // shown, and no record existed. The clock is hand-driven in this test, so that frame does
        // not happen on its own.
        if (manualClock) compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onAllNodesWithText("تثبيت", substring = false).onFirst().performClick()
        step("install tapped")

        var via = "touch"
        var landed = runCatching {
            awaitTrue(45_000) { Graph.extensions.records.value.any { it.name == "finance" } }
        }.isSuccess
        if (!landed) {
            // Second attempt through the button's own click action, which needs no hit testing.
            // Whichever path works is named in the step line, so the next run says which it was.
            via = "semantics"
            compose.onAllNodesWithText("تثبيت", substring = false).onFirst()
                .performSemanticsAction(SemanticsActions.OnClick) { it() }
            landed = runCatching {
                awaitTrue(45_000) { Graph.extensions.records.value.any { it.name == "finance" } }
            }.isSuccess
        }
        if (!landed) {
            compose.onRoot().printToLog("InstallScreen")
            shoot("install-did-not-land")
            val names = Graph.extensions.records.value.joinToString(",") { it.name }
            throw AssertionError(
                "the install did not land, neither by touch nor by the button's own click action." +
                    " records=[" + names + "]" +
                    "; the screen shows an install error: " + hasText("التثبيت فشل") +
                    "; the install button is still there: " + hasExactText("تثبيت")
            )
        }
        step("installed via $via: ${Graph.extensions.records.value.joinToString(",") { it.name }}")
        step("installed: ${Graph.extensions.records.value.joinToString(",") { it.name }}")

        // 3. Back to the chat with the workbook attached from Downloads, and the skill named.
        // The import screen is a full screen with its own back arrow, not the drawer: leave it the
        // same way settings is left, or the drawer tap has no hamburger to find. A single back
        // press here has now failed twice on a screen that stayed put, so the leg is a loop that
        // checks the composer is actually there and says what was on screen when it was not.
        goToNewChat()
        // Three real files: the general ledger workbook and both statements. Each is picked from
        // the device's Downloads through the system picker, one at a time, because the picker's
        // multi-select needs a long press and this path is the same one a person takes.
        step("attach the three files")
        // The composer is the thing that says the chat is in front: the drawer and the sheets keep
        // their own text composed, so a check for any other screen's text passes on the wrong one.
        awaitTrue(20_000) { hasText("إيه اللي في دماغك") || hasText("اسأل أي حاجة") }
        val artifactsBefore = artifactCount()
        attachFromDownloads("gl.xlsx", 1)
        attachFromDownloads("sep.pdf", 2)
        attachFromDownloads("aug.pdf", 3)
        // Before the turn: can the shipped interpreter read a statement at all? A live run once
        // ended with the model saying the statements were scans with no text layer, which was not
        // true of the fixture and not something the log could settle. This asks the phone directly.
        step("python can read the statement: " + pythonReadCheck())
        // And can the app's own reader read it, on this device, from the same bytes the picker
        // hands it? The turn's reconcile_files said "no page objects and no text streams" while the
        // JVM test reads the identical bytes as 63 pages, so the difference is the device, not the
        // file. Asking here makes that a fact in the log instead of a suspicion.
        val readerProbe = kotlinReadCheck()
        step("app reader on the statement: " + readerProbe)
        // Fail here, with the numbers in the message, rather than letting the turn discover it:
        // the assertion message is printed from the JUnit XML into the job log, so this is the one
        // place a device-only fact is guaranteed to be readable afterwards.
        assertTrue("the app's own reader could not read the staged statement: $readerProbe", readerProbe.contains("pages=63") && readerProbe.contains("usable=true"))

        typeIntoField(0, "/reconciliation طابق دفتر الأستاذ مع كشف حساب سبتمبر والكشفين المرفقين")
        waitForText("المهارة في الرسالة: reconciliation", 20_000)
        // The comparison against Claude's run is per turn, and the emulator keeps files between
        // runs, so the tool log starts empty: every call counted from here belongs to this turn.
        Graph.audit.clear()
        step("tool log cleared before the turn")
        step("send the turn")
        val sentAt = System.currentTimeMillis()
        tapDesc("إرسال")

        // 4. The answer, waited for by watching the app stop streaming. Not a sleep. A turn that
        //    reads a sixty page statement with the Python runtime makes several round trips, so the
        //    ceiling is generous, and the wait says what the app is doing every fifteen seconds: a
        //    turn that is still working and a turn that died look identical from outside.
        val waitingFrom = System.currentTimeMillis()
        var lastNote = waitingFrom
        var approvals = 0
        val answered = runCatching {
            awaitTrue(1_200_000) {
                // Code execution asks before it runs: the turn stops and draws a card with
                // allow-once on it, and nothing happens until a person taps it. Two runs waited
                // out ten minutes here with one run_python call open and no answer, because the
                // test never answered the card. Allow once, per card, never always: a test grants
                // the call it is watching, not a standing permission.
                //
                // Sixty, not thirty. A reconciliation that reads a sixty page statement makes
                // forty-odd calls, and a cap of thirty stopped answering at a card the turn was
                // really waiting on: the run sat on the thirtieth tap for the rest of the ten
                // minutes, and the failure looked like a stuck turn rather than a spent budget.
                if (hasText(ALLOW_ONCE) && approvals < 60) {
                    approvals++
                    // Clicked through the accessibility tree, not through Compose. A Compose click
                    // waits for the app to be idle, and a turn that is streaming or running a tool
                    // is never idle: one of those waits sat inside this condition for fourteen
                    // minutes and the whole loop evaluated once. UiAutomator asks the device and
                    // taps, and the card scrolls itself into view since the list fix.
                    val clicked = runCatching { clickOnDevice(ALLOW_ONCE) }.getOrDefault(false)
                    if (clicked) {
                        step("approving the tool call: #$approvals by tapping the card")
                    } else {
                        // The card is in the conversation but not in the accessibility tree on this
                        // emulator, so the device has no button to tap. The answer goes through the
                        // same call the button makes, once, for the card being watched: the tap
                        // itself is ApprovalCardTest's job, and the whole turn is this test's. A
                        // test that cannot answer the card proves nothing about the turn behind it.
                        Graph.chat.resolveApproval(allow = true)
                        step("approving the tool call: #$approvals through the app, not the device")
                    }
                }
                val messages = Graph.chat.messages.value
                val done = messages.isNotEmpty() && messages.none { it.streaming } &&
                    Graph.chat.status.value is ChatStatus.Idle
                val now = System.currentTimeMillis()
                if (!done && now - lastNote > 15_000) {
                    lastNote = now
                    // The running step is the tool the turn is inside, by name: "still working"
                    // and "inside run_python for four minutes" are different facts, and only the
                    // second one says where to look.
                    val progress = Graph.chat.progress.value
                    step(
                        "waiting for the answer: ${(now - waitingFrom) / 1000}s" +
                            ", messages=${messages.size}" +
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
            val messages = Graph.chat.messages.value
            val state = "messages=${messages.size}" +
                ", streaming=${messages.count { it.streaming }}" +
                ", status=${Graph.chat.status.value::class.simpleName}" +
                ", approvals=$approvals" +
                ", cardWaiting=" + hasText(ALLOW_ONCE) +
                ", last=${messages.lastOrNull()?.role}:${messages.lastOrNull()?.content?.take(120)}"
            dumpSteps()
            step("no answer: $state")
            shoot("no-answer")
            throw AssertionError("the turn never finished: $state")
        }
        val answer = Graph.chat.messages.value.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }
        assertNotNull("the model has to answer", answer)
        assertTrue(
            "the answer must have text, got: ${answer?.content?.take(80)}",
            (answer?.content ?: "").isNotBlank()
        )

        // 5. The turn has to leave a written artifact behind, not only an answer in the chat.
        step("waiting for the written artifact")
        val wrote = runCatching {
            awaitTrue(180_000) { artifactCount() > artifactsBefore }
        }.isSuccess
        if (!wrote) {
            // An answer with no file is a different failure from a turn that never finished, and
            // only the answer says which: it is what the model told him instead of writing the
            // workbook. The picture comes first so it is in the artifact even though this throws.
            shoot("no-artifact")
            dumpTurn()
            dumpSteps()
            val last = Graph.chat.messages.value.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }
            val said = last?.content.orEmpty()
            step("no artifact: artifacts=[${artifactListing()}] answer=${said.take(700)}")
            throw AssertionError(
                "the turn answered but wrote no file. artifacts=[${artifactListing()}]" +
                    " answer=${said.take(400)}"
            )
        }
        // The three numbers the report needs, from the app itself: how long the turn took from
        // the send to the file existing, and what the file is called and how big it is.
        val took = (System.currentTimeMillis() - sentAt) / 1000
        step("artifact written after ${took}s: ${artifactListing()}")
        dumpSteps()

        // No pictures here. One test does the reconciliation and the workbook, another takes the
        // screenshots: bundling them cost two runs and produced no workbook, and the split is the
        // arrangement already proven for the add-on shots.

        // 6. A device screenshot of the answer, saved where the workflow pulls from.
        shoot("live-reconciliation-answer")

        // 6. Whatever the turn wrote as an artifact, copied out so it can be pulled with adb.
        exportArtifacts()
    }

    /**
     * Taps a label through the accessibility tree. No Compose synchronization, so a busy app does
     * not make the tap wait: if the label is not on screen, one swipe up the message list and a
     * second look, then give up and say so.
     */
    private fun clickOnDevice(label: String): Boolean {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.findObject(By.text(label))?.let { node ->
            node.click()
            return true
        }
        // Not in the accessibility tree, which on this device means not on screen: Compose still
        // reports the text because the node is composed in the list's buffer. Scroll the list
        // itself, rather than swiping at a guessed coordinate, and look again after each scroll.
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

    /**
     * Runs one script through the app's own interpreter, on a copy of the statement, and returns
     * what it printed in one line. Not through run_python: this is about the interpreter and the
     * libraries, not about the turn.
     */

    /**
     * The app's own PDF reader, on the device, over the fixture the picker stages.
     *
     * The unit test reads this file as 63 pages and tens of thousands of characters. If the device
     * says something else, the reader behaves differently under Android and that is the bug to
     * chase; if it says the same, then what reconcile_files was handed was not these bytes.
     */
    private fun kotlinReadCheck(): String {
        val bytes = runCatching {
            InstrumentationRegistry.getInstrumentation().context.assets
                .open("statement-september-2026.pdf").use { it.readBytes() }
        }.getOrElse { return "could not read the asset: ${it.message}" }
        val sha = java.security.MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it) }
        val result = runCatching {
            dev.musaed.app.data.extract.TextExtraction.extract(bytes, "pdf", "sep.pdf")
        }.getOrElse { return "the reader threw: ${it::class.java.simpleName}: ${it.message}" }
        return "bytes=${bytes.size} sha256=${sha.take(16)} pages=${result.pageCount} " +
            "chars=${result.text.length} usable=${result.isUsable} reason=${result.reason}"
    }

    private fun pythonReadCheck(): String {
        val copy = File(app.cacheDir, "check-statement.pdf")
        runCatching {
            InstrumentationRegistry.getInstrumentation().context.assets
                .open("statement-september-2026.pdf").use { input ->
                    copy.outputStream().use { output -> input.copyTo(output) }
                }
        }
        val outcome = PythonRuntime(app).run(
            CodeRequest(
                code = "import pdfplumber\n" +
                    "with pdfplumber.open(r'${copy.absolutePath}') as pdf:\n" +
                    "    print('pages', len(pdf.pages))\n" +
                    "    print('chars', len(pdf.pages[1].extract_text() or ''))\n",
                workDir = app.cacheDir.absolutePath,
                timeoutMs = 120_000,
                maxOutputChars = 4_000,
                allowNetwork = false
            )
        )
        return (outcome.stdout + outcome.stderr + outcome.failure)
            .trim().replace("\n", " | ").take(400)
    }

    /** Every message of the turn, tool results included, where the workflow can pull it. */
    /**
     * The turn's own record of what it did, one line per tool call in the order it ran.
     *
     * The comparison against Claude's run has to be made from this, not from memory: every call
     * with its name, its arguments, whether it errored and how long it took. The audit store keeps
     * the newest 500 calls in filesDir, and this writes the same list as JSONL next to the artifact
     * so the pull gets it either way.
     */
    private fun dumpSteps() {
        runCatching {
            val calls = Graph.audit.entries.value.sortedBy { it.at }
            val target = File(app.filesDir, "exports").apply { mkdirs() }
            File(target, "live-steps.jsonl").writeText(
                calls.joinToString("\n") { e ->
                    """{"at":${e.at},"tool":"${e.tool}","connector":"${e.connector}","ms":${e.durationMs},"error":${e.isError},"decision":"${e.decision}","args":${quote(e.argumentsJson)},"result":${quote(e.result)}}"""
                }
            )
            step("tool calls in this turn: ${calls.size}")
            calls.forEachIndexed { i, e ->
                step("call ${i + 1}: ${e.tool} ${e.durationMs}ms error=${e.isError} decision=${e.decision} args=${e.argumentsJson.take(120)}")
            }
        }
    }

    /** A JSON string literal, so a tool's own arguments cannot break the line format. */
    private fun quote(raw: String): String {
        val b = StringBuilder("\"")
        raw.forEach { c ->
            when (c) {
                '"' -> b.append("\\\"")
                '\\' -> b.append("\\\\")
                '\n' -> b.append("\\n")
                '\r' -> b.append("\\r")
                '\t' -> b.append("\\t")
                else -> if (c < ' ') b.append(" ") else b.append(c)
            }
        }
        return b.append('"').toString()
    }

    private fun dumpTurn() {
        runCatching {
            val target = File(app.filesDir, "exports").apply { mkdirs() }
            File(target, "turn.txt").writeText(
                Graph.chat.messages.value.joinToString("\n\n") { "${it.role}: ${it.content}" }
            )
        }
    }

    /** The system file picker is a different app: only the device UI can reach it. */
    // Also on stdout: logcat is not in the job log, so a run that died at a step named only
    // there left the log with no way to say where it stopped.

    /**
     * Get to the import screen from whatever is on it.
     *
     * This screen is reached from a drawer whose row is the same words as the screen's own title,
     * and the app keeps whatever was open last: a run arrived here with the drawer and the account
     * sheet both up, tapped the row, and stayed exactly where it was while the test waited for the
     * import screen and then blamed it. So each attempt closes whatever is on top, opens the drawer
     * again, taps the row, advances the clock so the navigation actually renders, and waits. The
     * screen is quoted if all three attempts fail, because "text never appeared" alone cost several
     * runs that would have been one.
     */

    /**
     * Get to an empty chat from wherever the app is.
     *
     * The import screen keeps itself after an install, and a single back press has left the run on
     * it twice: the drawer then opens over the import screen and the row that would start a chat
     * does nothing, and the failure reads as "the chat never appeared" when the app was simply
     * still two screens away. Each attempt leaves the screen with its own back arrow when it has
     * one, then opens the drawer and asks for a new chat, and the composer is what decides.
     */
    private fun goToNewChat() {
        val hint = "إيه اللي في دماغك"
        for (attempt in 1..3) {
            if (hasText(hint)) return
            step("new chat: attempt $attempt")
            if (hasDesc("رجوع")) {
                tapDesc("رجوع")
            } else {
                back()
            }
            if (manualClock) compose.mainClock.advanceTimeBy(600)
            compose.waitForIdle()
            if (hasText(hint)) return
            if (!hasText("محادثة جديدة")) {
                openDrawer()
                if (manualClock) compose.mainClock.advanceTimeBy(600)
                compose.waitForIdle()
            }
            tapLast("محادثة جديدة")
            if (manualClock) compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            val up = runCatching { awaitTrue(20_000) { hasText(hint) } }.isSuccess
            step("new chat attempt $attempt up=$up")
            if (up) return
        }
        throw AssertionError("the chat composer never came up; on screen: " + screenText())
    }

    private fun openImportScreen() {
        val hint = "الصق لينك ريبو GitHub"
        for (attempt in 1..3) {
            if (hasText(hint)) return
            step("import screen: attempt $attempt")
            // The account sheet and the open drawer both sit over the row that is wanted.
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

    private fun step(name: String) {
        Log.i("MusaedLive", "step: $name")
        println("MUSAED_STEP $name")
        // Logcat is not in the job log and the instrumentation's stdout is not either, so a run
        // that died at a step named only there left nothing to read. This file is pulled with the
        // workbook and the pictures.
        runCatching {
            File(File(app.filesDir, "exports").apply { mkdirs() }, "live-steps.log").appendText(
                java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                    .format(java.util.Date()) + " " + name + "\n"
            )
        }
    }

    private companion object {
        /** The approval card's allow-once button: the turn does not run code until it is tapped. */
        const val ALLOW_ONCE = "السماح مرة"
    }

    private fun artifactCount(): Int = File(app.filesDir, "artifacts").listFiles()?.count { it.isFile } ?: 0

    /** Name and byte size of every artifact the turn wrote, so the report can quote them. */
    private fun artifactListing(): String =
        File(app.filesDir, "artifacts").listFiles()?.filter { it.isFile }
            ?.joinToString(", ") { "${it.name} ${it.length()} bytes" }.orEmpty()

    private fun artifactNames(): String =
        File(app.filesDir, "artifacts").listFiles()?.filter { it.isFile }?.joinToString(",") { it.name }.orEmpty()

    /** One attachment, picked from Downloads, waiting until the composer shows the chip. */
    private fun attachFromDownloads(name: String, expected: Int) {
        step("attach: $name")
        // Exact: a chip already in the composer carries "شيل المرفق", which contains "مرفق", and
        // substring matching tapped that instead of the attach button.
        tapDescExact("مرفق")
        pickFromDownloads(name)
        // The picker hands the file back to the app, and until the app is in front again there is
        // no Compose hierarchy to read: the wait throws «No compose hierarchies found» instead of
        // reporting that the app never came back. On 25a1012 that is exactly how this failed - the
        // picker closed, the app was not in front twenty seconds later, and the failure carried no
        // picture and no screen text. This is that blind spot closed.
        val landed = runCatching { awaitTrue(45_000) { attachedCount() >= expected } }
        if (landed.isFailure) {
            captureScreen("attach-failed-$name")
            throw AssertionError(
                "the picker closed but $name did not reach the composer: " +
                    (landed.exceptionOrNull()?.message ?: "no reason given") +
                    "; on screen: " + screenText().take(400)
            )
        }
    }

    private fun attachedCount(): Int =
        compose.onAllNodesWithContentDescription("شيل المرفق", substring = true).fetchSemanticsNodes().size

    private fun pickFromDownloads(name: String) {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        // The picker's rows are one line and this emulator's screen is 320 px wide, so a long file
        // name is truncated with an ellipsis: "statement-september-2026.pdf" never appears in full
        // and matching the whole name is why the second attachment was never offered. Match a
        // prefix that still tells the two statements apart.
        val probe = name.take(14)
        // Say plainly whether the picker even opened: the attach tap going to the wrong node used
        // to show up only as a 20 s wait for a file in a window that never appeared.
        val opened = device.wait(Until.hasObject(By.pkg("com.android.documentsui")), 15_000)
        step("picker: open = $opened")
        // A picker that never opened used to be a log line and then twenty seconds of swiping on
        // whatever screen was really there. It is an assertion, and it names the attach tap.
        if (!opened) {
            captureScreen("picker-did-not-open")
            throw AssertionError("the attach tap did not open the system picker; on screen: " + screenText().take(400))
        }
        // A picture the moment the picker is up, before anything drives it: a screen that changes
        // under the test is the whole question, and one failure frame cannot show the flip.
        captureScreen("picker-open-$name")
        // The picker opens on Recents, and a file pushed to the device is not in Recents at all.
        // Downloads is where these files are, and it is opened once - never a second time after
        // the folder is already listing files, which is the round trip that left the picker back
        // on Recent with «No items» on 4a9b4f4.
        openDownloadsRoot(device, name)
        // Downloads holds every finance fixture too, and the grid shows four tiles at a time: the
        // statements and gl.xlsx sit below the fold, where a text wait can never see them. The
        // tile is found by scrolling the grid until it is on screen, and the scroll taps it.
        val rowsBefore = pickerRows()
        step("picker rows: $rowsBefore")
        captureScreen("picker-before-scroll-$name")
        runCatching { pickerScrollTo(probe, 25_000) }.onFailure { missing ->
            captureScreen("picker-missing-$probe")
            // The rows the picker was actually showing, not a guess about why it did not show the
            // file: the file is on the device - the run's own staging log lists it - so the answer
            // is in this list.
            throw AssertionError("${missing.message} (attaching $name); the picker was showing: ${pickerRows()}")
        }
        // The picker is another app: wait until the app is in front again before touching
        // Compose again, or the next query lands while a different window has focus.
        val back = device.wait(Until.hasObject(By.pkg("dev.musaed.app")), 20_000)
        step("picker: closed, app in front = $back")
    }

    /**
     * Puts the system picker on Downloads, once, and only when the file is not already on screen.
     *
     * The picker opens on Recent, and a file pushed by adb is not in Recents at all, so the roots
     * drawer is opened and Downloads chosen. It is never re-navigated: on 4a9b4f4 the folder was
     * already listing files, the old code drove the drawer a second time anyway, and the run's own
     * pictures show the picker back on «Recent | No items» 41 s later.
     */
    private fun openDownloadsRoot(device: UiDevice, name: String) {
        // The exact name, and nothing beside it: the old probe accepted gl.xlsx or aug.pdf, so
        // «listed = true» passed on a screen that did not hold the file being attached, and the
        // four pictures from 4a9b4f4 show aug.pdf and the bench books with gl.xlsx nowhere.
        if (device.hasObject(By.text(name))) {
            step("picker: already showing $name")
            captureScreen("picker-downloads-$name")
            return
        }
        // The toolbar carries the open folder's name, so «Downloads» on screen means the drawer
        // has nothing left to do and a second navigation is the defect this replaces.
        if (!device.hasObject(By.text("Downloads"))) {
            val roots = device.findObject(By.descContains("Show roots"))
                ?: device.findObject(By.descContains("Show root"))
            if (roots != null) {
                roots.click()
                device.wait(Until.hasObject(By.text("Downloads")), 10_000)
                // The drawer's own row is the last match: the app-bar title carries the same word.
                device.findObjects(By.text("Downloads")).lastOrNull()?.click()
            }
        }
        val inFolder = device.wait(Until.hasObject(By.text("Downloads")), 10_000)
        step("picker: Downloads open = $inFolder")
        captureScreen("picker-downloads-$name")
        if (!inFolder) {
            val rows = device.findObjects(By.clazz("android.widget.TextView")).mapNotNull { it.text }
                .filter { it.isNotBlank() }
            throw AssertionError(
                "the picker is not showing the Downloads folder: " + rows.joinToString(" | ").take(400)
            )
        }
    }

    /**
     * A picture of whatever is on the screen, including another app's window.
     *
     * `shoot()` captures the app's Compose root, which does not exist while the system picker is
     * in front: two picker failures came back with «no compose hierarchies found» and no image.
     * The device's own screenshot has no such blind spot, and the picker is the screen in question.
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

    /** The rows the system picker is showing, as the device reports them. */
    private fun pickerRows(): String {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val rows = runCatching {
            device.findObjects(By.clazz("android.widget.TextView")).mapNotNull { it.text }
                .filter { it.isNotBlank() }
        }.getOrElse { emptyList() }
        return rows.joinToString(" | ").take(600)
    }

    private fun exportArtifacts() {
        val source = File(app.filesDir, "artifacts")
        val target = File(app.filesDir, "exports").apply { mkdirs() }
        source.listFiles()?.filter { it.isFile }?.forEach { file ->
            runCatching { file.copyTo(File(target, file.name), overwrite = true) }
        }
    }
}
