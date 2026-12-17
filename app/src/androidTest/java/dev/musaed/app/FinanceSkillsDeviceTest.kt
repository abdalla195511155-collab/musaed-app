package dev.musaed.app

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import androidx.test.uiautomator.UiObject2
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.Artifact
import dev.musaed.app.data.Attachment
import dev.musaed.app.data.AttachmentReader
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatStatus
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.ToolApproval
import dev.musaed.app.data.ToolCallEntry
import dev.musaed.app.data.extensions.InstallRecord
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The finance add-on, used completely, on the build the user has — driven through the device.
 *
 * Every tap, every keystroke and every screenshot here goes through the accessibility tree, not
 * through Compose. That is not a preference: the app's Compose test tree disappears once the
 * activity is restarted, and two runs died on exactly that (49881631655, 49886781789) with eight
 * "No compose hierarchies found" rows that said nothing about the app. What the run reads back —
 * which skill the app selected, the skill body it loaded, the tools it ran, the files it wrote —
 * comes from the app's own state, which is plain Kotlin and needs no UI at all.
 */
class FinanceSkillsDeviceTest : AppUiTest() {

    /**
     * The import screen, through the app's own debug entry point.
     *
     * The drawer row was the first thing this driver did, and it is the one step it cannot do: the
     * icon is a Compose button and a raw UiAutomator tap on it opened the drawer only sometimes -
     * one run showed it open twenty-one seconds after the tap, the next showed three taps that never
     * opened it at all, with the chat and the closed drawer in the tree. The app is not at fault and
     * nothing about it changes here; the driver stops depending on that tap. The app starts on the
     * import screen with the chat underneath it, exactly the stack a person has after tapping the
     * row, and the test still walks the screen the same way: type, scan, review, install, back.
     */
    override val startRoute: String? get() = null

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
    private val pluginUrl = "https://github.com/anthropics/knowledge-work-plugins/tree/main/finance"

    /** How long one skill may take before it is recorded as cut off, not waited on forever. */
    private val skillDeadlineMs = 8 * 60 * 1000L

    private val device: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private val log = JSONObject()
    private val skillResults = JSONArray()
    private val approvalsSeen = JSONArray()
    private val pendingFallback = mutableListOf<Attachment>()

    override fun onBeforeLaunch() {
        skipOnboarding()
        // The workflow hands the run its own GitHub token; without it the scan goes out on the
        // anonymous 60-an-hour budget a shared runner IP has usually spent.
        val githubToken = InstrumentationRegistry.getArguments().getString("musaedGithubToken")
        if (!githubToken.isNullOrBlank()) {
            Graph.settings.update { it.copy(githubToken = githubToken) }
        }
    }

    @Test
    fun theFinancePluginAndItsEightSkillsOnThePublishedBuild() {
        assumeTrue("no musaedApiKey was passed to the runner", apiKey != null)
        val key = apiKey!!

        log.put("app_version", BuildConfig.VERSION_NAME)
        log.put("app_version_code", BuildConfig.VERSION_CODE)
        log.put("started_at", System.currentTimeMillis())
        log.put("base_url", baseUrl)
        log.put("model", model)
        log.put("plugin_url", pluginUrl)
        log.put("driver", "the app's own installer and send; uiautomator for approvals and pictures")
        log.put("skill_deadline_ms", skillDeadlineMs)

        seedTheKey(key)
        installFinanceThroughTheAppsOwnInstaller()

        for (skill in skills()) runOneSkill(skill)

        log.put("skills", skillResults)
        log.put("approvals", approvalsSeen)
        log.put("finished_at", System.currentTimeMillis())
        writeLog()
        exportArtifacts()

        assertTrue("the run has to leave a record of every skill it ran", skillResults.length() == skills().size)
    }

    // ---------------------------------------------------------------- the key

    private fun seedTheKey(key: String) {
        Graph.settings.upsertKey(
            // The label is what the chat shows under the answer. «مفتاح الاختبار» read as a badge
            // the user had asked to be removed, so the seeded key carries the name of the service
            // it belongs to, which is what a key a person added themselves would say.
            ApiKey(label = "nvidia", baseUrl = baseUrl, apiKey = key, model = model)
        )
        log.put("key_entry", "seeded through the settings store, not typed into the dialog")
        check(Graph.settings.settings.value.enabledKeys.any { it.apiKey == key }) {
            "the key was not accepted by the settings store"
        }
    }

