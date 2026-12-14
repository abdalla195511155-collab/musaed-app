package dev.musaed.app

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import android.view.inputmethod.InputMethodManager
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatStatus
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.ComponentRuntime
import dev.musaed.app.data.extensions.ExtensionSource
import dev.musaed.app.data.extensions.Hashing
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.PlannedFile
import dev.musaed.app.data.extensions.PluginSkill
import dev.musaed.app.ui.chat.ComposerHint
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The eight screens of the design map, in the map's order, one picture each.
 *
 * This exists because the flow test is not a camera. It walks the path a person takes, and the
 * pictures it leaves behind are whatever the screen happened to be showing when a step finished:
 * two of them were of the wrong moment, one was of an empty chat, and the ones that never came
 * back were silent about it. A screen worth photographing is a state, not a line of code, so each
 * of the eight waits for its own state to be on screen before the shutter, and no step waits a
 * fixed number of seconds and hopes.
 *
 * Three of the eight need something the flow cannot give:
 *
 *  - the fifth is the composer holding a skill and a file that have not been sent. The flow
 *    attaches and sends in one motion, so this walk attaches, photographs, and only then attaches
 *    the second file and sends. One file, because that is what the map's own frame shows.
 *  - the sixth is the step row while the work runs. The scripted answer is delayed on the wire so
 *    the window is a real one, not a race the camera usually loses.
 *  - the eighth is the open-with sheet itself, open, not the card that opens it.
 *
 * A screen that will not settle fails the test with its number in the message, and its diagnostic
 * picture goes to exports/failed/, never into exports/ where the eight live: the last thing this
 * run should produce is a picture that looks like evidence of a screen it never reached. The
 * report written beside the pictures says, for all eight, which of captured / failed / not
 * reached it is, and why.
 */
class DesignCaptureTest : AppUiTest() {

    private val provider = MockWebServer()
    private val device: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    /** Screen number to one line about the file. Set only after a picture has passed the paint check. */
    private val captured = LinkedHashMap<Int, String>()

    /** Screen number to why a picture that was taken is not usable. A refusal is not a capture. */
    private val refused = LinkedHashMap<Int, String>()

    /** Screen number to why the walk never got there. */
    private val missed = LinkedHashMap<Int, String>()

    /**
     * Sheets are windows of their own, and waiting for Espresso's idle with one open never returns
     * on the emulator. The clock is the test's, as in the add-ons flow.
     */
    override val manualClock: Boolean get() = true

    override fun onBeforeLaunch() {
        skipOnboarding()
        provider.start()
        seedKey(baseUrl = provider.url("/").toString())
        // One installed component with one skill: the list, the skills it declares, and the pick
        // are then the only things on those screens, which is what the map draws.
        val body = "Match the two attached files with reconcile_files. Report only the file receipt."
        val entry = "finance/skills/reconciliation/SKILL.md"
        Graph.extensions.install(
            InstallPlan(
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
            )
        )
    }

    @After
    fun stopProvider() {
        provider.shutdown()
    }

    private fun sse(delta: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":$delta}]}\n\ndata: [DONE]\n\n")

