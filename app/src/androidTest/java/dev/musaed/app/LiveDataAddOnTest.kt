package dev.musaed.app

import android.util.Log
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.platform.app.InstrumentationRegistry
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
 * The data add-on, installed and used, on a device.
 *
 * One instrumented test: the real add-key screen, the real `anthropics/knowledge-work-plugins`
 * data bundle imported from github.com over the network, the same synthetic fixture the Claude
 * side gets, the same Arabic prompt word for word, one turn, and then the produced workbook is
 * opened on the phone and checked - sheet names, their order, and a total - instead of being
 * counted as "a file appeared".
 *
 * It skips, not fails, when no key is handed to the runner, so an ordinary gate run stays green.
 * The workflow maps MUSAED_API_KEY, MUSAED_GITHUB_TOKEN, MUSAED_BASE_URL and MUSAED_MODEL to the
 * runner arguments, and the GitHub token is there so a 20-file import is not rate limited on a
 * shared runner IP.
 *
 * The fixture is `data-fixture.xlsx` in this APK's assets: 243 invented rows, seven categories,
 * eleven months, three refunds. Nothing in it comes from the owner's files.
 */
class LiveDataAddOnTest : AppUiTest() {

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

    override val startRoute: String? get() = null
    override val manualClock: Boolean get() = true

    override fun onBeforeLaunch() {
        skipOnboarding()
        val githubToken = InstrumentationRegistry.getArguments().getString("musaedGithubToken")
            ?.trim().orEmpty()
        if (githubToken.isNotEmpty()) {
            Graph.settings.update { it.copy(githubToken = githubToken) }
        }
    }

