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
        log.put("driver", "uiautomator accessibility tree; no Compose")
        log.put("skill_deadline_ms", skillDeadlineMs)

        seedTheKey(key)
        importFinanceThroughTheImportScreen()

        for (skill in skills()) runOneSkill(skill)

        log.put("skills", skillResults)
        log.put("approvals", approvalsSeen)
        log.put("finished_at", System.currentTimeMillis())
        writeLog()
        exportArtifacts()

        assertTrue("the run has to leave a record of every skill", skillResults.length() == 8)
    }

    // ---------------------------------------------------------------- the key

    private fun seedTheKey(key: String) {
        Graph.settings.upsertKey(
            ApiKey(label = "مفتاح الاختبار", baseUrl = baseUrl, apiKey = key, model = model)
        )
        log.put("key_entry", "seeded through the settings store, not typed into the dialog")
        check(Graph.settings.settings.value.enabledKeys.any { it.apiKey == key }) {
            "the key was not accepted by the settings store"
        }
    }

    // ---------------------------------------------------------------- the import, through its screen

    private fun importFinanceThroughTheImportScreen() {
        step("open the import screen")
        openDrawerItem("استيراد من GitHub")
        awaitNode(By.textContains("github.com/owner/repo"), 20_000)

        step("type the repository")
        val field = awaitNode(By.clazz("android.widget.EditText"), 20_000)
        field.text = pluginUrl
        step("scan")
        clickText("افحص")

        // The review screen's own heading is the signal that the plan is ready: the word تثبيت
        // is already on the screen before the scan finishes.
        awaitNode(By.textContains("الفحص قبل التثبيت"), 240_000)
        shot("finance-review-top")
        swipeUp()
        shot("finance-review-lower")

        step("install")
        if (!clickTextScrolling("تثبيت")) {
            assertTrue("the install button has to be reachable", clickTextScrolling("تحديث"))
        }
        awaitState(180_000) { Graph.extensions.records.value.any { it.name == "finance" } }
        val record = Graph.extensions.records.value.first { it.name == "finance" }
        log.put("install_record", recordJson(record))
        shot("finance-installed")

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

        // The import screen's own back arrow pops it; the system back would finish the activity.
        step("back to the chat")
        clickDesc("رجوع")
        awaitNode(By.descContains("مرفق"), 30_000)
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
            Graph.fileRecords.all().forEach { Graph.fileRecords.delete(it.id) }
            Graph.artifacts.artifacts.value.forEach { Graph.artifacts.delete(it.id) }
            pendingFallback.clear()

            val attached = mutableListOf<String>()
            for (fixture in skill.fixtures) {
                if (attachThroughPicker(fixture)) attached += fixture
            }
            result.put("attached", JSONArray(attached))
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
            if (!sentDirectly) {
                val field = awaitNode(By.clazz("android.widget.EditText"), 20_000)
                field.text = typed
                result.put("skill_chip_in_composer",
                    awaitNodeOrNull(By.textContains("المهارة في الرسالة"), 10_000) != null)
            } else {
                result.put("skill_chip_in_composer", false)
            }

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
            shot("skill-${skill.token}-composer")

            val startedAt = System.currentTimeMillis()
            val artifactsBefore = Graph.artifacts.artifacts.value.map { it.id }.toSet()

            if (sentDirectly) {
                result.put("sent_via", "Graph.chat.send with the picker's own attachment reader")
                runBlocking { Graph.chat.send(typed, pendingFallback.toList()) }
            } else {
                result.put("sent_via", "composer send button")
                clickDesc("إرسال")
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

            shot("skill-${skill.token}-answer")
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
                Thread.sleep(300)
                continue
            }
            val messages = Graph.chat.messages.value
            val idle = Graph.chat.status.value is ChatStatus.Idle
            val streaming = messages.any { it.streaming }
            val answered = messages.any { it.role == ChatMessage.Role.ASSISTANT && it.content.isNotBlank() }
            if (idle && !streaming && answered) {
                Thread.sleep(800)
                if (!Graph.chat.messages.value.any { it.streaming } &&
                    Graph.chat.status.value is ChatStatus.Idle &&
                    Graph.chat.approval.value == null
                ) {
                    return TurnOutcome(settled = true, timedOut = false, approvals = approvals)
                }
            }
            Thread.sleep(200)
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

    private fun clickText(label: String): Boolean {
        val node = awaitNodeOrNull(By.textContains(label), 15_000) ?: return false
        node.click()
        Thread.sleep(300)
        return true
    }

    private fun clickDesc(desc: String): Boolean {
        val node = awaitNodeOrNull(By.descContains(desc), 15_000) ?: return false
        node.click()
        Thread.sleep(300)
        return true
    }

    /** Finds a label, scrolling the screen with real swipes when it is below the fold. */
    private fun clickTextScrolling(label: String): Boolean {
        device.findObject(By.text(label))?.let { node ->
            node.click()
            Thread.sleep(250)
            return true
        }
        repeat(6) {
            swipeUp()
            device.findObject(By.text(label))?.let { node ->
                node.click()
                Thread.sleep(250)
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
        Thread.sleep(250)
    }

    /**
     * Opens the drawer and taps one of its rows.
     *
     * The drawer icon is a Compose IconButton whose description is exactly "القائمة", but the
     * accessibility tree is built a moment after the first frame: run 49902607026 tapped before it
     * existed and then waited for a row that was never going to appear. Wait for the icon, click
     * it, and if the row is still not there, try the whole thing once more.
     */
    /**
     * Whether the drawer is open, asked of the tree the driver actually sees.
     *
     * The drawer's own search field and the scrim's close target are only in the accessibility tree
     * while it is open: Compose composes the drawer's rows even when it is closed, so asking Compose
     * would always answer yes.
     */
    private fun drawerIsOpen(): Boolean =
        device.findObject(By.textContains("بحث في المحادثات")) != null ||
            device.findObject(By.descContains("Close navigation menu")) != null

    /**
     * Opens the drawer and taps one of its rows.
     *
     * The first version clicked the icon and slept 600ms, and that sleep was the whole problem: on
     * this emulator the drawer's window reached the accessibility tree well after it, so the row
     * search ran against a closed drawer for its full twenty seconds, and the retry then looked for
     * an icon the drawer - now open - was covering. The run that left evidence shows both halves: no
     * drawer in the tree just after the click, and the drawer open with the row in it when the retry
     * gave up on the icon.
     *
     * So: wait for the drawer itself, never click the icon twice, and swipe inside the drawer when
     * the row is real but below the fold.
     */
    private fun openDrawerItem(label: String) {
        repeat(3) { attempt ->
            if (!drawerIsOpen()) {
                awaitNode(By.descContains("القائمة"), 20_000).click()
            }
            if (awaitStateQuietly(20_000) { drawerIsOpen() }) {
                var row = awaitNodeOrNull(By.textContains(label), 3_000)
                if (row == null) {
                    // Inside the drawer this time, not the screen underneath it.
                    swipeUp()
                    row = awaitNodeOrNull(By.textContains(label), 5_000)
                }
                if (row != null) {
                    row.click()
                    Thread.sleep(400)
                    return
                }
            }
            step("drawer: $label not there on attempt ${attempt + 1}, open=${drawerIsOpen()}")
        }
        failWithEvidence("drawer", "the drawer never offered $label")
    }

    /** Waits for a condition on the device without throwing, so the caller can say what it saw. */
    private fun awaitStateQuietly(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(200)
        }
        return condition()
    }

    private fun awaitState(timeoutMs: Long, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(200)
        }
        throw AssertionError("state never held within ${timeoutMs}ms")
    }

    private fun attachThroughPicker(stem: String): Boolean {
        step("picker: $stem")
        if (!clickDesc("مرفق")) return false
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
            Thread.sleep(500)
            return false
        }
        node.click()
        val back = device.wait(Until.hasObject(By.pkg("dev.musaed.app")), 20_000)
        step("picker: closed, app in front = $back")
        // The chip carries its own remove action, so it is there only once the file is attached.
        val attached = device.wait(Until.hasObject(By.descContains("شيل المرفق")), 30_000)
        step("picker: $stem attached=$attached")
        return attached
    }

    /** The picker's own path, called directly: the same ingestor, the same attachment reader. */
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

    private fun shot(name: String) {
        val file = File(screenshotsDir(), "$name.png")
        runCatching { device.takeScreenshot(file) }
            .onFailure { Log.i("MusaedShots", "no picture $name: ${it.message}") }
    }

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