    @Test
    fun walkTheEightScreens() {
        val args = """{"bank_file":"sep.pdf","ledger_file":"gl.xlsx","date_window_days":3}"""
        val callId = "design-capture-receipt"
        provider.enqueue(
            sse("""{"tool_calls":[{"index":0,"id":"$callId","function":{"name":"musaed__reconcile_files","arguments":${JsonPrimitive(args)}}}]}""")
        )
        // Held back so the step row is on screen for longer than it takes to photograph it. The
        // delay is on the test's own wire, not in the app: nothing about the app changes.
        // Twelve seconds, not five: the approval card is clicked before the turn starts, and five
        // was eaten by that click, so screen 6 was photographed with the work already finished. The
        // shutter opens two or three seconds after the request, so twelve leaves a wide margin and
        // costs eight seconds less on a step that is already minutes of waiting.
        provider.enqueue(
            sse("""{"content":${JsonPrimitive(ANSWER)}}""").setBodyDelay(12, TimeUnit.SECONDS)
        )

        // 1 - the empty chat and the button that starts everything else.
        screen(1, "empty-chat") {
            awaitTrue(30_000) { hasText(ComposerHint.EMPTY) && hasDesc(ADD_BUTTON) }
            capture(1, "empty-chat", needsPaint = false)
        }

        // 2 - what the add button opens: the map's three rows.
        screen(2, "add-menu") {
            withManualClock { tapDescExact(ADD_BUTTON) }
            awaitTrue(20_000) { hasText("إرفاق ملف أو صورة") && hasText("المهارات والإضافات") }
            capture(2, "add-menu", needsPaint = true)
        }

        // 3 - the add-ons the tinted row leads to.
        screen(3, "addons-list") {
            withManualClock { tapExact("المهارات والإضافات") }
            awaitTrue(30_000) { hasText("مثبتة") && hasText(ADD_ON) }
            capture(3, "addons-list", needsPaint = true)
        }

        // 4 - the page of the add-on that was picked, with the skills it declares.
        screen(4, "skill-list") {
            withManualClock { tapExact(ADD_ON) }
            awaitTrue(30_000) { hasText(SKILL) && hasText("استخدم المهارة") }
            // The map's frame 4 is the state after a skill is picked: the row marked and the
            // button live. Photographed before the tap it was the honest but wrong moment,
            // nothing picked and a grey button, so the pick moved here and screen 5 inherits it.
            withManualClock { tapExact(SKILL) }
            awaitTrue(20_000) { hasDesc("مختارة") }
            capture(4, "skill-list", needsPaint = true)
        }

        // 5 - the skill and one file in the composer, not yet sent.
        screen(5, "skill-and-file") {
            // The skill was picked on screen 4; this screen only presses the button that commits it.
            withManualClock { tapExact("استخدم المهارة") }
            awaitTrue(30_000) { Graph.chat.selectedSkill.value?.name == SKILL && hasDesc("شيل المهارة") }
            attachFromDevice("gl.xlsx", 1)
            // The line under the composer counts what is really in it, so it is also the proof
            // that the skill and the file are both there and that nothing has been sent.
            awaitTrue(20_000) { hasText(ComposerHint.line(1, 1)) }
            typeIntoField(0, PROMPT)
            awaitTrue(10_000) { hasText(PROMPT) }
            // This is the screen the typing happens on, so this is where the keyboard is up.
            dismissKeyboard()
            capture(5, "skill-and-file", needsPaint = false)
        }

        // 6 - the step row while the work runs.
        screen(6, "steps-while-working") {
            // The field kept focus from the typing on screen 5, and a keyboard across the bottom of
            // the frame is not a picture of a screen. Put it away before anything else here.
            dismissKeyboard()
            attachFromDevice("sep.pdf", 2)
            awaitTrue(20_000) { hasText(ComposerHint.line(1, 2)) }
            tapDescExact("إرسال")
            awaitTrue(30_000) { Graph.chat.approval.value?.tool == "reconcile_files" }
            val allow = device.wait(Until.findObject(By.text("السماح مرة")), 20_000)
                ?: throw AssertionError("the approval button was never reachable, so the turn could not start")
            allow.click()
            awaitTrue(60_000) { Graph.chat.progress.value.steps.any { it.title.isNotBlank() } }
            val title = Graph.chat.progress.value.steps.first { it.title.isNotBlank() }.title
            awaitTrue(20_000) { hasText(title) }
            capture(6, "steps-while-working", needsPaint = false)
        }

        // 7 - the answer, its table and the file it wrote.
        screen(7, "answer-table-and-file") {
            awaitTrue(90_000) {
                Graph.chat.status.value is ChatStatus.Idle &&
                    Graph.chat.messages.value.any { it.role == ChatMessage.Role.ASSISTANT && it.content.contains(ANSWER_OPENS) }
            }
            dismissKeyboard()
            // The card sits under the table, so the answer is scrolled into view first and the card
            // second: a dismissed keyboard on its own puts neither of them on screen.
            val reached = runCatching {
                awaitTrue(20_000) { hasText("الإجمالي") }
                scrollToExactText("الإجمالي")
                scrollToExactText(FILE_NAME)
                awaitTrue(20_000) { hasText("فتح باستخدام") }
            }.isSuccess
            if (!reached) {
                // Not fatal, and not a capture. Screen 8 has not been photographed yet, and one
                // screen the walk could not finish must not cost the run the screen after it. The
                // report says which condition failed and the frame is kept apart from the eight.
                missed[7] = "the file card with «فتح باستخدام» never came into view after scrolling " +
                    "to $FILE_NAME, so the frame would not hold the card this screen is about"
                diagnostic(7, "answer-table-and-file")
                return@screen
            }
            capture(7, "answer-table-and-file", needsPaint = false)
        }

        // 8 - the sheet the card opens, open.
        screen(8, "open-with-sheet") {
            withManualClock { tapExact("فتح باستخدام") }
            awaitTrue(30_000) { hasText("فتح باستخدام تطبيق آخر") }
            capture(8, "open-with-sheet", needsPaint = true)
        }
    }

