package dev.musaed.app

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.uiautomator.Until
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatStatus
import dev.musaed.app.data.python.CodeRequest
import dev.musaed.app.data.python.PythonRuntime
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * One measured turn, for the comparison against Claude.
 *
 * Not a gate test: it exists to produce numbers a person can check. It skips unless a key is
 * handed to the runner, exactly like the live reconciliation test, so an ordinary run of the suite
 * stays green.
 *
 * What it records, and where each number comes from:
 *  - wall time from the send tap to the artifact existing on disk, from the test's own clock;
 *  - every tool call the app made, from its own audit store: name, decision, duration in ms, when
 *    it started, the arguments it was given and how much the result was;
 *  - the model rounds, from the app's own turn progress;
 *  - the artifact's bytes and sha256, so the file compared against the ground truth is the file
 *    this run wrote and not a later one;
 *  - the interpreter's version, the library versions it can import, whether it has a network, and
 *    what starting it cold costs, measured on the device after the turn.
 *
 * The prompt is a constant here and is written into the report verbatim, because the Claude side
 * runs the same string.
 */
class BenchPerfTest : AppUiTest() {

    private val apiKey: String? by lazy {
        InstrumentationRegistry.getArguments().getString("musaedApiKey")
            ?.trim()?.takeIf { it.isNotEmpty() }
    }

    private val arg = { name: String, fallback: String ->
        InstrumentationRegistry.getArguments().getString(name)?.trim()
            ?.takeIf { it.isNotEmpty() } ?: fallback
    }

    private val baseUrl: String get() = arg("musaedBaseUrl", "https://integrate.api.nvidia.com/v1")
    private val model: String get() = arg("musaedModel", "nvidia/nemotron-3.5-super-vl-120b-a12b")

    override val startRoute: String? get() = null
    override val manualClock: Boolean get() = true

    override fun onBeforeLaunch() {
        skipOnboarding()
        // The GitHub token is CI plumbing, not the flow being proven: the plugin scan reads
        // github.com, and on a shared runner IP the anonymous budget is already spent, which is
        // what made one run sit two minutes on a scan that never reached the review screen.
        val githubToken = InstrumentationRegistry.getArguments().getString("musaedGithubToken")
            ?.trim().orEmpty()
        if (githubToken.isNotEmpty()) {
            Graph.settings.update { it.copy(githubToken = githubToken) }
        }
        // The key is plumbing, not the thing being measured: it goes in through the store the
        // add-key screen writes to, so the measurement starts at the composer.
        apiKey?.let { key ->
            seedKey(label = "bench", baseUrl = baseUrl, model = model, apiKey = key)
        }
    }

    /** Variant A: both files are spreadsheets, which is how a bank exports for a spreadsheet. */
    @Test
    fun oneMeasuredReconciliationTurn() {
        assumeTrue("no musaedApiKey was passed to the runner", apiKey != null)
        measuredTurn("bench-gl-2026.xlsx", "bench-statement-sep-2026.xlsx", PROMPT, "xlsx-statement")
    }

    /** Variant B: the statement is the PDF a bank prints, which is the shape the app was built for. */
    @Test
    fun oneMeasuredTurnWithPdfStatement() {
        assumeTrue("no musaedApiKey was passed to the runner", apiKey != null)
        // A skill can only be chosen from a catalog that exists, so this variant installs the
        // finance plugin first. The xlsx variant stays as it was and keeps comparing with the
        // earlier runs.
        installFinancePlugin()
        measuredTurn("bench-gl-2026.xlsx", "bench-statement-sep-2026.pdf", PROMPT_PDF, "pdf-statement")
    }