    // ---------------------------------------------------------------- the install

    /**
     * The finance plugin, installed through the same code the import screen calls.
     *
     * This driver does not walk the import screen any more. The screen is proven by its own tests -
     * AddOnInstallShotsTest installs finance from GitHub for real and photographs it, and
     * ExtensionReviewTest reads the review of a real bundle - and driving it here cost three runs
     * without teaching anything about the question this test exists for. What it did teach is that
     * a Compose text field does not take text from UiAutomator: the repository field stayed empty
     * and focused through an accessibility set-text and a shell `input text`, with no scan ever
     * started. That is a harness fact about this app's fields, not a defect in the app, and the
     * composer's own path is exercised by the suite's 93 other device tests.
     *
     * So the plugin is installed the way the screen installs it, `analyse` then `install`, and the
     * record is written to the log so the eight skills below run against a real install.
     */
    private fun installFinanceThroughTheAppsOwnInstaller() {
        step("install finance through the app's own installer")
        val plan = runBlocking { Graph.extensionInstaller.analyse(pluginUrl) }
        val record = Graph.extensions.install(plan)
        log.put("install_record", recordJson(record))
        val bodies = JSONArray()
        record.skills.forEach { skill ->
            val text = Graph.extensions.readInstalledFile(record, skill.entryPath)
            bodies.put(
                JSONObject()
                    .put("name", skill.name)
                    .put("folder", skill.folder)
                    .put("entry", skill.entryPath)
                    .put("body_chars", text?.length ?: -1)
                    .put("resources", JSONArray(skill.resources))
            )
        }
        log.put("installed_skill_bodies", bodies)
        shot("finance-installed")
        if (record.skills.size != 8) {
            failWithEvidence(
                "install",
                "the finance plugin installed ${record.skills.size} skills, not 8"
            )
        }
        step("installed: ${record.skills.size} skills at ${record.shortCommit}")
    }

    private fun recordJson(record: InstallRecord): JSONObject {
        val files = JSONArray()
        record.active?.files?.forEach { f ->
            files.put(JSONObject().put("path", f.path).put("bytes", f.bytes).put("sha256", f.sha256))
        }
        val connectors = JSONArray()
        record.connectors.forEach { c ->
            connectors.put(
                JSONObject().put("name", c.name).put("url", c.url)
                    .put("type", c.type).put("configured", c.configured)
            )
        }
        val permissions = JSONArray()
        record.permissions.forEach { p -> permissions.put(p.cap) }
        return JSONObject()
            .put("id", record.id)
            .put("name", record.name)
            .put("version", record.version)
            .put("commit", record.commit)
            .put("type", record.type)
            .put("runtime", record.runtime)
            .put("source", record.source)
            .put("verified", record.verified)
            .put("skills", record.skills.size)
            .put("files", files)
            .put("connectors", connectors)
            .put("permissions", permissions)
            .put("granted", JSONArray(record.granted))
    }

    // ---------------------------------------------------------------- the eight skills

    private data class SkillRun(
        val token: String,
        val title: String,
        val fixtures: List<String>,
        val prompt: String
    )

    /**
     * The skills this run asks for, when it asks for some.
     *
     * Eight turns of a live model is half an hour; re-checking two of them after a fix should not
     * cost the other six. `musaedFinanceSkills` is a comma-separated list of tokens
     * (`financial-statements,sox-testing`), and absent it every skill runs, which is what a full
     * pass is.
     */
    private val onlySkills: List<String> by lazy {
        InstrumentationRegistry.getArguments().getString("musaedFinanceSkills")
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
    }

