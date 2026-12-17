package dev.musaed.app

import android.util.Log
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.Artifact
import dev.musaed.app.data.Attachment
import dev.musaed.app.data.AttachmentReader
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatStatus
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.ToolCallEntry
import dev.musaed.app.data.ToolApproval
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
 * The finance add-on, used completely, on the build the user has.
 *
 * One turn per skill, eight skills, the real import screen, the real composer, the real provider.
 * The point is evidence rather than a claim: what the app selected, what it sent, what the model
 * did with the skill body, which tools ran, what files came out, and how long each took. Every
 * skill is wrapped so one failing cannot hide the other seven: the run writes its record after
 * each skill, and the assertions at the end are about the record being written, not about every
 * skill having passed. A skill that fails is a finding, not a reason to lose the rest.
 */
class FinanceSkillsLiveTest : AppUiTest() {

    override val startRoute: String? get() = null

    /** The composer, the import screen and the picker never settle on this emulator; the clock is ours. */
    override val manualClock: Boolean get() = true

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

    private val log = JSONObject()
    private val skillResults = JSONArray()
    private val approvalsSeen = JSONArray()

    override fun onBeforeLaunch() {
        skipOnboarding()
        // The workflow hands the run its own GitHub token. Without it the app scans github.com on
        // the 60-requests-an-hour anonymous budget, which a shared runner IP has usually spent:
        // run 49862168161 stopped on exactly that ("GitHub وقف الطلبات مؤقتًا").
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
        log.put("skill_deadline_ms", skillDeadlineMs)

        seedTheKey(key)
        importFinanceThroughTheUi()

        for (skill in skills()) {
            runOneSkill(skill)
        }

        log.put("skills", skillResults)
        log.put("approvals", approvalsSeen)
        log.put("finished_at", System.currentTimeMillis())
        writeLog()
        exportArtifacts()

        assertTrue("the run has to leave a record of every skill", skillResults.length() == 8)
    }

    // ---------------------------------------------------------------- the key

    /**
     * The key, seeded where the add-key dialog would have put it.
     *
     * The dialog itself is covered by KeysTest and by the live reconciliation test, which types
     * into it field by field; what this run is about is the eight skills, and a form that shifts
     * its fields when the model picker opens is not worth ten minutes of a run. The record says
     * plainly that the key was seeded rather than typed.
     */
    private fun seedTheKey(key: String) {
        Graph.settings.upsertKey(
            ApiKey(
                label = "مفتاح الاختبار",
                baseUrl = baseUrl,
                apiKey = key,
                model = model
            )
        )
        log.put("key_entry", "seeded through the settings store, not typed into the dialog")
        awaitTrue(20_000) { Graph.settings.settings.value.enabledKeys.any { it.apiKey == key } }
    }

    // ---------------------------------------------------------------- the import, through its screen