    /**
     * One screen: run its steps, and if it does not get there, say which screen and why.
     *
     * The rethrow is the point. A walk that carries on after a screen it never reached produces a
     * folder that looks complete and a green run, which is worse than a red one.
     */
    private fun screen(number: Int, slug: String, block: () -> Unit) {
        try {
            block()
        } catch (failure: Throwable) {
            val why = (failure.message ?: failure::class.java.simpleName).take(400)
            // A refused picture already has its reason and its own file; only a screen that failed
            // before the shutter needs a diagnostic frame of where the app actually was.
            if (!refused.containsKey(number)) missed[number] = why
            if (!refused.containsKey(number)) runCatching { diagnostic(number, slug) }
            Log.e(TAG, "screen $number (${TITLES[number]}) was not captured: $why")
            throw AssertionError("screen $number (${TITLES[number]}) could not be captured: $why", failure)
        }
    }

    /**
     * Take the picture, and accept it only once the screen has painted.
     *
     * A sheet's rows are in the semantics tree before the sheet has finished growing, so a shutter
     * fired the moment the text appears catches an empty rectangle: that is exactly what happened
     * on the first run, where the guard refused a full-height sheet at four hundred milliseconds.
     * So the guard is now the wait as well as the verdict: poll the frame a hundred milliseconds of
     * animation at a time and keep the first one that is not flat. A sheet that never paints fails
     * with the measurement in the message rather than producing a picture that looks like a screen.
     */
    private fun capture(number: Int, slug: String, needsPaint: Boolean) {
        val dir = File(app.filesDir, "exports").apply { mkdirs() }
        val file = File(dir, "screen-$number-$slug.png")
        val floor = if (needsPaint) PAINTED else ANY_PAINT
        var measured = 0
        var accepted = false
        var attempt = 0
        while (attempt < PAINT_TRIES && !accepted) {
            attempt++
            if (manualClock) compose.mainClock.advanceTimeBy(PAINT_STEP_MS)
            compose.waitForIdle()
            assertTrue("screen $number: the device refused the screenshot", device.takeScreenshot(file))
            measured = distinctColours(file)
            if (measured >= floor) {
                accepted = true
            } else {
                Log.i(TAG, "screen $number: frame $attempt is not painted yet ($measured colours)")
            }
        }
        if (accepted) {
            // A painted frame is not yet a picture of the screen. Screen 5 came back once with the
            // soft keyboard across its bottom third and the paint check could not tell, so the
            // bottom band is measured before the frame counts: the app is near-black down there and
            // a keyboard is near-white, which is a difference no threshold argument can miss.
            val bottom = bottomBrightness(file)
            if (bottom >= KEYBOARD_BRIGHT) {
                val imm = app.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                val accepting = runCatching { imm.isAcceptingText }.getOrDefault(false)
                val failedDir = File(app.filesDir, "exports/failed").apply { mkdirs() }
                runCatching { file.copyTo(File(failedDir, "keyboard-screen-$number-$slug.png"), overwrite = true) }
                runCatching { file.delete() }
                val why = "the bottom of the frame is a keyboard: bottom brightness $bottom of 255 " +
                    "(a screen is under ${KEYBOARD_BRIGHT}), and the input method reports " +
                    "acceptingText=$accepting"
                refused[number] = why
                throw AssertionError("screen $number: $why")
            }
            assertTrue("screen $number: ${file.name} was written with no bytes in it", file.length() > 10_000)
            captured[number] = "${file.name} ${file.length()} bytes, $measured distinct colours in the middle of the frame"
            Log.i(TAG, "CAPTURED $number -> ${file.name} ${file.length()} bytes ($measured colours, frame $attempt)")
            return
        }
        // Kept, but not in exports/ with the eight, and never described as a capture.
        val failed = File(app.filesDir, "exports/failed").apply { mkdirs() }
        val kept = File(failed, "refused-screen-$number-$slug.png")
        runCatching { file.copyTo(kept, overwrite = true) }
        // Out of exports/: a refused picture must not sit beside the eight under a capture's name.
        runCatching { file.delete() }
        val why = "the frame stayed flat: $measured distinct colour(s) between a fifth and four fifths " +
            "of its height after " +
            "${PAINT_TRIES * PAINT_STEP_MS}ms of frames, so nothing was painted where the rows should be" +
            " (the refused frame is kept as exports/failed/${kept.name})"
        refused[number] = why
        throw AssertionError("screen $number: $why")
    }