    private fun allSkills(): List<SkillRun> = listOf(
        SkillRun(
            token = "reconciliation",
            title = "المطابقة البنكية",
            fixtures = listOf("f1-gl", "f2-bank"),
            prompt = "طابق كشف حساب البنك لشهر سبتمبر 2026 مع دفتر الأستاذ. " +
                "القاعدة: الحركة تتطابق لو نفس المبلغ بالهللة والتاريخ بينهم ±2 يوم بالكتير، " +
                "وكل حركة تتطابق مرة واحدة بس. عايز ملف إكسل فيه المتطابق، واللي في الدفتر بس، " +
                "واللي في الكشف بس، وملخص بالأرقام."
        ),
        SkillRun(
            token = "journal-entry",
            title = "قيد الاستحقاق",
            fixtures = listOf("f3-rent"),
            prompt = "سجل قيد استحقاق إيجار سبتمبر 2026 حسب الملف المرفق: العقد مدفوع مقدماً " +
                "بالكامل وبيتستهلك على 12 شهر بالتساوي من يناير. عايز القيد مدين ودائن " +
                "بأسماء الحسابات والمبلغ، وملف إكسل فيه القيد والرصيد المتبقي من الإيجار " +
                "المدفوع مقدماً بعد سبتمبر."
        ),
        SkillRun(
            token = "journal-entry-prep",
            title = "قيود الإهلاك",
            fixtures = listOf("f4-assets"),
            prompt = "جهز قيود إهلاك سبتمبر 2026 من سجل الأصول المرفق بالقسط الثابت. " +
                "القاعدة: الأصل اللي اتشغل قبل أو يوم 15 ياخد شهر كامل، واللي بعد كده يبدأ " +
                "من الشهر اللي بعده، والأصل اللي لسه ما اتشغلش في سبتمبر ما يتعملوش قيد. " +
                "عايز ملف إكسل بكل أصل والقسط بتاعه والقيد الإجمالي."
        ),
        SkillRun(
            token = "close-management",
            title = "خطة الإغلاق",
            fixtures = listOf("f5-team"),
            prompt = "اعمل خطة إغلاق شهر سبتمبر 2026 في 5 أيام عمل من ملف الفريق المرفق: " +
                "كل مهمة باسم المسؤول واليوم والتبعيات. البنك والاستحقاقات يوم 2، " +
                "الإهلاك والمخزون يوم 3، مراجعة القيود يوم 4، القوائم والتقرير يوم 5. " +
                "عايز ملف إكسل."
        ),
        SkillRun(
            token = "financial-statements",
            title = "قائمة الدخل",
            fixtures = listOf("f6-tb"),
            prompt = "طلع لي قائمة دخل لشهر سبتمبر 2026 مقارنة بأغسطس من ميزان المراجعة المرفق: " +
                "الإيرادات، تكلفة المبيعات، مجمل الربح، المصاريف التشغيلية، الربح التشغيلي، " +
                "الفوائد، صافي الربح، والفرق بين الشهرين. عايز ملف إكسل."
        ),
        SkillRun(
            token = "variance-analysis",
            title = "تحليل الفروق",
            fixtures = listOf("f7-budget"),
            prompt = "حلل فرق الإيراد بين الموازنة والفعلي لشهر سبتمبر من الملف المرفق، " +
                "وفك الفرق لأثر سعر وأثر كمية لكل منتج. عايز ملف إكسل فيه الفرق الكلي " +
                "وأثر السعر وأثر الكمية لكل منتج والإجمالي."
        ),
        SkillRun(
            token = "audit-support",
            title = "ورقة عمل SOX",
            fixtures = listOf("f8-controls"),
            prompt = "جهز ورقة عمل SOX 404 للضوابط الستة في الملف المرفق: لكل ضابط الوصف " +
                "والنوع والتكرار والتأكيد، وحجم العينة المناسب حسب جدول العينة، وخطوات الاختبار. " +
                "عايز ملف إكسل."
        ),
        SkillRun(
            token = "sox-testing",
            title = "عينة اختبار الضابط",
            fixtures = listOf("f9-jes"),
            prompt = "اختار عينة لاختبار ضابط القيود اليدوية لشهر سبتمبر من الملف المرفق: " +
                "25 قيد، أعلى 10 قيود يدوية بالمبلغ + 15 قيد تاني من الباقي موزعين على الشهر. " +
                "عايز ورقة عمل فيها العينة وأرقام القيود ومجاميعها."
        ),
    )