    private fun importFinanceThroughTheUi() {
        step("import screen")
        drawer("استيراد من GitHub")
        waitForText("github.com/owner/repo")
        typeIntoField(0, pluginUrl)
        step("scan the repository")
        tap("افحص")
        // "التثبيت" appears in the section heading as soon as the screen opens, so the signal that
        // the plan is ready is the heading the plan itself adds, not the word تثبيت.
        waitForText("الفحص قبل التثبيت", 240_000)

        // What the review screen says, as a person would read it: a picture and the text itself.
        shoot("finance-review-top")
        log.put("review_screen_text_top", screenText())
        runCatching { scrollToText("الأذونات") || scrollToText("ملفات") || scrollToText("المهارات") }
        shoot("finance-review-lower")
        log.put("review_screen_text_lower", screenText())

        step("install")
        // Through the device, not through Compose: the install button is the last item of a long
        // list, and performScrollToNode waits for an idle the scan screen never reaches (run
        // 49842637034 sat there until the runner's own 80 minute ceiling).
        if (!clickOnDevice("تثبيت")) assertTrue("the install button has to be reachable", clickOnDevice("تحديث"))
        awaitTrue(180_000) { Graph.extensions.records.value.any { it.name == "finance" } }
        val record = Graph.extensions.records.value.first { it.name == "finance" }
        log.put("install_record", recordJson(record))
        shoot("finance-installed")
        // Back from the import screen closes the activity (the base class says the same about
        // settings), and with it the Compose hierarchy: run 49881631655 installed the plugin and
        // then failed all eight skills with "No compose hierarchies found in the app". The app is
        // restarted on the chat instead, which keeps what is on disk and gives the run a composer.
        relaunchOnTheChat()

        // The eight skill bodies the app now holds, so the table can say what was on the device.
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

    private fun skills(): List<SkillRun> = listOf(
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

    private fun runOneSkill(skill: SkillRun) {
        val result = JSONObject()
            .put("token", skill.token)
            .put("title", skill.title)
            .put("fixtures", JSONArray(skill.fixtures))
            .put("prompt", skill.prompt)
        step("=== skill: ${skill.token}")
        try {
            Graph.chat.newChat()
            // The composer has to be the thing on screen, or the next tap lands on another screen.
            if (!hasDesc("مرفق")) relaunchOnTheChat()
            // Only this skill's files may be in the run's inputs/.
            Graph.fileRecords.all().forEach { Graph.fileRecords.delete(it.id) }
            Graph.artifacts.artifacts.value.forEach { Graph.artifacts.delete(it.id) }

            val attached = mutableListOf<String>()
            for (fixture in skill.fixtures) {
                if (attachThroughPicker(fixture)) attached += fixture
            }
            result.put("attached", JSONArray(attached))

            // The picker is another app, and when it refuses a file the same ingestor it uses
            // still gets the file in: the turn then goes out through the repository with the
            // attachment the picker would have built. Recorded, never passed off as the picker.
            var sentDirectly = false
            if (attached.size != skill.fixtures.size) {
                attached.clear()
                for (fixture in skill.fixtures) {
                    if (attachDirectly(fixture)) attached += fixture
                }
                sentDirectly = attached.size == skill.fixtures.size
                result.put("attached_via", "ingestor (picker refused)")
            } else {
                result.put("attached_via", "system picker")
            }
            result.put("attached_final", JSONArray(attached))

            val typed = "/${skill.token} ${skill.prompt}"
            if (!sentDirectly) typeIntoField(0, typed)
            val chip = runCatching {
                awaitTrue(20_000) { hasText("المهارة في الرسالة: ${skill.token}") }
                true
            }.getOrDefault(false)
            result.put("skill_chip_in_composer", chip)

            val selected = Graph.chat.selectedSkill.value
            result.put("selected_skill", selected?.name ?: "")
            val body = selected?.let { Graph.chat.skillBody(it) }
            result.put("skill_body_chars", body?.length ?: -1)
            // What the send path will actually put in front of the model, built the same way.
            val systemPrompt = Graph.chat.buildSystemPrompt(
                userText = skill.prompt,
                mentionedSkill = skill.token,
                selectedSkill = selected
            )
            result.put("system_prompt_chars", systemPrompt.length)
            result.put("system_prompt_has_skill_block", systemPrompt.contains("## Skill: ${skill.token}"))

            shoot("skill-${skill.token}-composer")

            val startedAt = System.currentTimeMillis()
            val artifactsBefore = Graph.artifacts.artifacts.value.map { it.id }.toSet()
            val auditBefore = Graph.audit.entries.value.size

            if (sentDirectly) {
                result.put("sent_via", "Graph.chat.send with the picker's own attachment reader")
                runBlocking { Graph.chat.send(typed, pendingFallback.toList()) }
                pendingFallback.clear()
            } else {
                result.put("sent_via", "composer send button")
                tapDesc("إرسال")
            }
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
            val errors = Graph.chat.messages.value.mapNotNull { it.error }.filter { it.isNotBlank() }
            result.put("errors", JSONArray(errors))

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

            val audit = Graph.audit.entries.value
                .filter { it.at >= startedAt }
                .sortedBy { it.at }
            result.put("audit", auditJson(audit))

            val produced = Graph.artifacts.artifacts.value.filter { it.id !in artifactsBefore }
            result.put("artifacts", artifactsJson(produced))
            result.put("audit_rows_before", auditBefore)

            // A picture is evidence only if it shows the thing it is named after. On 03e2524 all
            // three shots of this run were the same frame - the app's "add an API key" empty
            // state - because the run drives Graph directly and never puts the conversation on
            // screen. The chat is opened and the answer is looked for before the shutter.
            val chatVisible = runCatching {
                Graph.chat.currentId.value?.let { id -> compose.runOnIdle { Graph.chat.openChat(id) } }
                answer?.content?.take(30)?.let { awaitTrue(20_000) { hasText(it) } }
                true
            }.getOrDefault(false)
            result.put("shot_shows_answer", chatVisible)
            shoot("skill-${skill.token}-answer")
            result.put("ok", true)
        } catch (e: Throwable) {
            result.put("ok", false)
            result.put("failure", "${e.javaClass.simpleName}: ${e.message}")
            Log.e("MusaedFinance", "skill ${skill.token} failed", e)
            runCatching { shoot("skill-${skill.token}-failed") }
        }
        skillResults.put(result)
        log.put("skills", skillResults)
        writeLog()
        step("=== done: ${skill.token} ok=${result.optBoolean("ok")}")
    }

    private data class TurnOutcome(val settled: Boolean, val timedOut: Boolean, val approvals: Int)

    /**
     * Waits for the app's own state, not for a sleep. An approval card suspends the turn, so the
     * wait answers it the way the user does: the first time for a tool, "always", and after that
     * the card should not come back.
     */
    private fun waitForTurn(deadline: Long): TurnOutcome {
        var approvals = 0
        val alwaysAllowed = mutableSetOf<String>()
        while (System.currentTimeMillis() < deadline) {
            compose.mainClock.advanceTimeBy(100)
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
                // The card is the newest item of the message list, so it can be above the fold:
                // scroll to the label before tapping it, the way a thumb would.
                if (alwaysAllowed.add(key)) {
                    if (!clickOnDevice("السماح دايماً")) clickOnDevice("السماح مرة")
                } else {
                    clickOnDevice("السماح مرة")
                }
                pollPause(300)
                continue
            }
            val messages = Graph.chat.messages.value
            val idle = Graph.chat.status.value is ChatStatus.Idle
            val streaming = messages.any { it.streaming }
            val answered = messages.any { it.role == ChatMessage.Role.ASSISTANT && it.content.isNotBlank() }
            if (idle && !streaming && answered) {
                // One more beat: a second round can start right after the first answer lands.
                pollPause(600)
                val still = Graph.chat.messages.value
                if (!still.any { it.streaming } && Graph.chat.status.value is ChatStatus.Idle &&
                    Graph.chat.approval.value == null
                ) {
                    return TurnOutcome(settled = true, timedOut = false, approvals = approvals)
                }
            }
            pollPause(150)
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

    // ---------------------------------------------------------------- files

    private fun attachThroughPicker(stem: String): Boolean {
        step("picker: $stem")
        tapDesc("مرفق")
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.wait(Until.hasObject(By.pkg("com.android.documentsui")), 20_000)
        var found = device.wait(Until.hasObject(By.textContains(stem)), 8_000)
        if (!found) {
            val downloads = device.findObject(By.text("Downloads"))
                ?: device.findObject(By.descContains("Show roots"))
            downloads?.click()
            found = device.wait(Until.hasObject(By.textContains(stem)), 10_000)
        }
        var node = device.findObject(By.textContains(stem))
        var guard = 0
        while (node == null && guard < 12) {
            device.findObject(By.scrollable(true))?.scroll(Direction.DOWN, 1.0f)
            node = device.findObject(By.textContains(stem))
            guard++
        }
        if (node == null) {
            step("picker: $stem not offered")
            device.pressBack()
            settle()
            return false
        }
        node.click()
        device.wait(Until.hasObject(By.pkg("dev.musaed.app")), 20_000)
        // The chip carries its own remove action, so it is on screen only once the file is in.
        val attached = runCatching {
            awaitTrue(30_000) { hasDesc("شيل المرفق") }
            true
        }.getOrDefault(false)
        step("picker: $stem attached=$attached")
        return attached
    }

    /** The picker's own path, called directly: the same ingestor, the same attachment reader. */
    private fun attachDirectly(stem: String): Boolean = runCatching {
        val testContext = InstrumentationRegistry.getInstrumentation().context
        val name = "$stem.xlsx"
        val record: FileRecord = Graph.ingest.ingest(name) { testContext.assets.open("finance/$name") }
        val attachment: Attachment = AttachmentReader.from(record)
        pendingFallback += attachment
        step("fallback attach: $name ${record.status}")
        record.isReady
    }.getOrDefault(false)

    private val pendingFallback = mutableListOf<Attachment>()

    // ---------------------------------------------------------------- output

    /**
     * Taps a label through the accessibility tree, scrolling with real swipes if it is not on
     * screen. No Compose synchronization: a screen that animates forever (the scan spinner is one)
     * never reports idle, and the Compose scroll helpers wait for exactly that.
     */
    /** Starts the app again on the chat screen, keeping everything it has on disk. */
    private fun relaunchOnTheChat() {
        scenario.close()
        scenario = ActivityScenario.launch(
            android.content.Intent(app, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        if (manualClock) {
            compose.mainClock.autoAdvance = false
            compose.mainClock.advanceTimeBy(1_000)
        }
        awaitTrue(40_000) { hasDesc("مرفق") }
    }

    private fun clickOnDevice(label: String): Boolean {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.findObject(By.text(label))?.let { node ->
            node.click()
            settle()
            return true
        }
        repeat(5) {
            device.swipe(
                device.displayWidth / 2, (device.displayHeight * 0.75).toInt(),
                device.displayWidth / 2, (device.displayHeight * 0.25).toInt(), 15
            )
            pollPause(250)
            device.findObject(By.text(label))?.let { node ->
                node.click()
                settle()
                return true
            }
        }
        return false
    }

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

    private fun writeLog() {
        runCatching { File(exportsDir(), "finance-skills-log.json").writeText(log.toString(2)) }
    }

    private fun exportArtifacts() {
        val source = File(app.filesDir, "artifacts")
        val target = exportsDir()
        source.listFiles()?.filter { it.isFile }?.forEach { file ->
            runCatching { file.copyTo(File(target, file.name), overwrite = true) }
        }
    }

    private fun step(name: String) = Log.i("MusaedFinance", "step: $name")
}