    /**
     * How many distinct colours the picture holds between a fifth and four fifths of its height.
     *
     * Not the lower third, which is what the first version measured. A full-height sheet draws its
     * rows where its content is and leaves the bottom third as empty dark space, so that ruler
     * refused a perfectly good add-ons list at three colours: the ruler was wrong, not the screen.
     * The band also skips the status bar and the gesture area, which have nothing to do with
     * whether the app has painted.
     */
    private fun distinctColours(file: File): Int {
        val bitmap = BitmapFactory.decodeFile(file.path) ?: return 0
        val colours = HashSet<Int>()
        val bottom = (bitmap.height * 80) / 100
        var y = (bitmap.height * 20) / 100
        while (y < bottom) {
            var x = 0
            while (x < bitmap.width) {
                colours.add(bitmap.getPixel(x, y))
                x += 3
            }
            y += 3
        }
        return colours.size
    }

    /**
     * Put the keyboard away before photographing the screen.
     *
     * Espresso's own call rather than a back press: it does nothing when no keyboard is up, where a
     * back press would leave the chat. The field keeps focus from the typing on screen 5, which is
     * why screen 6 was photographed with a keyboard over its bottom third and why screen 7 could
     * not reach the file card underneath it.
     */
    private fun dismissKeyboard() {
        runCatching { closeSoftKeyboard() }
        compose.waitForIdle()
        if (manualClock) compose.mainClock.advanceTimeBy(400)
        compose.waitForIdle()
    }