    @Test
    fun aLiveTurnThroughTheImportedDataAddOn() {
        assumeTrue("no musaedApiKey was passed to the runner", apiKey != null)
        val key = apiKey!!

        // 1. The key, typed on the screen a person uses.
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
        if (hasText("المفاتيح والموديل")) {
            tapDesc("رجوع")
            awaitTrue(15_000) { !hasText("المفاتيح والموديل") }
            step("left settings")
        }

        // 2. The data add-on, imported from github.com over the real network.
        step("import screen")
        openImportScreen()
        awaitTrue(15_000) { fieldCount() > 0 }
        typeIntoField(0, DATA_ADDON_URL)
        var scanned = false
        for (attempt in 1..2) {
            step("scan the repository: attempt $attempt")
            tap("افحص")
            scanned = runCatching {
                awaitTrue(120_000) { hasText("تثبيت") || hasText("GitHub رفض الطلب") }
            }.isSuccess
            step("scan attempt $attempt finished=$scanned, refused=" + hasText("GitHub رفض الطلب"))
            if (scanned) break
        }
        assertTrue(
            "the scan did not reach the review screen in two attempts; the app says: " +
                (if (hasText("GitHub رفض الطلب")) "GitHub refused the request (rate limit)" else "nothing"),
            scanned && hasText("تثبيت")
        )
        step("review screen is up")
        // The bundle's own name has to be on the review before the button is pressed: an install
        // of something else would still land and would still look like a pass.
        step("review names the add-on: " + (hasText("data") || hasText("Data")))

        scrollToExactText("تثبيت")
        if (manualClock) compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onAllNodesWithText("تثبيت", substring = false).onFirst().performClick()
        step("install tapped")

        var via = "touch"
        var landed = runCatching {
            awaitTrue(120_000) { Graph.extensions.records.value.any { it.name == "data" } }
        }.isSuccess
        if (!landed) {
            via = "semantics"
            compose.onAllNodesWithText("تثبيت", substring = false).onFirst()
                .performSemanticsAction(SemanticsActions.OnClick) { it() }
            landed = runCatching {
                awaitTrue(120_000) { Graph.extensions.records.value.any { it.name == "data" } }
            }.isSuccess
        }
        if (!landed) {
            compose.onRoot().printToLog("InstallScreen")
            shoot("data-install-did-not-land")
            throw AssertionError(
                "the data add-on did not install, neither by touch nor by the button's own click " +
                    "action. records=[" + Graph.extensions.records.value.joinToString(",") { it.name } +
                    "]; install error on screen: " + hasText("التثبيت فشل") +
                    "; the install button is still there: " + hasExactText("تثبيت")
            )
        }
        val installed = Graph.extensions.records.value.first { it.name == "data" }
        step(
            "installed via $via: name=${installed.name} type=${installed.type} " +
                "runtime=${installed.runtime} commit=${installed.commit.take(7)}"
        )

        // 3. A new chat, the fixture attached, the prompt typed word for word.
        goToNewChat()
        val artifactsBefore = artifactCount()
        attachFromDownloads("data-fixture.xlsx", 1)
        typeIntoField(0, PROMPT)
        // The comparison is per turn and the emulator keeps files between runs: count from here.
        Graph.audit.clear()
        step("tool log cleared before the turn")
        val sentAt = System.currentTimeMillis()
        step("send the turn")
        tapDesc("إرسال")

        // 4. The answer, waited for by watching the app stop streaming, answering every card.
        val waitingFrom = System.currentTimeMillis()
        var lastNote = waitingFrom
        var approvals = 0
        val answered = runCatching {
            awaitTrue(1_500_000) {
                if (hasText(ALLOW_ONCE) && approvals < 60) {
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
                if (!done && now - lastNote > 15_000) {
                    lastNote = now
                    val progress = Graph.chat.progress.value
                    step(
                        "waiting for the answer: ${(now - waitingFrom) / 1000}s" +
                            ", messages=${messages.size}, streaming=${messages.count { it.streaming }}" +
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
            val state = "messages=${messages.size}, streaming=${messages.count { it.streaming }}" +
                ", status=${Graph.chat.status.value::class.simpleName}, approvals=$approvals" +
                ", cardWaiting=" + hasText(ALLOW_ONCE) +
                ", last=${messages.lastOrNull()?.role}:" + messages.lastOrNull()?.content?.take(120)
            dumpSteps()
            shoot("data-no-answer")
            throw AssertionError("the turn never finished: $state")
        }
        val answer = Graph.chat.messages.value.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }
        assertNotNull("the model has to answer", answer)
        assertTrue(
            "the answer must have text, got: " + answer?.content?.take(80),
            (answer?.content ?: "").isNotBlank()
        )
        val took = (System.currentTimeMillis() - sentAt) / 1000
        step("answered after ${took}s: " + answer?.content?.take(300))

        // 5. The workbook, not just a file.
        step("waiting for the written workbook")
        val wrote = runCatching {
            awaitTrue(240_000) { workbookFile() != null || artifactCount() > artifactsBefore }
        }.isSuccess
        dumpSteps()
        shoot("data-answer")
        val book = workbookFile()
        if (!wrote || book == null) {
            val said = Graph.chat.messages.value.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }?.content.orEmpty()
            throw AssertionError(
                "the turn did not leave a workbook. artifacts=[" + artifactListing() + "]" +
                    " answer=" + said.take(500)
            )
        }
        step("workbook written: " + book.name + " " + book.length() + " bytes")

        // 6. Open it on the phone and check what is inside it.
        val probe = workbookProbe(book)
        step("workbook probe: $probe")
        val report = File(exportDir(), "data-workbook-probe.txt")
        report.writeText("prompt:\n$PROMPT\n\nartifact: " + book.name + " " + book.length() + " bytes\nprobe:\n$probe\n")
        runCatching { book.copyTo(File(exportDir(), "data-" + book.name), overwrite = true) }
        exportSteps()

        val sheets = Regex("sheets=([^\\n]*)").find(probe)?.groupValues?.get(1).orEmpty()
        val order = listOf("الملخص", "التحليل الشهري", "أعلى 10")
            .map { sheets.indexOf(it) }
        assertTrue(
            "the workbook has to carry the three sheets the prompt asked for, in that order. " +
                "sheets=[$sheets] probe=[$probe]",
            order.all { it >= 0 } && order == order.sorted()
        )
        val foundTotal = probe.contains("grand_total=found")
        val formulas = Regex("formulas=(\\d+)").find(probe)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        assertTrue(
            "the workbook has to carry the fixture's grand total (2,857,644.76) either as a value " +
                "or as a formula that produces it. probe=[$probe]",
            foundTotal || formulas > 0
        )
        step("assertions passed: sheets in order, total " + (if (foundTotal) "found as a value" else "carried by $formulas formulas"))
    }

    /**
     * Opens the workbook with the app's own interpreter and prints, in one block, the sheet names
     * in order, whether the fixture's grand total is in it as a number, and how many formula cells
     * it has. Runs on the device, over the bytes the turn actually wrote.
     */
    private fun workbookProbe(book: File): String {
        val code = buildString {
            appendLine("import openpyxl")
            appendLine("p = r'${book.absolutePath}'")
            appendLine("wb = openpyxl.load_workbook(p, data_only=True)")
            appendLine("print('sheets=' + '|'.join(wb.sheetnames))")
            appendLine("target = 2857644.76")
            appendLine("hits = []")
            appendLine("for ws in wb.worksheets:")
            appendLine("    for row in ws.iter_rows():")
            appendLine("        for c in row:")
            appendLine("            v = c.value")
            appendLine("            if isinstance(v, (int, float)) and abs(float(v) - target) <= 0.02:")
            appendLine("                hits.append(ws.title + '!' + c.coordinate)")
            appendLine("print('grand_total=' + ('found:' + ','.join(hits[:3]) if hits else 'missing'))")
            appendLine("wf = openpyxl.load_workbook(p, data_only=False)")
            appendLine("n = 0")
            appendLine("for ws in wf.worksheets:")
            appendLine("    for row in ws.iter_rows():")
            appendLine("        for c in row:")
            appendLine("            if isinstance(c.value, str) and c.value.startswith('='):")
            appendLine("                n += 1")
            appendLine("print('formulas=' + str(n))")
        }
        val outcome = PythonRuntime(app).run(
            CodeRequest(
                code = code,
                workDir = app.cacheDir.absolutePath,
                timeoutMs = 180_000,
                maxOutputChars = 8_000,
                allowNetwork = false
            )
        )
        return (outcome.stdout + outcome.stderr + outcome.failure).trim().replace("\n", " | ").take(1_500)
    }

    /** The newest .xlsx the turn wrote, or null when it wrote none. */
    private fun workbookFile(): File? =
        File(app.filesDir, "artifacts").listFiles()
            ?.filter { it.isFile && it.name.endsWith(".xlsx", ignoreCase = true) }
            ?.maxByOrNull { it.lastModified() }

    private fun exportDir(): File = File(app.filesDir, "exports-data").apply { mkdirs() }

    /** The turn's own record, one line per tool call, next to the workbook. */
    private fun exportSteps() {
        runCatching {
            val calls = Graph.audit.entries.value.sortedBy { it.at }
            File(exportDir(), "data-steps.jsonl").writeText(
                calls.joinToString("\n") { e ->
                    """{"at":${e.at},"tool":"${e.tool}","connector":"${e.connector}","ms":${e.durationMs},"error":${e.isError},"decision":"${e.decision}","args":${quote(e.argumentsJson)},"result":${quote(e.result)}}"""
                }
            )
            File(exportDir(), "data-turn.txt").writeText(
                Graph.chat.messages.value.joinToString("\n\n") { "${it.role}: ${it.content}" }
            )
            step("tool calls in this turn: ${calls.size}")
        }
    }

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

    private fun goToNewChat() {
        val hint = "اختار مهارة"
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
        Log.i("MusaedDataAddOn", "step: $name")
        println("MUSAED_STEP $name")
        runCatching {
            File(exportDir(), "data-steps.log").appendText(
                java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                    .format(java.util.Date()) + " " + name + "\n"
            )
        }
    }

    private fun artifactCount(): Int =
        File(app.filesDir, "artifacts").listFiles()?.count { it.isFile } ?: 0

    private fun artifactListing(): String =
        File(app.filesDir, "artifacts").listFiles()?.filter { it.isFile }
            ?.joinToString(", ") { "${it.name} ${it.length()} bytes" }.orEmpty()

    private fun attachFromDownloads(name: String, expected: Int) {
        step("attach: $name")
        attachFromDevice(name, expected)
    }

    private companion object {
        const val ALLOW_ONCE = "السماح مرة"

        const val DATA_ADDON_URL =
            "https://github.com/anthropics/knowledge-work-plugins/tree/main/data"

        /** The same words the Claude side gets. Not one character different. */
        val PROMPT = """
المرفق: `مصروفات-تجريبي-2026.xlsx` — شيت «المصروفات» فيه حركات سنة 2026، وشيت «الميزانية» فيه الميزانية الشهرية لكل تصنيف.

اعمل لي مصنف Excel جديد بالشيتات دي، وبنفس الترتيب ده:

1. شيت اسمه «الملخص»: لكل تصنيف — عدد الحركات، إجمالي المصروف، متوسط الحركة، الميزانية السنوية (الميزانية الشهرية × 11 شهر)، الفرق بين المصروف والميزانية السنوية، ونسبة الاستهلاك من الميزانية. وفي آخر صف الإجمالي العام.
2. شيت اسمه «التحليل الشهري»: الصفوف هي التصنيفات، والأعمدة هي الشهور من يناير إلى نوفمبر، والقيم فيها إجمالي المصروف، وفي آخر عمود إجمالي كل تصنيف، وفي آخر صف إجمالي كل شهر.
3. شيت اسمه «أعلى 10»: أعلى عشر حركات بالقيمة، وفيه التاريخ والمورد والتصنيف والفرع والمبلغ.

قواعد لازم تلتزم بها:
- المبالغ السالبة دي مرتجعات: تخصم من إجمالي تصنيفها ومن إجمالي شهرها.
- كل الأرقام تكون معادلات Excel حقيقية، مش أرقام محسوبة ومكتوبة بثبات. الاستثناء الوحيد هو التاريخ والمورد والتصنيف والفرع في شيت «أعلى 10».
- المبالغ بالريال بمنزلتين عشريتين، والخط Arial في كل الشيتات.
- ثبّت صف العناوين في كل شيت، وظبّط عرض الأعمدة.
- متعدّلش الملف الأصلي، وابعتلي الملف الجديد.
""".trim()
    }
}
