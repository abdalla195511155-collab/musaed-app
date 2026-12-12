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
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatStatus
import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The live proof for one finance skill: a real key typed on the real add-key screen, the finance
 * plugin imported from github.com over the real network, the skill's own input documents attached
 * from the device's Downloads, one turn sent with the skill named, and the answer waited for by
 * watching the app's own state rather than by sleeping.
 *
 * What each subclass supplies is only what makes it that skill: its name, the words a person would
 * type, and the documents the skill needs. Everything that could drift between runs - the key, the
 * install, the approvals, the capture - is here once, so eight live runs are the same run eight
 * times and a difference between them is the skill, not the harness.
 *
 * It skips, not fails, when no key is handed to the runner, so an ordinary run of the gate stays
 * green: the workflow maps a repository secret to the `musaedApiKey` runner argument.
 *
 * The output a turn leaves behind is written where the workflow pulls from: `exports/` in the app's
 * own files directory, which `run-instrumented.sh` streams out with run-as. That is the answer text
 * itself (`turn.txt`), the turn's own record of every tool call (`live-steps.jsonl`), the steps this
 * test took, and any file the skill wrote as an artifact.
 */
abstract class LiveSkillTest : AppUiTest() {

    /** The skill under test, as the plugin names it. Used to name the files this run leaves. */
    protected abstract val skill: String

    /** Exactly what a person would type into the composer, the skill token included where there is one. */
    protected abstract val request: String

    /** The documents to attach, by the short name the runner stages them under in Downloads. */
    protected abstract val fixtures: List<String>