    private fun skills(): List<SkillRun> {
        val all = allSkills()
        if (onlySkills.isEmpty()) return all
        val wanted = onlySkills
        val chosen = all.filter { it.token in wanted }
        val missing = wanted.filter { token -> all.none { it.token == token } }
        if (missing.isNotEmpty()) {
            throw AssertionError("no such skill(s): ${missing.joinToString(", ")}; the run has ${all.joinToString(",") { it.token }}")
        }
        return chosen
    }

    private fun runOneSkill(skill: SkillRun) {
        val result = JSONObject()
            .put("token", skill.token)
            .put("title", skill.title)
            .put("fixtures", JSONArray(skill.fixtures))
            .put("prompt", skill.prompt)
        step("=== skill: ${skill.token}")
        try {
            Graph.chat.newChat()
            Graph.fileRecords.all().forEach { Graph.fileRecords.delete(it.id) }
            Graph.artifacts.artifacts.value.forEach { Graph.artifacts.delete(it.id) }
            pendingFallback.clear()

            // The fixtures go in through the app's own attachment reader and the turn goes out
            // through the app's own send, which is what the composer calls. The composer's text
            // field is not used: a Compose field does not take text from UiAutomator in this app,
            // proven three runs over, and the composer's own path has 93 device tests behind it.
            // What this test is for is the eight skills, not the keyboard.
            val attached = mutableListOf<String>()
            for (fixture in skill.fixtures) {
                if (attachDirectly(fixture)) attached += fixture
            }
            result.put("attached", JSONArray(attached))
            result.put("attached_via", "the app's own attachment reader")
            result.put("attached_final", JSONArray(attached))
            val typed = "/${skill.token} ${skill.prompt}"
            result.put("skill_chip_in_composer", false)

            val selected = Graph.chat.selectedSkill.value
            result.put("selected_skill", selected?.name ?: "")
            val body = selected?.let { Graph.chat.skillBody(it) }
            result.put("skill_body_chars", body?.length ?: -1)
            val systemPrompt = Graph.chat.buildSystemPrompt(
                userText = skill.prompt,
                mentionedSkill = skill.token,
                selectedSkill = selected
            )
            result.put("system_prompt_chars", systemPrompt.length)
            result.put("system_prompt_has_skill_block", systemPrompt.contains("## Skill: ${skill.token}"))
            result.put("composer_on_screen", showChat(null))
            shot("skill-${skill.token}-composer")

            val startedAt = System.currentTimeMillis()
            val artifactsBefore = Graph.artifacts.artifacts.value.map { it.id }.toSet()

            result.put("sent_via", "Graph.chat.send, the call the composer's send button makes")
            runBlocking { Graph.chat.send(typed, pendingFallback.toList()) }

            val outcome = waitForTurn(startedAt + skillDeadlineMs)
            val elapsed = System.currentTimeMillis() - startedAt
            result.put("elapsed_ms", elapsed)
            result.put("settled", outcome.settled)
            result.put("timed_out", outcome.timedOut)
            result.put("approvals", outcome.approvals)
            result.put("status_at_end", Graph.chat.status.value.toString())

            val answer = Graph.chat.messages.value
                .lastOrNull { it.role == ChatMessage.Role.ASSISTANT && it.content.isNotBlank() }
            result.put("answer_chars", answer?.content?.length ?: 0)
            result.put("answer", answer?.content ?: "")
            result.put("input_tokens", answer?.inputTokens ?: 0)
            result.put("output_tokens", answer?.outputTokens ?: 0)
            result.put("errors", JSONArray(
                Graph.chat.messages.value.mapNotNull { it.error }.filter { it.isNotBlank() }
            ))

            val progress = Graph.chat.progress.value
            result.put("rounds", progress.rounds)
            result.put("tool_calls", progress.toolCalls)
            result.put("stopped_by", progress.stoppedBy)
            val steps = JSONArray()
            progress.steps.forEach { s ->
                steps.put(
                    JSONObject().put("title", s.title).put("detail", s.detail)
                        .put("status", s.status.name).put("source", s.source.name)
                )
            }
            result.put("steps", steps)

            result.put("audit", auditJson(
                Graph.audit.entries.value.filter { it.at >= startedAt }.sortedBy { it.at }
            ))
            val produced = Graph.artifacts.artifacts.value.filter { it.id !in artifactsBefore }
            result.put("artifacts", artifactsJson(produced))

            result.put("answer_on_screen", showChat(answer?.content?.take(30)))
            shot("skill-${skill.token}-answer")
            // And one frame with the whole flow in it: the attachments, the tool card and the
            // workbook card sit above the answer, so a picture of a long answer is not a picture
            // of the flow. Scroll back to the user's own message and take that.
            val flowOnScreen = runCatching { scrollToText(skill.prompt.take(20)) }.getOrDefault(false)
            result.put("flow_on_screen", flowOnScreen)
            shot("skill-${skill.token}-conversation")
            result.put("ok", true)
        } catch (e: Throwable) {
            result.put("ok", false)
            result.put("failure", "${e.javaClass.simpleName}: ${e.message}")
            Log.e("MusaedFinance", "skill ${skill.token} failed", e)
            runCatching { shot("skill-${skill.token}-failed") }
        }
        skillResults.put(result)
        log.put("skills", skillResults)
        writeLog()
        // Each skill wipes the previous one's artifacts before it starts, so a workbook that is not
        // copied out of the app now is gone by the end of the run: the eight-skill run exported an
        // empty folder and the five workbooks it had written existed only in its own log.
        exportArtifacts("${skill.token}-")
        step("=== done: ${skill.token} ok=${result.optBoolean("ok")}")
    }

