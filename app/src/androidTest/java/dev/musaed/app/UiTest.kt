package dev.musaed.app

import android.app.Application
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.espresso.IdlingPolicies
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.AppSettings
import dev.musaed.app.data.Provider
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Before
import org.junit.Rule

/**
 * Base for the instrumented UI tests: every test starts from an empty app, launches the real
 * MainActivity, and drives it through Compose semantics only, the same way a finger does.
 */
abstract class AppUiTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    /**
     * A red device run has to leave the evidence that explains it.
     *
     * Four runs of the finance driver went red at the same step and each cost half an hour and said
     * one line: "the drawer never offered ...". Nothing in the artifacts said what was on screen, so
     * the next person could only guess, and a guess costs another half hour. That price is paid
     * again on every feature test after this one.
     *
     * This is a call and not a rule on purpose. A JUnit rule wraps the class's `@After` as well, so
     * the first version of this captured the screen after the activity had already been closed and
     * photographed the launcher: evidence that reads like evidence and says nothing. A driver calls
     * this at the moment its own check fails, while the screen it is complaining about is still up.
     */
    protected fun failWithEvidence(where: String, message: String): Nothing {
        runCatching { captureFailureEvidence(where) }
            .onFailure { Log.i("MusaedShots", "no failure evidence for $where: ${it.message}") }
        throw AssertionError("$message [evidence: failure-$where.png and .xml in this run's pictures]")
    }

    /**
     * The device's own picture and its accessibility tree, at the moment something went wrong,
     * plus what Compose says is on screen. Written into the app's own files directory, which the
     * emulator workflow pulls and uploads with the rest of the run's pictures.
     */
    protected fun captureFailureEvidence(where: String) {
        val dir = File(app.filesDir, "screenshots").apply { mkdirs() }
        val safe = where.replace(Regex("[^A-Za-z0-9_.-]"), "-").take(60)
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        runCatching {
            device.takeScreenshot(File(dir, "failure-$safe.png"))
        }
        runCatching {
            device.dumpWindowHierarchy(File(dir, "failure-$safe.xml"))
        }
        runCatching {
            File(dir, "failure-$safe.txt").writeText(
                "test: $where\n" +
                    "screen text: " + screenText() + "\n"
            )
        }
        Log.i("MusaedShots", "failure evidence written for $safe")
    }

    protected lateinit var scenario: ActivityScenario<MainActivity>

    protected val app: Application
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun launchApp() {
        // A screen that never settles should fail in half a minute with Espresso's own words,
        // not sit until the five minute per-test ceiling and take the next tests down with it.
        IdlingPolicies.setMasterPolicyTimeout(30, TimeUnit.SECONDS)
        IdlingPolicies.setIdlingResourceTimeout(30, TimeUnit.SECONDS)
        Graph.init(app)
        resetAppState()
        onBeforeLaunch()
        scenario = ActivityScenario.launch(
            android.content.Intent(app, MainActivity::class.java).apply {
                startRoute?.let { putExtra(TestEntryPoint.EXTRA_START_ROUTE, it) }
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
        if (manualClock) {
            compose.mainClock.autoAdvance = false
            compose.mainClock.advanceTimeBy(1_000)
        }
        compose.waitForIdle()
        awaitWindowFocus()
    }

    /**
     * Wait until the app's window actually has focus before a test touches it.
     *
     * Two live runs on the same commit failed here, differently: one at a fifteen second wait for a
     * condition, one with Espresso's "waited for the root of the view hierarchy to have window focus
     * for 10 seconds". The activity had started in both cases; the window was not ready. On a loaded
     * runner that gap outlasts Espresso's own patience, so it is waited for explicitly.
     *
     * If it never comes this does not retry its way to green and does not fail silently: it takes a
     * picture, logs the activity and the window state, and fails saying what it saw.
     */
    protected fun awaitWindowFocus(timeoutMs: Long = 60_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        var answers = 0
        var attempts = 0
        while (System.currentTimeMillis() < deadline) {
            attempts++
            val focused = runCatching {
                var hasFocus = false
                scenario.onActivity { hasFocus = it.window?.decorView?.hasWindowFocus() == true }
                hasFocus
            }.getOrElse { null }
            // An answer of "no" and no answer at all are different facts: a device that has stopped
            // talking must not read as a window that is merely slow, or the failure says the wrong
            // thing and the next person looks in the wrong place.
            if (focused != null) answers++
            if (focused == true) return
            pollPause(100)
        }
        if (answers == 0) {
            Log.i("MusaedUi", "no window focus after ${timeoutMs}ms: the device never answered in $attempts attempts")
            throw AssertionError(
                "the app's window never answered within ${timeoutMs}ms over $attempts attempts, so " +
                    "focus could not be judged: the device or the activity is not responding"
            )
        }
        runCatching { shoot("no-window-focus") }
        val state = runCatching {
            var described = "activity did not report"
            scenario.onActivity {
                described = it::class.java.simpleName + " focused=" +
                    (it.window?.decorView?.hasWindowFocus())
            }
            described
        }.getOrElse { "state unreadable: ${it.message}" }
        Log.i("MusaedUi", "no window focus after ${timeoutMs}ms: $state")
        throw AssertionError("the app's window never took focus within ${timeoutMs}ms: $state")
    }

    @After
    fun closeApp() {
        if (::scenario.isInitialized) scenario.close()
    }

    /**
     * Screens that open a bottom sheet (settings, connectors, the account sheet) can leave
     * Espresso waiting for an idle that never arrives. Those tests drive the Compose clock by
     * hand for their whole run: with autoAdvance off, waiting for idle returns immediately and
     * the test decides when time moves.
     */
    protected open val manualClock: Boolean get() = false

    /**
     * Debug builds can start on a route, so a test of a screen does not have to walk through the
     * account sheet first. The release build has no such entry point.
     */
    protected open val startRoute: String? get() = null

    protected fun settle() {
        if (manualClock) {
            compose.mainClock.advanceTimeBy(800)
        } else {
            compose.waitForIdle()
        }
    }

    /** Seed settings or stores here; it runs before the activity is created. */
    protected open fun onBeforeLaunch() {}

    /** Whatever the previous test wrote to disk is gone before this one starts. */
    private fun resetAppState() {
        Graph.settings.update { AppSettings() }
        Graph.projects.projects.value.map { it.id }.forEach { Graph.projects.remove(it) }
        Graph.addOns.addOns.value.map { it.id }.forEach { Graph.addOns.remove(it) }
        Graph.extensions.records.value.map { it.id }.forEach { Graph.extensions.uninstall(it) }
        Graph.artifacts.artifacts.value.map { it.id }.forEach { Graph.artifacts.delete(it) }
        Graph.chat.conversations.value.map { it.id }.forEach { Graph.chat.deleteChat(it) }
        Graph.skills.all().forEach { Graph.skills.setEnabled(it, true) }
        Graph.fileRecords.all().map { it.id }.forEach { Graph.fileRecords.delete(it) }
    }

    protected fun skipOnboarding() {
        Graph.settings.update { it.copy(onboardingDone = true) }
    }

    protected fun seedKey(
        // The label the app draws under an answer is the key's own label, so it has to be honest:
        // neither «مفتاح تجريبي» (which the owner asked to remove) nor a real provider's name on a
        // canned reply. "test" says what it is without announcing anything.
        label: String = "test",
        baseUrl: String = "https://api.openai.com/v1",
        // His model by default: a screenshot from a run is meant to look like his phone. The reply
        // is canned and the label says "test", so nothing claims his model answered.
        model: String = "nvidia/nemotron-3.5-super-vl-120b-a12b",
        apiKey: String = "sk-test-key",
        provider: Provider = Provider.OPENAI
    ): ApiKey {
        val key = ApiKey(label = label, baseUrl = baseUrl, model = model, apiKey = apiKey, provider = provider)
        Graph.settings.upsertKey(key)
        return key
    }

    // ---- finders -------------------------------------------------------------------------

    /**
     * The pause between two looks at the screen, and the only place a sleep belongs.
     *
     * A sleep is a guess at how long something takes. This one is never the wait itself: every
     * caller sits in a loop with a deadline of its own, so a slow device costs another turn of the
     * loop instead of a failed assertion, and a fast one leaves early. Anything that waits for a
     * state uses awaitTrue, and the fast gate fails a bare Thread.sleep in the device tests so the
     * next one is a decision rather than a habit.
     */
    protected fun pollPause(millis: Long) {
        Thread.sleep(millis)
    }

    protected fun hasText(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    protected fun hasDesc(desc: String): Boolean =
        compose.onAllNodesWithContentDescription(desc, substring = true).fetchSemanticsNodes().isNotEmpty()

    /**
     * Scrolls the first scrollable that can reach this text, so a LazyColumn item that has not
     * been composed yet is still found. Returns true when the text is on screen afterwards.
     */
    protected fun scrollToText(text: String): Boolean {
        if (hasText(text)) return true
        var reached = false
        val scrollables = compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().size
        for (index in 0 until scrollables) {
            if (reached) break
            reached = runCatching {
                compose.onAllNodes(hasScrollAction())[index]
                    .performScrollToNode(hasText(text, substring = true))
                true
            }.getOrDefault(false)
        }
        compose.waitForIdle()
        return reached && hasText(text)
    }

    /** True when a node's whole text equals this, not merely contains it. */
    protected fun hasExactText(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = false).fetchSemanticsNodes().isNotEmpty()

    /**
     * Scrolls until a node whose whole text equals this is composed. scrollToText matches
     * substrings, so on the review screen "تثبيت" matches the section title "الفحص قبل التثبيت"
     * and returns without scrolling, leaving the install button at the end of the LazyColumn
     * never composed and therefore untappable.
     *
     * It scrolls with the scrollable's own ScrollBy action rather than performScrollToNode: that
     * helper animates and waits for the scroll to settle, and this test drives the clock by hand,
     * so the animation never advances and the call never returns. ScrollBy is a synchronous jump.
     */
    protected fun scrollToExactText(text: String, maxSteps: Int = 14): Boolean {
        if (hasExactText(text)) return true
        val scrollables = compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().size
        for (index in 0 until scrollables) {
            repeat(maxSteps) {
                if (hasExactText(text)) return true
                runCatching {
                    compose.onAllNodes(hasScrollAction())[index].performSemanticsAction(
                        SemanticsActions.ScrollBy
                    ) { it(0f, 1_000f) }
                }
                if (manualClock) compose.mainClock.advanceTimeBy(150)
                compose.waitForIdle()
            }
            if (hasExactText(text)) return true
        }
        return hasExactText(text)
    }

    /**
     * Scrolls one named list until this text is composed.
     *
     * [scrollToText] takes the first scrollable it finds, and on the Files screen the drawer's own
     * list is composed first, so the scroll went nowhere and a row that was simply below the fold
     * read as a row that did not exist. A list that matters names itself.
     */
    protected fun scrollListTo(tag: String, text: String, timeoutMs: Long = 15_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val reached = runCatching {
                compose.onNodeWithTag(tag).performScrollToNode(hasText(text, substring = true))
                true
            }.getOrDefault(false)
            if (reached && hasText(text)) return
            pollPause(150)
        }
        throw AssertionError("the list '$tag' never reached: $text; on screen: ${screenText()}")
    }

    protected fun waitForText(text: String, timeoutMs: Long = 15_000) {
        if (hasText(text)) return
        // Wait first, because most text arrives without scrolling; only then look further down.
        val quick = minOf(timeoutMs, 6_000L)
        val quickDeadline = System.currentTimeMillis() + quick
        while (System.currentTimeMillis() < quickDeadline) {
            if (manualClock) compose.mainClock.advanceTimeBy(100)
            if (hasText(text)) return
            pollPause(100)
        }
        if (scrollToText(text)) return
        val deadline = System.currentTimeMillis() + (timeoutMs - quick)
        while (System.currentTimeMillis() < deadline) {
            if (manualClock) compose.mainClock.advanceTimeBy(100)
            if (hasText(text)) return
            pollPause(150)
        }
        throw AssertionError("text never appeared: $text; on screen: ${screenText()}")
    }

    /**
     * Every node that carries text, joined. A root's own config holds no text on a normal screen,
     * so asking the roots printed an empty line and read like a blank screen when the screen was
     * there all along.
     */
    protected fun screenText(): String = runCatching {
        compose.onAllNodes(
            androidx.compose.ui.test.SemanticsMatcher("carries text") { node ->
                node.config.contains(SemanticsProperties.Text)
            }
        ).fetchSemanticsNodes()
            .flatMap { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.map { it.text } ?: emptyList()
            }
            .joinToString(" | ")
    }.getOrElse { "the tree could not be read: ${it.message}" }

    protected fun waitForDesc(desc: String, timeoutMs: Long = 15_000) {
        awaitTrue(timeoutMs) { hasDesc(desc) }
    }

    protected fun waitGone(text: String, timeoutMs: Long = 15_000) {
        awaitTrue(timeoutMs) { !hasText(text) }
    }

    /**
     * Waits for a condition on the semantics tree. When the test drives the clock itself, the
     * frames only happen if the wait moves time forward, so it does; compose.waitUntil would sit
     * on a screen that never composes again.
     */
    protected fun awaitTrue(timeoutMs: Long, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (manualClock) compose.mainClock.advanceTimeBy(100)
            if (condition()) return
            pollPause(100)
        }
        // A timeout that only says "a condition" costs a twenty minute run to understand. What was
        // on the screen when it gave up is the difference between a guess and a cause.
        // A picture is worth more than any description here: an empty screen has no text to quote.
        runCatching { shoot("timeout-${timeoutMs}ms") }
        val roots = runCatching { compose.onAllNodes(isRoot()).fetchSemanticsNodes().size }
            .getOrElse { -1 }
        val onScreen = screenText()
        Log.i("MusaedUi", "awaitTrue gave up with $roots root(s) and ${onScreen.length} characters of text")
        Log.i("MusaedUi", "awaitTrue gave up after ${timeoutMs}ms; on screen: $onScreen")
        throw AssertionError("condition never held within ${timeoutMs}ms; on screen: $onScreen")
    }

    /** Tap the first node showing this text, scrolling to it first when it is off screen. */
    protected fun tap(text: String) {
        waitForText(text)
        val node = compose.onAllNodesWithText(text, substring = true).onFirst()
        runCatching { node.performScrollTo() }
        node.performClick()
        settle()
    }

    /**
     * Tap the last node showing this text.
     *
     * A drawer is drawn over the screen it covers, so when the screen behind shows the same label
     * as the drawer row (the import screen's own title is "استيراد من GitHub", and so is the row
     * that opens it) the first match can be the one underneath, and the tap does nothing while the
     * drawer closes. The last match is the one on top, which is the one a finger reaches.
     */
    protected fun tapLast(text: String) {
        waitForText(text)
        val node = compose.onAllNodesWithText(text, substring = true).onLast()
        runCatching { node.performScrollTo() }
        node.performClick()
        settle()
    }

    /** Tap a node whose whole text equals this, not a longer label that contains it. */
    protected fun tapExact(text: String) {
        awaitTrue(15_000) {
            compose.onAllNodesWithText(text, substring = false).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodesWithText(text, substring = false).onFirst().performClick()
        settle()
    }

    protected fun tapDesc(desc: String) {
        waitForDesc(desc)
        val node = compose.onAllNodesWithContentDescription(desc, substring = true).onFirst()
        runCatching { node.performScrollTo() }
        node.performClick()
        settle()
    }

    /**
     * Tap the node whose whole content description equals this. Substring matching is wrong as soon
     * as a second control carries the same word: the composer's attach button is "مرفق" and each
     * attachment chip's remove button is "شيل المرفق", so tapDesc("مرفق") tapped the chip and took
     * the attachment back off instead of opening the picker for the next one.
     */
    protected fun tapDescExact(desc: String) {
        awaitTrue(15_000) {
            compose.onAllNodesWithContentDescription(desc, substring = false).fetchSemanticsNodes().isNotEmpty()
        }
        val node = compose.onAllNodesWithContentDescription(desc, substring = false).onFirst()
        runCatching { node.performScrollTo() }
        node.performClick()
        settle()
    }

    /** Text fields in visual order; index 0 is the first field on screen. */
    protected fun typeIntoField(index: Int, value: String) {
        val fields = compose.onAllNodes(hasSetTextAction())
        val node = fields[index]
        runCatching { node.performScrollTo() }
        node.performTextClearance()
        node.performTextInput(value)
        compose.waitForIdle()
    }

    /** A field inside the dialog that is currently open, in visual order. */
    protected fun dialogField(index: Int) =
        compose.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog()))[index]

    protected fun typeIntoDialogField(index: Int, value: String) {
        val node = dialogField(index)
        node.performTextClearance()
        node.performTextInput(value)
        settle()
    }

    protected fun fieldCount(): Int = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size

    /**
     * Types into the field that carries [label], not into "the third field on screen".
     *
     * The key dialog gained a field and the indexes in the tests silently started pointing at the
     * wrong one: a test typed an API key into the model field and still passed, because it only
     * checked that something was typed. The label is the thing the user reads, so the label is
     * what a test should follow. A label sits inside its field's bounds, which is how the field is
     * found here.
     */
    protected fun typeIntoLabelledField(label: String, value: String) {
        val fields = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
        val labelNode = compose.onAllNodesWithText(label, substring = false).fetchSemanticsNodes()
            .firstOrNull { it.boundsInRoot.height > 0f }
            ?: throw AssertionError("no field labelled «$label» on screen")
        val band = labelNode.boundsInRoot
        val index = fields.indexOfFirst { field ->
            val box = field.boundsInRoot
            box.top <= band.top && band.top <= box.bottom
        }
        if (index < 0) throw AssertionError("the label «$label» is not inside any field")
        val node = compose.onAllNodes(hasSetTextAction())[index]
        runCatching { node.performScrollTo() }
        node.performTextClearance()
        node.performTextInput(value)
        settle()
    }

    /**
     * Clicks the switch on the row that carries [label].
     *
     * "The last toggle on screen" was how the failover test found its switch, and a new settings
     * section below it turned that into a different switch: the assertion failed while the app was
     * right. The row's own label is stable, so the switch is the toggle that shares its band.
     */
    protected fun tapToggleOnRowOf(label: String) {
        scrollToText(label)
        val band = compose.onAllNodesWithText(label, substring = false).fetchSemanticsNodes()
            .firstOrNull { it.boundsInRoot.height > 0f }
            ?.boundsInRoot ?: throw AssertionError("no row labelled «$label»")
        val toggles = compose.onAllNodes(isToggleable()).fetchSemanticsNodes()
        val index = toggles.indexOfFirst { toggle ->
            val box = toggle.boundsInRoot
            box.top < band.bottom && band.top < box.bottom
        }
        if (index < 0) throw AssertionError("no switch on the row labelled «$label»")
        compose.onAllNodes(isToggleable())[index].performClick()
        compose.waitForIdle()
    }

    /**
     * Taps a card row by the text on it, where the text actually is.
     *
     * A Compose click on a card's own text does not always reach the card's click handler: the
     * pointer lands on the text node, the row never hears it, and the screen looks frozen. This
     * sends a real tap to the coordinates the text occupies.
     */
    /**
     * Taps a card row by the beginning of its text.
     *
     * A catalog row reads "finance (8 مهارة)", and a plain contains-match for "finance" also hits
     * the plugin's description ("Streamline finance and accounting workflows…"), which is a label
     * and not a row: the tap landed on prose and nothing happened.
     */
    protected fun tapRowStartingWith(text: String) {
        val device = androidx.test.uiautomator.UiDevice.getInstance(
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        )
        val node = device.wait(
            androidx.test.uiautomator.Until.findObject(
                androidx.test.uiautomator.By.textStartsWith(text)
            ),
            10_000
        ) ?: throw AssertionError("no row starting with «$text»")
        node.click()
        settle()
    }

    /**
     * Skips the test, saying so, when api.github.com cannot be reached from this emulator.
     *
     * Two classes in this suite read a real repository: the add-on install, and the component
     * library's review of a plugin folder. That is the one thing about them a network-less
     * emulator cannot check, and a run that fails on it says "the app is broken" when the truth is
     * "this machine has no route out". So the test asks the network first, and when there is none
     * it is reported as skipped with this sentence, which the job summary prints by name.
     *
     * The code those tests drive is covered offline: the classifier and the plugin reader are pure
     * and unit-tested against fixture trees, and the install path is covered by the extension
     * tests. What is lost is "the live read works today", which is exactly what needs a network.
     */
    protected fun requireGitHub(what: String) {
        // The real endpoint the scan calls, not /rate_limit: an unauthenticated IP can answer the
        // rate-limit page with 200 and still refuse every repository read with 403. A run that
        // tripped the limit used to report "the app never reached the review", which is a lie
        // about the app and a fact about the runner's shared IP.
        val probe = httpStatus("https://api.github.com/repos/anthropics/knowledge-work-plugins")
        android.util.Log.i("MusaedNet", "github probe for $what: $probe")
        val readable = probe.startsWith("HTTP 200")
        val why = when {
            readable -> ""
            probe.contains("403") || probe.contains("429") ->
                "$what reads github.com and this emulator was rate limited by GitHub ($probe)"
            else -> "$what reads github.com and this emulator could not reach api.github.com ($probe)"
        }
        org.junit.Assume.assumeTrue(why, readable)
    }

    /** One GET, off the main thread, returning "HTTP <code>" or the failure. */
    private fun httpStatus(url: String): String {
        var said = "the request did not finish within 10s"
        val worker = Thread {
            said = runCatching {
                val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                connection.connectTimeout = 8_000
                connection.readTimeout = 8_000
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                // The same credential the scan will use: without it this measures the 60-an-hour
                // anonymous budget, which is not what the app is about to spend.
                val token = dev.musaed.app.Graph.settings.settings.value.githubToken
                if (token.isNotBlank()) {
                    connection.setRequestProperty("Authorization", "Bearer $token")
                }
                try {
                    "HTTP ${connection.responseCode}"
                } finally {
                    connection.disconnect()
                }
            }.getOrElse { "${it.javaClass.simpleName}: ${it.message}" }
        }
        worker.start()
        worker.join(10_000)
        return said
    }

    protected fun tapRowText(text: String) {
        val device = androidx.test.uiautomator.UiDevice.getInstance(
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        )
        val node = device.wait(
            androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text(text)),
            5_000
        ) ?: device.wait(
            // A row often carries more than its name: "finance (8 مهارة)" is one line of text.
            androidx.test.uiautomator.Until.findObject(
                androidx.test.uiautomator.By.textContains(text)
            ),
            5_000
        ) ?: throw AssertionError("no row showing «$text»")
        node.click()
        settle()
    }

    protected fun tapField(index: Int) {
        compose.onAllNodes(hasSetTextAction())[index].performClick()
        compose.waitForIdle()
    }

    /**
     * The back gesture, without Espresso's root picker and without waiting for the activity's
     * window to take focus.
     *
     * Espresso.pressBack() needs a root that has window focus and gives up after ten seconds with
     * RootViewWithoutFocusException. The live run died there right after saving a key, and the
     * honest reading is that a dialog was still up: while a dialog is open the activity's own
     * decorView does not have focus, so "the app's window never took focus within 30000ms:
     * MainActivity focused=false" was a true statement about a normal screen with a dialog on it,
     * not a broken app. The device's own back press needs no root at all, which is what a finger
     * does, and whatever window is in front receives it.
     */
    protected fun back() {
        runCatching {
            androidx.test.uiautomator.UiDevice
                .getInstance(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation())
                .pressBack()
        }.onFailure { Log.i("MusaedUi", "back press failed: ${it.message?.take(120)}") }
        settle()
    }

    // ---- pictures ------------------------------------------------------------------------

    /**
     * Saves a PNG of what is on screen to the device. A sheet or a dialog is a window of its own,
     * so "the root" is ambiguous while one is open: the picture is of the topmost root, which is
     * what a person is looking at.
     */
    protected fun shoot(name: String) {
        // A tour is a chain of screens: naming each picture in logcat is what turns "the test
        // died" into "the test died after this screen", which is the difference between a guess
        // and a cause.
        android.util.Log.i("MusaedUi", "shoot: $name")
        // A test on the manual clock must not wait for an idle: the live app keeps working in the
        // background, so waitForIdle never returns and the picture that was meant to cost nothing
        // hangs the run - which is exactly how a live run died after the install, with the last
        // step logged as "installed" and nothing after it.
        if (manualClock) compose.mainClock.advanceTimeBy(500) else compose.waitForIdle()
        // And a picture must never fail the test that took it. There is no Compose root when the
        // activity has been closed or a system window is in front, and that threw "No compose
        // hierarchies found in the app" out of a live run whose real work was already done.
        runCatching {
            val roots = compose.onAllNodes(isRoot())
            val target = if (roots.fetchSemanticsNodes().size > 1) roots.onLast() else compose.onRoot()
            val bitmap = target.captureToImage().asAndroidBitmap()
            // Internal, not external: on API 30 run-as cannot read the app's external files, so
            // every run uploaded an empty screenshots folder while the pictures sat on the device.
            val dir = File(app.filesDir, "screenshots").apply { mkdirs() }
            File(dir, "$name.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 90, it)
            }
        }.onFailure { Log.i("MusaedShots", "no picture $name: ${it.message?.take(120)}") }
    }

    // ---- navigation ----------------------------------------------------------------------

    /**
     * Sheet and drawer animations can keep Espresso from ever seeing an idle device, which turns
     * a normal interaction into a 300 second timeout. Around those navigations the Compose clock
     * is driven by hand instead of waiting for an idle that never comes.
     */
    protected fun <T> withManualClock(block: () -> T): T {
        compose.mainClock.autoAdvance = false
        return try {
            block()
        } finally {
            compose.mainClock.advanceTimeBy(1_000)
            // Restore what the test asked for: a test running on the manual clock must not have
            // auto-advance switched back on underneath it, or a pending animation keeps the main
            // thread busy and Espresso.onIdle never returns.
            compose.mainClock.autoAdvance = !manualClock
        }
    }

    /**
     * Clicks a file row in the system picker, scrolling the list until the row is on screen.
     *
     * Downloads holds every finance fixture as well as the statements, and the picker lists the
     * newest rows first: the statements were pushed before them and sat below the fold, where a
     * plain find cannot see them. This is the one copy of that loop - the live reconciliation test
     * and the finance chat flow test both pick files this way - and it matches the exact name first
     * and a visible prefix second, because a narrow screen truncates a long file name.
     */
    protected fun pickerScrollTo(name: String, timeoutMs: Long = 20_000) {
        val device = androidx.test.uiautomator.UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            val row = runCatching { device.findObject(androidx.test.uiautomator.By.text(name)) }.getOrNull()
                ?: runCatching {
                    device.findObject(androidx.test.uiautomator.By.textStartsWith(name.take(14)))
                }.getOrNull()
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

    protected fun openDrawer() = withManualClock { tapDesc("القائمة") }

    protected fun drawer(label: String) = withManualClock {
        // Always open the drawer, then take the last match for the row.
        //
        // Two things were tried and both were worse. Skipping the open when the label was already
        // on screen misfired, because the chat shows "المشاريع" and "المخرجات" among its own
        // suggestions. Judging "already open" by the drawer's search row misfired too, because a
        // closed drawer keeps its content composed, and the retry that came with it tapped the row
        // a second time after it had already navigated. A drawer that is open absorbs the
        // hamburger tap harmlessly, so opening it unconditionally is the version that works.
        tapDesc("القائمة")
        // The drawer's rows are composed while it is still sliding in, so a click straight after
        // the hamburger lands on a row that is not where the semantics tree says it is: the click
        // is swallowed, the drawer closes on its own, and the test carries on believing it
        // navigated. Let the open animation finish first.
        compose.mainClock.advanceTimeBy(600)
        tapLast(label)
    }

    /**
     * Settings is reached the way a person reaches it: drawer, account row, then the settings row.
     *
     * The manual clock covers the taps only. The account row opens a ModalBottomSheet, and a sheet
     * composes its rows from its enter animation: with the clock frozen and nothing advancing it,
     * the sheet's own text never exists, so the tap after it waits out the whole timeout on a
     * screen that is not there. Each step advances the animation it just started, and the wait at
     * the end runs with the clock back on.
     */
    protected fun openSettings() {
        withManualClock {
            tapDesc("القائمة")
            // Same reason as drawer(): the account row is composed while the sheet is still
            // sliding in, and a click on a row that is not where the tree says it is gets
            // swallowed, leaving the app on the chat with no account sheet.
            compose.mainClock.advanceTimeBy(600)
            tap("على الجهاز")
            compose.mainClock.advanceTimeBy(1_000)
            tap("الإعدادات")
        }
        waitForText("المفاتيح والموديل")
    }

    protected fun openConnectorsFromSettings() {
        withManualClock {
            tapDesc("القائمة")
            compose.mainClock.advanceTimeBy(600)
            tap("على الجهاز")
            compose.mainClock.advanceTimeBy(1_000)
            tap("الإعدادات")
            tap("الكونكتورز")
        }
        waitForText("ضيف كونكتور")
    }
}