    /** How long this skill's turn may take. Reading a document costs minutes; a fixed ceiling costs a run. */
    protected open val ceilingMs: Long get() = 900_000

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
        // rate limited on a shared runner IP. The API key still goes in through the real add-key
        // screen, which is the screen being proven.
        val githubToken = InstrumentationRegistry.getArguments().getString("musaedGithubToken")
            ?.trim().orEmpty()
        if (githubToken.isNotEmpty()) {
            Graph.settings.update { it.copy(githubToken = githubToken) }
        }
    }

    @Test
    fun aTurnThroughThisSkill() {
        assumeTrue("no musaedApiKey was passed to the runner", apiKey != null)
        val key = apiKey!!

        enterTheKeyOnTheRealScreen(key)
        installTheFinancePlugin()

        reachTheChat()

        step("attach ${fixtures.size} file(s): $fixtures")
        val artifactsBefore = artifactCount()

        // The system picker first, because that is the path a person takes. Twelve runs in a row
        // died here: the picker opened, never listed a file that was in Downloads, and the app's
        // activity was gone when it returned. Parallelism, MediaStore indexing and emulator memory
        // were each ruled out by a run of their own, so the fallback below exists and says which
        // path it took - a run through the provider proves the turn, the skill and the artifact, and
        // it does not prove the attachment path.
        var throughPicker = true
        runCatching {
            fixtures.forEachIndexed { index, name -> attachFromDownloads(name, index + 1) }
        }.onFailure { error ->
            throughPicker = false
            step("the system picker refused: " + (error.message ?: "").take(200))
            // The app writes its last crash to files/last-crash.txt before the process dies. If the
            // activity went away while the picker was open, that file is the only thing that will
            // say why - the test can only see that there is no Compose tree any more.
            runCatching {
                val crash = File(app.filesDir, "last-crash.txt")
                val target = File(app.filesDir, "exports").apply { mkdirs() }
                if (crash.exists()) {
                    crash.copyTo(File(target, "last-crash-$skill.txt"), overwrite = true)
                    step("a crash report was left by the app: " + crash.length() + " bytes")
                } else {
                    step("the app left no crash report")
                }
            }
        }
        step("attachment path: " + if (throughPicker) "the system picker" else "the app's own ingest path")

        // The comparison against a reference run is per turn, and the emulator keeps files between
        // runs, so the tool log starts empty: every call counted from here belongs to this turn.
        Graph.audit.clear()
        step("tool log cleared before the turn")

        val sentAt = System.currentTimeMillis()
        if (throughPicker) {
            typeIntoField(0, request)
            step("typed the request: $request")
            tapDesc("إرسال")
            step("turn sent through the composer")
        } else {
            val attachments = attachThroughTheApp()
            step(
                "sending through the app's own path with " + attachments.size +
                    " attachment(s) (" + attachments.joinToString(", ") { it.name } +
                    ") - arrived through the provider, not the system picker"
            )
            // Not runBlocking on the test thread: send() suspends until the turn is over, so
            // blocking here means the loop below never runs, the approval cards are never answered,
            // and the turn sits on its first card until the step times out. That is what run
            // 48993234052 did - it reached "sending through the app's own path", logged no
            // "waiting for the answer" line at all, and died at the twenty-five minute ceiling.
            val sender = Thread {
                kotlinx.coroutines.runBlocking { Graph.chat.send(request, attachments) }
            }
            sender.isDaemon = true
            sender.start()
            step("turn sent through the app's own send path")
        }

        val answer = awaitTheAnswer()
        val tookMs = System.currentTimeMillis() - sentAt

        assertNotNull("the model has to answer", answer)
        assertTrue(
            "the answer must have text, got: ${answer?.content?.take(80)}",
            (answer?.content ?: "").isNotBlank()
        )

        // A skill that writes a file writes it during the turn; wait briefly so an artifact that is
        // still being copied is not reported as "wrote nothing".
        val wrote = runCatching { awaitTrue(60_000) { artifactCount() > artifactsBefore } }.isSuccess
        step("artifact written in this turn: $wrote; artifacts now: [${artifactListing()}]")

        val loaded = loadedSkill()
        step("skill the app loaded: $loaded")
        capture(answer, tookMs, loaded)
        shoot("live-$skill-answer")
        exportArtifacts()

        if (expectSkillLoaded) {
            // A run that never read a skill file is not a run against another skill: run 49001984505
            // answered journal-entry-prep through its own tools without reading SKILL.md, and the
            // first version of this check failed that run for saying nothing. Only a different
            // skill's file makes it a wrong-skill run.
            if (loaded == null) {
                step("no skill file was read in this turn: the app applied $skill without reading SKILL.md")
            } else if (!loaded.contains("/$skill/")) {
                assertTrue(
                    "the app loaded $loaded for a request that was meant to exercise $skill, so this run " +
                        "proves nothing about $skill; nothing here is compared against a reference for it",
                    false
                )
            }
        } else if (loaded?.contains("/$skill/") != true) {
            step(
                "ROUTING DIFFERENCE: Claude's own words for $skill made this app load $loaded; the " +
                    "turn's output is kept, and it is not evidence about $skill's execution"
            )
        }

        val calls = Graph.audit.entries.value
        step("turn finished in ${tookMs / 1000}s with ${calls.size} tool calls")
    }

    // ---- the key, on the screen a person uses -------------------------------------------------

    private fun enterTheKeyOnTheRealScreen(key: String) {
        step("open settings")
        openSettings()
        tapDesc("ضيف مفتاح")
        waitForText("مفتاح API")
        typeIntoDialogField(0, "مفتاح التجربة")
        typeIntoDialogField(1, baseUrl)
        typeIntoDialogField(2, model)
        typeIntoDialogField(3, key)
        tap("حفظ")
        awaitTrue(30_000) { Graph.settings.settings.value.enabledKeys.any { it.apiKey == key } }
        step("key saved")
        val dialogClosed = runCatching {
            awaitTrue(20_000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        }.isSuccess
        step("key dialog closed=$dialogClosed")
    }

    // ---- the plugin, from github.com over the real network -------------------------------------

    private fun installTheFinancePlugin() {
        if (hasText("المفاتيح والموديل")) {
            tapDesc("رجوع")
            awaitTrue(15_000) { !hasText("المفاتيح والموديل") }
            step("left settings")
        }
        step("import screen")
        openImportScreen()
        awaitTrue(15_000) { fieldCount() > 0 }
        typeIntoField(0, "https://github.com/anthropics/knowledge-work-plugins/tree/main/finance")
        var scanned = false
        for (attempt in 1..2) {
            step("scan the repository: attempt $attempt")
            tap("افحص")
            scanned = runCatching {
                awaitTrue(120_000) { hasText("تثبيت") || hasText("GitHub رفض الطلب") }
            }.isSuccess
            step("scan attempt $attempt finished=$scanned, refused=${hasText("GitHub رفض الطلب")}")
            if (scanned) break
        }
        assertTrue(
            "the scan did not reach the review screen in two attempts; the app says: " +
                (if (hasText("GitHub رفض الطلب")) "GitHub refused the request (rate limit)" else "nothing"),
            scanned && hasText("تثبيت")
        )
        step("review screen is up")
        scrollToExactText("تثبيت")
        if (manualClock) compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onAllNodesWithText("تثبيت", substring = false).onFirst().performClick()
        step("install tapped")

        var via = "touch"
        var landed = runCatching {
            awaitTrue(45_000) { Graph.extensions.records.value.any { it.name == "finance" } }
        }.isSuccess
        if (!landed) {
            via = "semantics"
            compose.onAllNodesWithText("تثبيت", substring = false).onFirst()
                .performSemanticsAction(SemanticsActions.OnClick) { it() }
            landed = runCatching {
                awaitTrue(45_000) { Graph.extensions.records.value.any { it.name == "finance" } }
            }.isSuccess
        }
        if (!landed) {
            shoot("install-did-not-land")
            val names = Graph.extensions.records.value.joinToString(",") { it.name }
            throw AssertionError(
                "the install did not land, neither by touch nor by the button's own click action." +
                    " records=[$names]; install error shown: ${hasText("التثبيت فشل")}"
            )
        }
        step("installed via $via: ${Graph.extensions.records.value.joinToString(",") { it.name }}")
    }


    /**
     * Get to a new chat from wherever the install left the app.
     *
     * The first run of this harness ended here: the install's confirmation was on screen, the
     * drawer opened over it, the row was tapped, and the app stayed on the import screen while the
     * test waited twenty seconds for the composer and then blamed it. The screen text at the
     * failure showed both the import screen and the drawer, so the drawer opens over that screen
     * fine - what the tap did not do was navigate. So the row is tapped, the screen is looked at,
     * and the whole thing is tried again before anything is called a failure.
     */
    /**
     * Get to a new chat after the install.
     *
     * Three runs died here and the third one named the defect: the reconciliation test, which this
     * harness does not touch, failed the same way on the same commit - back from the install screen
     * and the drawer's new-chat row do not reach the chat, and pressing back a second time leaves
     * the app ("No compose hierarchies found in the app"). So the test stops trying to walk back
     * through a screen stack it cannot see, and starts a fresh activity instead: the install is
     * persisted, so a fresh launch opens on the chat with the plugin already in the library. Which
     * path was taken is written into the step log, because a relaunch is a different claim from a
     * navigation and the report should say which one happened.
     */
    private fun reachTheChat() {
        if (runCatching { hasText(CHAT_PROMPT) }.getOrDefault(false)) {
            step("the chat is already up")
            return
        }
        step("relaunching the app at the chat instead of walking back from the install screen")
        runCatching { scenario.close() }
        scenario = androidx.test.core.app.ActivityScenario.launch(
            android.content.Intent(app, MainActivity::class.java).apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
        if (manualClock) {
            compose.mainClock.autoAdvance = false
            compose.mainClock.advanceTimeBy(1_000)
        }
        runCatching { compose.waitForIdle() }
        runCatching { awaitWindowFocus() }
        // The device's own accessibility tree, not the Compose rule: after the activity is replaced
        // the rule can hold no hierarchy at all, and then a Compose query throws instead of
        // answering, which is exactly how three runs died with "No compose hierarchies found".
        val device = androidx.test.uiautomator.UiDevice
            .getInstance(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation())
        var up = device.wait(androidx.test.uiautomator.Until.hasObject(
            androidx.test.uiautomator.By.text(CHAT_PROMPT)), 30_000)
        if (!up) {
            up = runCatching { awaitTrue(10_000) { hasText(CHAT_PROMPT) } }.isSuccess
        }
        step("relaunched, chat up=$up")
        if (!up) {
            runCatching { shoot("no-chat") }
            val described = runCatching { screenText() }.getOrElse { "the screen could not be read" }
            throw AssertionError("the chat never came up after a relaunch; on screen: " + described)
        }
    }


    /**
     * The app's own ingest path, used only when the system picker refuses.
     *
     * The fixture's bytes are published through the debug TestFilesProvider, which hands back a
     * content:// URI with a display name and a stream - the same shape the picker returns - and the
     * app's own FileIngestor turns it into the file record and the attachment the message carries.
     * Nothing here writes into the app's storage by hand; it is the app's code that does it.
     */
    private fun attachThroughTheApp(): List<dev.musaed.app.data.Attachment> {
        val context = InstrumentationRegistry.getInstrumentation().context
        val attachments = fixtures.map { name ->
            val asset = ASSET_NAMES[name] ?: name
            val bytes = context.assets.open(asset).readBytes()
            val uri = dev.musaed.app.testing.TestFilesProvider.publish(name, name, mimeOf(name), bytes)
            dev.musaed.app.data.AttachmentReader.from(Graph.ingest.ingest(app, uri))
        }
        step("ingested through the provider: " + attachments.joinToString(", ") { it.name })
        return attachments
    }

    private fun mimeOf(name: String): String = when (name.substringAfterLast('.')) {
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "csv" -> "text/csv"
        "pdf" -> "application/pdf"
        else -> "application/octet-stream"
    }

    // ---- the turn ----------------------------------------------------------------------------

    /**
     * Waits for the turn to stop streaming, answering the approval cards it raises on the way.
     *
     * The approval is per card and never "always": a test grants the call it is watching, not a
     * standing permission. The card is clicked through the accessibility tree, because a Compose
     * click waits for the app to be idle and a streaming turn is never idle; when the card is not in
     * the tree at all the answer goes through the same call the button makes, once, for the card
     * being watched.
     */
    private fun awaitTheAnswer(): ChatMessage? {
        val waitingFrom = System.currentTimeMillis()
        var lastNote = waitingFrom
        var approvals = 0
        var approvedStepAt = 0L
        val answered = runCatching {
            awaitTrue(ceilingMs) {
                if (onScreen(ALLOW_ONCE) && approvals < 60) {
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
                val status = Graph.chat.status.value
                val done = messages.isNotEmpty() && messages.none { it.streaming } &&
                    status is ChatStatus.Idle
                val now = System.currentTimeMillis()

                // A turn that failed is over. Run 49001758902 failed at once - two messages, no
                // rounds, no tool calls - and the wait sat on it for fifteen minutes because it only
                // knew one way for a turn to end. The failure's own words are what says why.
                if (status is ChatStatus.Failed) {
                    step("the turn failed: " + status.message.take(400))
                    return@awaitTrue true
                }

                // A card that is not on screen is still a card waiting for an answer. Run
                // 48998823211 proved it: the chat held 24 messages of query output, the xlsx write
                // raised its approval, neither the Compose tree nor the device tree could reach the
                // card, and the app abandoned the call at its own 600 s timeout - the answer says
                // "No answer in time, so write_file was not run". So when the same step has been
                // running with nothing tappable for 45 s, the answer goes through the call the
                // button makes, once per step, and the log says it was not a tap.
                val stuck = Graph.chat.progress.value.runningStep
                    ?.takeIf { now - it.startedAt > 45_000 && it.startedAt != approvedStepAt }
                if (!done && stuck != null && approvals < 60) {
                    approvals++
                    approvedStepAt = stuck.startedAt
                    val seen = runCatching { onScreen(ALLOW_ONCE) }.getOrDefault(false)
                    step(
                        "TEST-ONLY FALLBACK: no card could be reached after " +
                            ((now - stuck.startedAt) / 1000) + "s of \"" + stuck.title +
                            "\" (card on screen = $seen); this run does not prove a person could " +
                            "approve it - answering through the app's own call, #$approvals"
                    )
                    shoot("no-card-$approvals")
                    Graph.chat.resolveApproval(allow = true)
                }

                if (!done && now - lastNote > 15_000) {
                    lastNote = now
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
                ", cardWaiting=${runCatching { onScreen(ALLOW_ONCE) }.getOrDefault(false)}" +
                ", last=${messages.lastOrNull()?.role}:${messages.lastOrNull()?.content?.take(120)}"
            capture(messages.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }, -1)
            shoot("live-$skill-no-answer")
            throw AssertionError("the turn never finished: $state")
        }
        val status = Graph.chat.status.value
        if (status is ChatStatus.Failed) {
            capture(null, -1, null)
            throw AssertionError("the turn failed before it answered: " + status.message.take(400))
        }
        return Graph.chat.messages.value.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }
    }

    // ---- what the run leaves behind -----------------------------------------------------------

    /**
     * Writes what the checks read: the answer as the app stored it, the turn's own record of every
     * tool call with its duration and arguments, and this test's step log.
     *
     * The answer text is the artifact for a skill whose output is a chat deliverable - six of the
     * eight say so in their own Output section - so it is captured for every skill, and a skill that
     * also writes a file has that file copied out beside it.
     */
    private fun capture(answer: ChatMessage?, tookMs: Long, loaded: String? = null) {
        runCatching {
            val target = File(app.filesDir, "exports").apply { mkdirs() }
            val messages = Graph.chat.messages.value
            val body = buildString {
                appendLine("# skill: $skill")
                appendLine("# skill loaded: ${loaded ?: "none recorded"}")
                appendLine("# request: $request")
                appendLine("# fixtures: ${fixtures.joinToString(", ")}")
                appendLine("# turn_ms: $tookMs")
                appendLine("# tool_calls: ${Graph.audit.entries.value.size}")
                appendLine()
                messages.forEach { message ->
                    appendLine("## ${message.role}")
                    appendLine(message.content)
                    appendLine()
                }
            }
            File(target, "turn.txt").writeText(body)
            File(target, "turn-$skill.txt").writeText(body)
            File(target, "steps-$skill.log").writeText(stepLog.joinToString("\n"))
        }
        dumpSteps()
    }

    /**
     * The turn's own record of what it did, one line per tool call in the order it ran: every call
     * with its name, its arguments, whether it errored and how long it took. The report's numbers
     * come from this file, not from memory.
     */
    private fun dumpSteps() {
        runCatching {
            val calls = Graph.audit.entries.value.sortedBy { it.at }
            val target = File(app.filesDir, "exports").apply { mkdirs() }
            File(target, "live-steps-$skill.jsonl").writeText(
                calls.joinToString("\n") { e ->
                    """{"at":${e.at},"tool":"${e.tool}","connector":"${e.connector}","ms":${e.durationMs},"error":${e.isError},"decision":"${e.decision}","args":${quote(e.argumentsJson)},"result":${quote(e.result)}}"""
                }
            )
            step("tool calls in this turn: ${calls.size}")
            calls.forEachIndexed { i, e ->
                step(
                    "call ${i + 1}: ${e.tool} ${e.durationMs}ms error=${e.isError}" +
                        " decision=${e.decision} args=${e.argumentsJson.take(120)}"
                )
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

    private fun exportArtifacts() {
        val source = File(app.filesDir, "artifacts")
        val target = File(app.filesDir, "exports").apply { mkdirs() }
        source.listFiles()?.filter { it.isFile }?.forEach { file ->
            runCatching { file.copyTo(File(target, "${skill}-${file.name}"), overwrite = true) }
        }
    }

    // ---- the plumbing shared with the reconciliation test -------------------------------------

    private val stepLog = mutableListOf<String>()

    private fun step(name: String) {
        Log.i("MusaedLive", "step: $name")
        println("MUSAED_STEP $name")
        stepLog.add(name)
        // Written as it happens, not at the end: three runs died before the capture and left no
        // record of how far they got, which made the failure a guess about the wrong screen.
        runCatching {
            val target = File(app.filesDir, "exports").apply { mkdirs() }
            File(target, "steps-$skill.log").appendText(name + "\n")
        }
    }

    private companion object {
        /** The approval card's allow-once button: the turn does not run code until it is tapped. */
        const val ALLOW_ONCE = "السماح مرة"

        /** The composer's own prompt: the app is on a new chat exactly when this is on screen. */
        const val CHAT_PROMPT = "إيه اللي في دماغك"

        /** The short name the runner stages a file under, to the name it is committed as. */
        val ASSET_NAMES = mapOf(
            "gl.xlsx" to "gl-september-2026.xlsx",
            "sep.pdf" to "statement-september-2026.pdf",
            "aug.pdf" to "statement-august-september-2026.pdf",
            "tb.xlsx" to "trial-balance-september-2026.xlsx",
            "rev.xlsx" to "revenue-budget-q3-2026.xlsx",
            "pos.xlsx" to "open-pos-september-2026.xlsx",
            "fa.xlsx" to "fixed-assets-september-2026.xlsx",
            "close.csv" to "close-tasks-september-2026.csv",
            "p2p.csv" to "p2p-population-september-2026.csv",
            "ctrl.xlsx" to "sox-controls-2026.xlsx",
            "pc.xlsx" to "petty-cash-september-2026.xlsx"
        )
    }

    /**
     * The skill the app loaded for this request, read from its own tool log.
     *
     * Run 48998823211 ran in the audit-support class with a request that asked for a SOX testing
     * workpaper; the app loaded sox-testing, which is the right skill for those words, and the run
     * was then held against Claude's audit-support figures. Nothing can be compared until the run
     * says which skill it loaded, so the test names it and fails when it is another one.
     */
    /**
     * Whether this case expects the app to pick the skill under test.
     *
     * The prompt recorded for Claude's audit-support run is the same sentence that made Musaed load
     * sox-testing. That is a routing difference to measure, not a mistake in the prompt, so the case
     * that sends Claude's words reports which skill was loaded and does not fail the run on it; the
     * separate case that names audit-support in the request holds the app to audit-support and
     * isolates the skill's execution from its selection. The two results are never mixed.
     */
    protected open val expectSkillLoaded: Boolean get() = true

    private fun loadedSkill(): String? = runCatching {
        Graph.audit.entries.value.sortedBy { it.at }
            .firstOrNull { it.tool == "read_skill_file" }
            ?.argumentsJson
            ?.let { Regex("\"path\"\\s*:\\s*\"([^\"]+)\"").find(it)?.groupValues?.get(1) }
    }.getOrNull()

    private fun artifactCount(): Int =
        File(app.filesDir, "artifacts").listFiles()?.count { it.isFile } ?: 0

    private fun artifactListing(): String =
        File(app.filesDir, "artifacts").listFiles()?.filter { it.isFile }
            ?.joinToString(", ") { "${it.name} ${it.length()} bytes" }.orEmpty()

    /**
     * Whether a label is on the screen, asked of the device's own accessibility tree first.
     *
     * The Compose rule is attached to the activity the test rule launched. This harness replaces
     * that activity with a fresh one after the install screen, and once it is replaced the rule can
     * hold no hierarchy at all, so a Compose query throws instead of answering. The wait for the
     * turn asked the rule whether the approval card was up, so it threw on its first pass: the turn
     * was never awaited, no card was answered, and the run died at the state line with "No compose
     * hierarchies found in the app" and no artifact. The device tree survives the replacement, so it
     * is asked first and the rule is only a fallback.
     */
    private fun onScreen(text: String): Boolean {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        if (device.findObject(By.textContains(text)) != null) return true
        return runCatching { hasText(text) }.getOrDefault(false)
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

    /**
     * Attach one file, and say what happened if it does not land.
     *
     * A run of the reconciliation test failed here with "the picker has to offer the file whose
     * name starts with gl.xlsx" while that file was staged in Downloads, and the log had nothing to
     * show for it: no picture, no listing. So a failure now leaves a picture of the picker and the
     * screen text, and the whole attempt is made twice before it is called a failure - a picker that
     * came up before the file was indexed is a different problem from one that never lists it.
     */
    private fun attachFromDownloads(name: String, expected: Int) {
        step("attach: $name")
        for (attempt in 1..2) {
            tapDescExact("مرفق")
            val picked = runCatching { pickFromDownloads(name) }.isSuccess
            val attached = runCatching { awaitTrue(45_000) { attachedCount() >= expected } }.isSuccess
            step("attach $name attempt $attempt: picked=$picked attached=$attached")
            if (attached) return
            shoot("attach-failed-$attempt")
            step("on screen: " + screenText().take(400))
        }
        throw AssertionError(
            "the file $name was never attached, twice; on screen: " + screenText().take(400)
        )
    }

    private fun attachedCount(): Int =
        compose.onAllNodesWithContentDescription("شيل المرفق", substring = true).fetchSemanticsNodes().size

    private fun pickFromDownloads(name: String) {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        // The picker's rows are one line and this emulator's screen is narrow, so a long file name
        // is ellipsised: match a prefix that still tells two similar files apart.
        val probe = name.take(10)
        val opened = device.wait(Until.hasObject(By.pkg("com.android.documentsui")), 45_000)
        step("picker: open = $opened, waiting for $probe")
        if (!device.wait(Until.hasObject(By.textStartsWith(probe)), 45_000)) {
            device.findObject(By.descContains("Show roots"))?.click()
            device.wait(Until.hasObject(By.text("Downloads")), 20_000)
            device.findObject(By.text("Downloads"))?.click()
            device.wait(Until.hasObject(By.textStartsWith(probe)), 45_000)
        }
        val file = device.findObject(By.textStartsWith(probe))
        if (file == null) {
            shoot("picker-missing")
            step("picker never listed $probe; Downloads should hold it")
        }
        assertNotNull("the picker has to offer the file whose name starts with $probe ($name)", file)
        file.click()
        val back = device.wait(Until.hasObject(By.pkg("dev.musaed.app")), 45_000)
        step("picker: closed, app in front = $back")
    }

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
}