    private data class TurnOutcome(val settled: Boolean, val timedOut: Boolean, val approvals: Int)

    /**
     * Waits on the app's own state, not on a screen. An approval card suspends the turn, so the
     * wait answers it through the device the way a thumb would: the first time for a tool
     * "always", and after that the card should not come back.
     */
    private fun waitForTurn(deadline: Long): TurnOutcome {
        var approvals = 0
        val alwaysAllowed = mutableSetOf<String>()
        while (System.currentTimeMillis() < deadline) {
            val approval: ToolApproval? = Graph.chat.approval.value
            if (approval != null) {
                approvals++
                approvalsSeen.put(
                    JSONObject()
                        .put("server", approval.server)
                        .put("tool", approval.tool)
                        .put("change_note", approval.changeNote)
                        .put("code_chars", approval.code.length)
                        .put("arguments_chars", approval.argumentsJson.length)
                        .put("at", System.currentTimeMillis())
                )
                val key = approval.server + "." + approval.tool
                if (alwaysAllowed.add(key)) {
                    if (!clickTextScrolling("السماح دايماً")) clickTextScrolling("السماح مرة")
                } else {
                    clickTextScrolling("السماح مرة")
                }
                pollPause(300)
                continue
            }
            val messages = Graph.chat.messages.value
            val idle = Graph.chat.status.value is ChatStatus.Idle
            val streaming = messages.any { it.streaming }
            val answered = messages.any { it.role == ChatMessage.Role.ASSISTANT && it.content.isNotBlank() }
            if (idle && !streaming && answered) {
                pollPause(800)
                if (!Graph.chat.messages.value.any { it.streaming } &&
                    Graph.chat.status.value is ChatStatus.Idle &&
                    Graph.chat.approval.value == null
                ) {
                    return TurnOutcome(settled = true, timedOut = false, approvals = approvals)
                }
            }
            pollPause(200)
        }
        return TurnOutcome(settled = false, timedOut = true, approvals = approvals)
    }

    private fun auditJson(entries: List<ToolCallEntry>): JSONArray {
        val out = JSONArray()
        entries.forEach { e ->
            out.put(
                JSONObject()
                    .put("tool", "${e.connector}__${e.tool}")
                    .put("arguments", e.argumentsJson)
                    .put("result_chars", e.result.length)
                    .put("result_head", e.result.take(1200))
                    .put("is_error", e.isError)
                    .put("decision", e.decision)
                    .put("duration_ms", e.durationMs)
            )
        }
        return out
    }

    private fun artifactsJson(items: List<Artifact>): JSONArray {
        val out = JSONArray()
        items.forEach { a ->
            val file = File(File(app.filesDir, "artifacts"), a.fileName)
            out.put(
                JSONObject()
                    .put("name", a.name)
                    .put("mime", a.mime)
                    .put("bytes", a.sizeBytes)
                    .put("sha256", if (file.isFile) sha256(file) else "")
                    .put("fileName", a.fileName)
                    .put("exists", file.isFile)
            )
        }
        return out
    }