    private fun measuredTurn(glFile: String, statementFile: String, prompt: String, variant: String) {
        goToNewChat()
        step("attach the two fixtures ($variant)")
        attachFromDownloads(glFile, 1)
        attachFromDownloads(statementFile, 2)
        step("attached")

        // Files, an audit store and the transcript all survive between runs on this emulator, so
        // every count below is from here on: the tool log starts empty for this turn.
        Graph.audit.clear()
        val artifactsBefore = artifactCount()
        val deliverablesBefore = deliverableCount()
        val sentAt = System.currentTimeMillis()

        typeIntoField(0, prompt)
        step("prompt typed, ${prompt.length} characters")
        tapDesc("إرسال")
        step("sent")

        val timeline = JSONArray()
        var approvals = 0
        var seenAudit = 0
        var lastRounds = 0
        var lastNote = sentAt
        var answered = false

        val done = runCatching {
            awaitTrue(1_500_000) {
                // Code execution and file writing ask first: answer the card the turn is on, once
                // per card, never "always".
                if (hasText(ALLOW_ONCE) && approvals < 80) {
                    approvals++
                    val clicked = runCatching { clickOnDevice(ALLOW_ONCE) }.getOrDefault(false)
                    if (clicked) {
                        step("approved card #$approvals by tapping it")
                    } else {
                        Graph.chat.resolveApproval(allow = true)
                        step("approved card #$approvals through the app")
                    }
                }

                // The turn's own record of what it did, sampled as it happens.
                val entries = Graph.audit.entries.value
                while (seenAudit < entries.size) {
                    val e = entries[seenAudit]
                    timeline.put(
                        JSONObject()
                            .put("atMs", e.at - sentAt)
                            .put("kind", "tool")
                            .put("detail", e.tool)
                            .put("durationMs", e.durationMs)
                    )
                    seenAudit++
                }
                val progress = Graph.chat.progress.value
                if (progress.rounds != lastRounds) {
                    lastRounds = progress.rounds
                    timeline.put(
                        JSONObject()
                            .put("atMs", System.currentTimeMillis() - sentAt)
                            .put("kind", "modelRound")
                            .put("detail", progress.rounds.toString())
                    )
                }

                val messages = Graph.chat.messages.value
                val idle = messages.isNotEmpty() && messages.none { it.streaming } &&
                    Graph.chat.status.value is ChatStatus.Idle
                val now = System.currentTimeMillis()
                if (!idle && now - lastNote > 15_000) {
                    lastNote = now
                    val running = progress.runningStep
                    step(
                        "waiting ${(now - sentAt) / 1000}s rounds=${progress.rounds}" +
                            " tools=${progress.toolCalls} audit=${entries.size}" +
                            " running=" + (running?.let { it.title + "/" + ((now - it.startedAt) / 1000) + "s" } ?: "none")
                    )
                }
                if (idle && deliverableCount() > deliverablesBefore) answered = true
                idle
            }
        }.isSuccess

        val answeredAt = System.currentTimeMillis()
        step("turn idle=$done answered=$answered after ${(answeredAt - sentAt) / 1000}s")

        // The artifact may land a moment after the stream stops; give it its own window and record
        // whether it arrived inside the turn or after it.
        var artifactMs = 0L
        if (answered) {
            artifactMs = answeredAt - sentAt
        } else {
            val wrote = runCatching {
                awaitTrue(180_000) { deliverableCount() > deliverablesBefore }
            }.isSuccess
            if (wrote) artifactMs = System.currentTimeMillis() - sentAt
        }

        val report = JSONObject()
        report.put("prompt", prompt)
        report.put("variant", variant)
        report.put("financeInstalled", financeInstalled)
        report.put("statementFile", statementFile)
        report.put("baseUrl", baseUrl)
        report.put("model", model)
        report.put("versionName", BuildConfig.VERSION_NAME)
        report.put("versionCode", BuildConfig.VERSION_CODE)
        report.put("startedAtMs", sentAt)
        report.put("turnFinished", done)
        report.put("deliverableWritten", deliverableCount() > deliverablesBefore)
        report.put("deliverableCount", deliverableCount())
        report.put("artifactCount", artifactCount())
        report.put(
            "deliverableFiles",
            JSONArray(artifactNames().filter { it.endsWith(".xlsx", ignoreCase = true) })
        )
        report.put(
            "intermediateFiles",
            JSONArray(artifactNames().filter { !it.endsWith(".xlsx", ignoreCase = true) })
        )
        report.put("wallMsToArtifact", artifactMs)
        report.put("approvals", approvals)
        report.put("messageCount", Graph.chat.messages.value.size)
        report.put("progressRounds", Graph.chat.progress.value.rounds)
        report.put("progressToolCalls", Graph.chat.progress.value.toolCalls)
        report.put("stoppedBy", Graph.chat.progress.value.stoppedBy)

        // What the app says each round cost. The counts are the app's own: the provider's usage
        // figure when the stream carried one, and the app's character estimate when it did not,
        // and the message does not record which. Summed over the turn's rounds, so "in" is the
        // prompt re-sent on every round, not one document read once.
        val messageRows = JSONArray()
        var inSum = 0
        var outSum = 0
        var costSum = 0.0
        for (m in Graph.chat.messages.value) {
            inSum += m.inputTokens
            outSum += m.outputTokens
            costSum += m.costUsd
            messageRows.put(
                JSONObject()
                    .put("role", m.role.wire)
                    .put("servedBy", m.servedBy ?: "")
                    .put("inputTokens", m.inputTokens)
                    .put("outputTokens", m.outputTokens)
                    .put("costUsd", m.costUsd)
                    .put("thinkingMs", m.thinkingMs)
                    .put("contentChars", m.content.length)
                    .put("toolCalls", JSONArray(m.toolCalls.map { it.name }))
                    .put("atMs", if (m.at > 0) m.at - sentAt else 0)
            )
        }
        report.put("messages", messageRows)
        report.put("tokensInSum", inSum)
        report.put("tokensOutSum", outSum)
        report.put("costUsdSum", costSum)
        val stepRows = JSONArray()
        for (s in Graph.chat.progress.value.steps) {
            stepRows.put(
                JSONObject()
                    .put("title", s.title)
                    .put("detail", s.detail)
                    .put("source", s.source.name)
                    .put("status", s.status.name)
                    .put("facts", JSONArray(s.facts))
                    .put("startedAtMs", if (s.startedAt > 0) s.startedAt - sentAt else 0)
                    .put(
                        "ms",
                        if (s.startedAt > 0 && s.endedAt > s.startedAt) s.endedAt - s.startedAt else 0
                    )
            )
        }
        report.put("steps", stepRows)
        report.put("progressSummary", Graph.chat.progress.value.summary)

        // The skill the app put in play and who put it there: `auto` is true when the app chose it
        // from the request, false when a person picked it. The chip the user sees is its label.
        val skill = Graph.chat.selectedSkill.value
        report.put(
            "skillInPlay",
            if (skill == null) JSONObject.NULL else JSONObject()
                .put("name", skill.name)
                .put("component", skill.componentName)
                .put("auto", skill.auto)
                .put("label", dev.musaed.app.data.composer.SkillSelection.label(skill))
        )
        report.put(
            "skillOnScreen",
            skill != null && runCatching { screenText().contains(skill.name) }.getOrDefault(false)
        )

        val audit = JSONArray()
        var toolMs = 0L
        for (e in Graph.audit.entries.value) {
            toolMs += e.durationMs
            audit.put(
                JSONObject()
                    .put("tool", e.tool)
                    .put("connector", e.connector)
                    .put("decision", e.decision)
                    .put("isError", e.isError)
                    .put("durationMs", e.durationMs)
                    .put("atMs", e.at - sentAt)
                    .put("arguments", e.argumentsJson.take(6000))
                    .put("resultChars", e.result.length)
                    .put("resultHead", e.result.take(3000))
            )
        }
        report.put("toolMs", toolMs)
        report.put("tools", audit)
        report.put("timeline", timeline)

        val assistant = Graph.chat.messages.value.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }
        report.put("assistantText", assistant?.content?.take(6000).orEmpty())