    /**
     * How bright the bottom of the frame is, 0 to 255.
     *
     * The app's ground is #12110F and its cards are dark; a soft keyboard is near-white with a light
     * suggestion bar above it. So the bottom fifth of the frame answers one question plainly: is
     * there a keyboard across the screen that was just photographed.
     */
    private fun bottomBrightness(file: File): Int {
        val bitmap = BitmapFactory.decodeFile(file.path) ?: return 0
        var sum = 0L
        var count = 0
        var y = (bitmap.height * 82) / 100
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                sum += (((pixel shr 16) and 0xFF) + ((pixel shr 8) and 0xFF) + (pixel and 0xFF)) / 3
                count++
                x += 7
            }
            y += 5
        }
        return if (count == 0) 0 else (sum / count).toInt()
    }

    /** A picture of where the app actually is, kept apart from the eight so it cannot be taken for one. */
    private fun diagnostic(number: Int, slug: String) {
        val dir = File(app.filesDir, "exports/failed").apply { mkdirs() }
        val file = File(dir, "failed-screen-$number-$slug.png")
        if (manualClock) compose.mainClock.advanceTimeBy(200)
        val taken = device.takeScreenshot(file)
        Log.i(TAG, "DIAGNOSTIC screen $number: ${file.name} taken=$taken on screen: ${screenText().take(300)}")
    }

    /**
     * What the run leaves behind besides the pictures: which of the eight are real.
     *
     * Written on the way out whether the walk finished or not, and pushed into logcat in chunks
     * as well, because Gradle can clear the app's own files after the last test class and the
     * report is the one file that must survive that.
     */
    @After
    fun writeReport() {
        val exports = File(app.filesDir, "exports").apply { mkdirs() }
        val lines = buildString {
            appendLine("design capture report - the eight screens of the map, in the map's order")
            for (number in 1..8) {
                val done = captured[number]
                val refusedWhy = refused[number]
                val why = missed[number]
                appendLine(
                    when {
                        done != null -> "$number ${TITLES[number]}: captured $done"
                        refusedWhy != null -> "$number ${TITLES[number]}: REFUSED, not a capture - $refusedWhy"
                        why != null -> "$number ${TITLES[number]}: NOT captured - $why"
                        else -> "$number ${TITLES[number]}: not reached - the walk stopped before it"
                    }
                )
            }
        }
        val report = File(exports, REPORT)
        runCatching { report.writeText(lines) }
        lines.trimEnd().lineSequence().forEach { Log.i(TAG, "REPORT $it") }
        runCatching {
            exports.listFiles().orEmpty()
                .filter { it.isFile && (it.name.startsWith("screen-") || it.name == REPORT) }
                .forEach { pushToLog(it) }
            File(exports, "failed").listFiles().orEmpty()
                .filter { it.isFile && it.name.startsWith("refused-screen-") }
                .forEach { pushToLog(it) }
        }
    }

    /**
     * One file into logcat, a few thousand bytes at a time.
     *
     * Gradle can clear the app's own files after the last test class, and the pictures and the
     * report are the whole point of the run, so they also travel out through the log.
     */
    private fun pushToLog(file: File) {
        val buffer = ByteArray(3000)
        var part = 0
        file.inputStream().use { input ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                Log.i(TAG, "PART ${file.name} $part ${Base64.encodeToString(buffer, 0, count, Base64.NO_WRAP)}")
                part++
            }
        }
        Log.i(TAG, "DONE ${file.name} $part ${file.length()}")
    }

    private companion object {
        const val TAG = "MusaedDesign"
        const val REPORT = "design-capture-report.txt"

        /** Frames to poll while a screen paints, and how much animation each one advances. */
        const val PAINT_TRIES = 30
        const val PAINT_STEP_MS = 100L

        /** A frame with a drawn sheet in it is never one colour; a flat body is. */
        const val PAINTED = 40

        /** Any real screen has more than this; it is a floor against a black rectangle, not a verdict. */
        const val ANY_PAINT = 8

        /**
         * A keyboard makes the bottom of the frame this bright, out of 255.
         *
         * Every screen in the walk is dark down there: the ground is #12110F, the sheets are darker
         * still. A soft keyboard and its suggestion bar are near-white. Ninety sits well clear of
         * both, so this is a yes-or-no about a keyboard rather than a taste in thresholds.
         */
        const val KEYBOARD_BRIGHT = 90

        /** The composer's add button, by the name a screen reader gives it. */
        const val ADD_BUTTON = "قائمة الإضافة"

        const val ADD_ON = "finance"
        const val SKILL = "reconciliation"
        const val PROMPT = "طابق كشف البنك مع دفتر الأستاذ المرفق"
        const val FILE_NAME = "reconciliation-gl.xlsx"

        /** The first words of the scripted answer, used only to know that it has landed. */
        const val ANSWER_OPENS = "التسوية خلصت"

        /** The scripted answer: the app's own table renderer draws the rows under it. */
        val ANSWER = """
            التسوية خلصت. افتح ملف التسوية من البطاقة.

            | البيان | العدد |
            | --- | ---: |
            | حركات مطابقة | 240 |
            | في البنك فقط | 360 |
            | الإجمالي | 600 |
        """.trimIndent()

        /** The map's own names for the eight, so the report reads in the map's words. */
        val TITLES = mapOf(
            1 to "الشاشة وزر الإضافة",
            2 to "قائمة الإضافة",
            3 to "اختيار الإضافة",
            4 to "اختيار المهارة",
            5 to "المهارة والمرفق",
            6 to "الخطوات القصيرة",
            7 to "الرد والجدول والملف",
            8 to "فتح باستخدام"
        )
    }
}