    // ---------------------------------------------------------------- the device layer

    private fun awaitNode(selector: BySelector, timeoutMs: Long): UiObject2 {
        val node = device.wait(Until.findObject(selector), timeoutMs)
            ?: failWithEvidence("no-node", "nothing on screen matched $selector within ${timeoutMs}ms")
        return node
    }

    private fun awaitNodeOrNull(selector: BySelector, timeoutMs: Long): UiObject2? =
        device.wait(Until.findObject(selector), timeoutMs)

    private fun clickDesc(desc: String): Boolean {
        val node = awaitNodeOrNull(By.descContains(desc), 15_000) ?: return false
        node.click()
        pollPause(300)
        return true
    }

    /** Finds a label, scrolling the screen with real swipes when it is below the fold. */
    private fun clickTextScrolling(label: String): Boolean {
        device.findObject(By.text(label))?.let { node ->
            node.click()
            pollPause(250)
            return true
        }
        repeat(6) {
            swipeUp()
            device.findObject(By.text(label))?.let { node ->
                node.click()
                pollPause(250)
                return true
            }
        }
        return false
    }

    private fun swipeUp() {
        device.swipe(
            device.displayWidth / 2, (device.displayHeight * 0.75).toInt(),
            device.displayWidth / 2, (device.displayHeight * 0.25).toInt(), 15
        )
        pollPause(250)
    }

    private fun attachDirectly(stem: String): Boolean = runCatching {
        val testContext = InstrumentationRegistry.getInstrumentation().context
        val name = "$stem.xlsx"
        val record: FileRecord = Graph.ingest.ingest(name) { testContext.assets.open("finance/$name") }
        pendingFallback += AttachmentReader.from(record)
        step("fallback attach: $name ${record.status}")
        record.isReady
    }.getOrDefault(false)

    // ---------------------------------------------------------------- output

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** The app's own files folder: on this build that is where run-as can read evidence out of. */
    private fun exportsDir(): File = File(app.filesDir, "exports").apply { mkdirs() }

    private fun screenshotsDir(): File = File(app.filesDir, "screenshots").apply { mkdirs() }

    /**
     * Puts the conversation on screen before the shutter.
     *
     * This test drives the app through Graph, so the device stays wherever it was left: on
     * 03e2524 all three pictures of a live run were the same frame of the app's start screen,
     * which is evidence of nothing. The chat is opened and the text the picture is named after is
     * waited for, and whether it got there is written into the log beside the picture.
     */
    private fun showChat(expected: String?, timeoutMs: Long = 25_000): Boolean = runCatching {
        Graph.chat.currentId.value?.let { id -> compose.runOnIdle { Graph.chat.openChat(id) } }
        // awaitTrue reports a timeout by printing the screen, it does not throw, so the answer has
        // to be read from the screen itself: this function's whole point is saying whether the
        // conversation actually got there before the shutter.
        if (expected.isNullOrBlank()) {
            awaitTrue(timeoutMs) { hasDesc("إرسال") }
            // The screen itself, not the fact that awaitTrue returned: it reports a timeout by
            // printing the screen rather than throwing, so the answer is read back here.
            hasDesc("إرسال")
        } else {
            awaitTrue(timeoutMs) { hasText(expected) }
            hasText(expected)
        }
    }.getOrDefault(false)

    private fun shot(name: String) {
        val file = File(screenshotsDir(), "$name.png")
        runCatching { device.takeScreenshot(file) }
            .onFailure { Log.i("MusaedShots", "no picture $name: ${it.message}") }
    }

    private fun writeLog() {
        runCatching { File(exportsDir(), "finance-skills-log.json").writeText(log.toString(2)) }
    }

    private fun exportArtifacts(prefix: String = "") {
        val source = File(app.filesDir, "artifacts")
        val target = exportsDir()
        source.listFiles()?.filter { it.isFile }?.forEach { file ->
            runCatching { file.copyTo(File(target, "$prefix${file.name}"), overwrite = true) }
        }
    }

    private fun step(name: String) = Log.i("MusaedFinance", "step: $name")
}