        val artifacts = JSONArray()
        File(app.filesDir, "artifacts").listFiles()?.filter { it.isFile }?.forEach { f ->
            artifacts.put(
                JSONObject()
                    .put("name", f.name)
                    .put("bytes", f.length())
                    .put("sha256", sha256(f))
            )
        }
        report.put("artifacts", artifacts)

        // The interpreter, measured after the turn so the turn paid its own cold start.
        report.put("pythonProbe", JSONObject(pythonProbe()))

        step("tools=${Graph.audit.entries.value.size} toolMs=$toolMs wallMs=$artifactMs")
        step("artifacts: " + artifactListing())

        shoot("bench-answer")
        writeReport(report)
        exportArtifacts()
        step("report written")

        assertTrue(
            "the turn did not finish or wrote no deliverable: finished=$done" +
                " deliverable=${deliverableCount() > deliverablesBefore}" +
                " artifacts=${artifactNames()}" +
                " audit=${Graph.audit.entries.value.size}",
            artifactMs > 0
        )
    }

    /** Whether the finance plugin was installed before this turn, recorded in the report. */
    private var financeInstalled = false

    /**
     * The finance plugin, imported from github.com over the real network, the way the live
     * reconciliation test does it. Nothing about the turn is measured until it has landed.
     */
    private fun installFinancePlugin() {
        step("install the finance plugin")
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
            step("scan attempt $attempt finished=$scanned refused=" + hasText("GitHub رفض الطلب"))
            if (scanned) break
        }
        assertTrue(
            "the scan did not reach the review screen in two attempts; the app says: " +
                (if (hasText("GitHub رفض الطلب")) "GitHub refused the request" else "nothing"),
            scanned && hasText("تثبيت")
        )
        scrollToExactText("تثبيت")
        if (manualClock) compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onAllNodesWithText("تثبيت", substring = false).onFirst().performClick()
        step("install tapped")
        var landed = runCatching {
            awaitTrue(45_000) { Graph.extensions.records.value.any { it.name == "finance" } }
        }.isSuccess
        if (!landed) {
            compose.onAllNodesWithText("تثبيت", substring = false).onFirst()
                .performSemanticsAction(SemanticsActions.OnClick) { it() }
            landed = runCatching {
                awaitTrue(45_000) { Graph.extensions.records.value.any { it.name == "finance" } }
            }.isSuccess
        }
        financeInstalled = landed
        step("finance installed=$landed: " + Graph.extensions.records.value.joinToString(",") { it.name })
        assertTrue("the finance plugin did not install, so no skill could be chosen", landed)
        leaveImportScreen()
        goToNewChat()
    }

    /**
     * Back to the chat from the import screen.
     *
     * That screen is a full screen with its own back arrow and no hamburger, so a drawer tap there
     * never lands: the run that installed the plugin sat on the success state and then died inside
     * the drawer. The arrow is used first, a system back press second, and the wait is on the hint
     * being gone rather than on a fixed sleep.
     */
    private fun leaveImportScreen() {
        val hint = "الصق لينك ريبو GitHub"
        if (!hasText(hint)) return
        runCatching { tapDesc("رجوع") }
        var gone = runCatching { awaitTrue(10_000) { !hasText(hint) } }.isSuccess
        if (!gone) {
            runCatching { back() }
            gone = runCatching { awaitTrue(10_000) { !hasText(hint) } }.isSuccess
        }
        step("left the import screen gone=$gone")
        assertTrue("the import screen stayed up after the install; on screen: " + screenText(), gone)
    }

    /**
     * The import screen, reached the way a person reaches it: the drawer, then the row.
     *
     * The first attempt on this harness threw inside the drawer: the seeded-key start had never
     * opened it, so the row was not where the tap looked. Each attempt goes to a new chat first
     * (which opens and closes the drawer through the suite's own helpers) and then opens it again
     * for the row, and the failure names what was on screen.
     */
    private fun openImportScreen() {
        val hint = "الصق لينك ريبو GitHub"
        for (attempt in 1..3) {
            if (hasText(hint)) return
            step("import screen: attempt $attempt")
            runCatching { goToNewChat() }
            runCatching { drawer("استيراد من GitHub") }
            val up = runCatching { awaitTrue(20_000) { hasText(hint) } }.isSuccess
            step("import screen attempt $attempt up=$up")
            if (up) return
        }
        throw AssertionError("the import screen never came up; on screen: " + screenText())
    }

    /** What the interpreter is, what it can import, and whether it can reach the network. */
    private fun pythonProbe(): Map<String, Any> {
        val runtime = PythonRuntime(app)
        val code = """
            import sys, json
            out = {"python": sys.version.split()[0], "implementation": sys.implementation.name}
            for mod in ["openpyxl", "pandas", "numpy", "pdfplumber", "PIL"]:
                try:
                    m = __import__(mod)
                    out[mod] = getattr(m, "__version__", "imported")
                except Exception as e:
                    out[mod] = "import failed: " + type(e).__name__ + ": " + str(e)[:120]
            try:
                import socket
                s = socket.create_connection(("1.1.1.1", 443), timeout=4)
                s.close()
                out["network"] = "reached 1.1.1.1:443"
            except Exception as e:
                out["network"] = "blocked: " + type(e).__name__ + ": " + str(e)[:120]
            print(json.dumps(out))
        """.trimIndent()
        val started = System.currentTimeMillis()
        val outcome = runtime.run(
            CodeRequest(
                code = code,
                workDir = app.cacheDir.absolutePath,
                timeoutMs = 120_000,
                maxOutputChars = 20_000,
                allowNetwork = false
            )
        )
        val took = System.currentTimeMillis() - started
        val result = mutableMapOf<String, Any>(
            "coldStartAndProbeMs" to took,
            "runMs" to outcome.durationMs,
            "timedOut" to outcome.timedOut,
            "cause" to outcome.cause.take(400),
            "ok" to outcome.ok,
            "failure" to outcome.failure,
            "error" to outcome.error.take(400),
            "stdout" to outcome.stdout.trim().take(1500)
        )
        return result
    }

    /**
     * One report per variant.
     *
     * Both variants run in the same suite, and a single file name meant the second one overwrote
     * the first before the runner could read either: the PDF turn's steps were lost that way, and
     * with them the reason it wrote nothing. The variant is in the name now, so neither run can
     * erase the other's evidence.
     */
    private fun writeReport(report: JSONObject) {
        runCatching {
            val dir = File(app.filesDir, "exports").apply { mkdirs() }
            val variant = report.optString("variant").ifBlank { "turn" }
            File(dir, "bench-report-$variant.json").writeText(report.toString(1))
        }
    }

    private fun sha256(file: File): String = runCatching {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrDefault("")

    private fun clickOnDevice(label: String): Boolean {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.findObject(By.text(label))?.let { it.click(); return true }
        repeat(4) {
            val list = device.findObject(By.scrollable(true)) ?: return false
            list.scroll(androidx.test.uiautomator.Direction.DOWN, 0.9f)
            device.wait(Until.findObject(By.text(label)), 1_500)?.let { it.click(); return true }
        }
        return false
    }

    private fun step(name: String) {
        Log.i("MusaedBench", "step: $name")
        println("MUSAED_BENCH $name")
        runCatching {
            File(File(app.filesDir, "exports").apply { mkdirs() }, "bench-steps.log").appendText(
                java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                    .format(java.util.Date()) + " " + name + "\n"
            )
        }
    }

    private companion object {
        const val ALLOW_ONCE = "السماح مرة"

        /**
         * The same text both sides get, verbatim. Written for a person who has the two files and
         * wants the answer, not for a benchmark: it says what to compute and how, and leaves the
         * choice of tool to the side doing the work.
         */
        val PROMPT = (
            "المرفقين دول ملفين شغل: دفتر الأستاذ العام لسنة 2026 (bench-gl-2026.xlsx)، وكشف حساب البنك لشهر سبتمبر 2026 (bench-statement-sep-2026.xlsx). " +
                "عايز منك أربع حاجات: " +
                "1) طابق حركات كشف سبتمبر مع قيود الدفتر. الحركة تتطابق لو المبلغ واحد بالقرش، والتاريخ بينهم يومين أو أقل. المطابقة واحد لواحد: كل حركة تتطابق مع قيد واحد بس. " +
                "2) طلّع الأرقام دي: عدد حركات الكشف، عدد اللي اتطابقت، عدد حركات الكشف اللي ملهاش قيد، عدد قيود سبتمبر في الدفتر، عدد القيود اللي ملهاش حركة في الكشف، إجمالي مدين وإجمالي دائن للكشف، إجمالي مدين وإجمالي دائن لقيود سبتمبر، والفرق بينهم. " +
                "3) اعمل ملف Excel فيه: ورقة اسمها «المطابقة» فيها كل حركة من الكشف بعمود «رقم الحركة» وعمود «الحالة» (متطابقة أو غير متطابقة)، وورقة «ملخص» فيها الأرقام اللي في البند 2، وورقة «شهري» فيها مدين ودائن الدفتر لكل شهر من يناير لسبتمبر، ورسم بياني (chart) للمجاميع الشهرية. " +
                "4) اكتبلي في الشات أهم 5 ملاحظات من الأرقام. " +
                "اعمل الحساب بالأدوات اللي عندك، متحسبش في دماغك."
            )

        /** The same request with the statement as the PDF a bank prints. */
        val PROMPT_PDF = PROMPT
            .replace("(bench-statement-sep-2026.xlsx)", "(bench-statement-sep-2026.pdf)")
            .replace("كشف حساب البنك لشهر سبتمبر 2026 (bench-statement-sep-2026.xlsx)", "كشف حساب البنك لشهر سبتمبر 2026 (bench-statement-sep-2026.pdf)")

        fun artifactCountStatic(dir: File): Int = dir.listFiles()?.count { it.isFile } ?: 0
    }

    private fun artifactCount(): Int = artifactCountStatic(File(app.filesDir, "artifacts"))

    /**
     * The deliverable, by its own extension.
     *
     * "Something was written" is not a deliverable: a run that writes statement.json, matches.json
     * and sep.pkl for itself and never builds the workbook read as green under that rule, and that
     * is a false green on the only question that matters. For this prompt the deliverable is an
     * .xlsx workbook, so only an .xlsx counts.
     */
    private fun deliverableCount(): Int =
        File(app.filesDir, "artifacts").listFiles()
            ?.count { it.isFile && it.name.endsWith(".xlsx", ignoreCase = true) } ?: 0

    private fun artifactNames(): List<String> =
        File(app.filesDir, "artifacts").listFiles()?.filter { it.isFile }?.map { it.name }.orEmpty()

    private fun artifactListing(): String =
        File(app.filesDir, "artifacts").listFiles()?.filter { it.isFile }
            ?.joinToString(", ") { "${it.name} ${it.length()} bytes" }.orEmpty()

    private fun attachFromDownloads(name: String, expected: Int) {
        step("attach: $name")
        tapDescExact("مرفق")
        pickFromDownloads(name)
        awaitTrue(60_000) { attachedCount() >= expected }
    }

    private fun attachedCount(): Int =
        compose.onAllNodesWithContentDescription("شيل المرفق", substring = true).fetchSemanticsNodes().size

    private fun pickFromDownloads(name: String) {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        // The picker's rows are one line and this emulator's screen is narrow, so a long file name
        // is truncated with an ellipsis: match a prefix the picker can actually show. Only one
        // statement is staged per run for exactly this reason - the two share their first fourteen
        // characters, and both on the device would make the test attach whichever row came first.
        val probe = name.take(14)
        val opened = device.wait(Until.hasObject(By.pkg("com.android.documentsui")), 15_000)
        step("picker: open = $opened, waiting for $probe")
        if (!device.wait(Until.hasObject(By.textStartsWith(probe)), 20_000)) {
            device.findObject(By.descContains("Show roots"))?.click()
            device.wait(Until.hasObject(By.text("Downloads")), 10_000)
            device.findObject(By.text("Downloads"))?.click()
            device.wait(Until.hasObject(By.textStartsWith(probe)), 20_000)
        }
        var file = device.findObject(By.textStartsWith(probe))
        var swipes = 0
        while (file == null && swipes < 8) {
            device.swipe(
                device.displayWidth / 2,
                (device.displayHeight * 0.8f).toInt(),
                device.displayWidth / 2,
                (device.displayHeight * 0.3f).toInt(),
                24
            )
            pollPause(250)
            file = device.findObject(By.textStartsWith(probe))
            swipes++
        }
        step("picker: $probe found after $swipes swipes = ${file != null}")
        assertNotNull("the picker has to offer the file whose name starts with $probe ($name)", file)
        file.click()
        val back = device.wait(Until.hasObject(By.pkg("dev.musaed.app")), 20_000)
        step("picker: closed, app in front = $back")
    }

    private fun exportArtifacts() {
        val source = File(app.filesDir, "artifacts")
        val target = File(app.filesDir, "exports").apply { mkdirs() }
        source.listFiles()?.filter { it.isFile }?.forEach { file ->
            runCatching { file.copyTo(File(target, file.name), overwrite = true) }
        }
    }

    private fun goToNewChat() {
        val started = System.currentTimeMillis()
        var attempts = 0
        while (System.currentTimeMillis() - started < 90_000) {
            attempts++
            openDrawer()
            if (manualClock) compose.mainClock.advanceTimeBy(600)
            compose.waitForIdle()
            tapLast("محادثة جديدة")
            if (manualClock) compose.mainClock.advanceTimeBy(800)
            compose.waitForIdle()
            if (fieldCount() > 0) {
                step("new chat up after $attempts attempt(s)")
                return
            }
        }
        throw AssertionError("the composer never came up; on screen: " + screenText())
    }
}
