package dev.musaed.app

import android.util.Log
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.IntSize
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One thing only: install the finance add-on from github.com for real, and photograph it inside
 * the app.
 *
 * The live reconciliation test does this too, but it then runs a whole turn, so the picture he
 * asked for only arrived after fifteen minutes of work that had nothing to do with it - and on the
 * run that timed out, the picture was taken and the turn behind it never finished. This class
 * stops at the picture, and logs how long each part took, so "why is it slow" is a number rather
 * than a guess.
 */
class AddOnInstallShotsTest : AppUiTest() {

    override val startRoute: String? get() = null
    override val manualClock: Boolean get() = true

    override fun onBeforeLaunch() {
        skipOnboarding()
        // Without a key the app opens on its add-key empty state and the library screen is never
        // reachable, so this test waited for an import screen it could not get to. Every other UI
        // test that needs a usable app seeds one the same way.
        seedKey()
    }

    @Test
    fun the_finance_add_on_is_installed_and_photographed() {
        val started = System.currentTimeMillis()
        // Start from nothing installed. The emulator's AVD is cached between runs, so a copy left
        // by an earlier run makes the install finish in zero seconds and hides whether the button
        // works at all: the record is already there before anyone taps.
        Graph.extensions.records.value
            .filter { it.name == "finance" }
            .forEach { Graph.extensions.uninstall(it.id) }
        step("removed any earlier copy: " + Graph.extensions.records.value.joinToString(",") { it.name })
        step("open the library")
        drawer("مكتبة المكوّنات")
        waitForText("استيراد من GitHub")
        step("library open after ${since(started)}s")

        // The scan is the only network call in this suite, so a scan that hung and a network that
        // was gone produced the same failure. This measures GitHub from inside the emulator first,
        // in the same test, so the log says which of the two it was.
        val probe = githubProbe()
        step("github from the emulator: $probe")

        val scanFrom = System.currentTimeMillis()
        // The library screen's own import button, not the drawer row with the same words: a closed
        // drawer keeps its content composed, so the last match is the offscreen row and clicking
        // it does nothing. The screen's button comes first in the tree. The wait below decides.
        tap("استيراد من GitHub")
        awaitTrue(20_000) { hasText("الصق لينك ريبو GitHub") }
        awaitTrue(15_000) { fieldCount() > 0 }
        typeIntoField(0, "https://github.com/anthropics/knowledge-work-plugins/tree/main/finance")
        // Three things can happen after the tap, and they mean different things: the review screen
        // (the scan worked), the app's own error banner or refusal (the scan failed and says why),
        // or neither inside the ceiling (still scanning, or the tap did nothing). Waiting only for
        // the review screen reported the same sentence for all three, so a run that sat there for
        // 242 s looked exactly like a run the app refused, and the cause was a guess.
        var reviewed = false
        var lastSaid = "the scan was never tapped"
        for (attempt in 1..2) {
            val attemptFrom = System.currentTimeMillis()
            tap("افحص")
            val settled = runCatching {
                awaitTrue(SCAN_CEILING_MS) { reviewShown() || failedShown() }
            }.isSuccess
            lastSaid = when {
                reviewShown() -> "the review screen"
                failedShown() -> "a message from the app: ${saidSoFar()}"
                !settled -> "still scanning after ${since(attemptFrom)}s, nothing said: ${saidSoFar()}"
                else -> "something else on screen: ${saidSoFar()}"
            }
            step("scan attempt $attempt settled after ${since(attemptFrom)}s with $lastSaid")
            reviewed = reviewShown()
            if (reviewed) break
            // A second tap only means something when the first one finished: while the scan is
            // running the button ignores taps, and a blind retry buys another two minutes of the
            // same silence.
            if (!settled) break
        }
        assertTrue(
            "the scan never reached the review screen; last attempt: $lastSaid; " +
                "github from the emulator: $probe",
            reviewed
        )
        step("scan took ${since(scanFrom)}s")

        val installFrom = System.currentTimeMillis()
        scrollToExactText("تثبيت")
        if (manualClock) compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()

        // Before tapping, the button has to be somewhere a finger can reach. A Compose click aims at
        // the node's centre, so a centre below the window is a tap that goes nowhere and looks
        // exactly like a button that does not work. Assert the geometry first and fail with the
        // numbers: a tap around a broken button is how a broken button ships.
        val node = compose.onAllNodesWithText("تثبيت", substring = false).onFirst().fetchSemanticsNode()
        val bounds = node.boundsInRoot
        val window = runCatching { compose.onRoot().fetchSemanticsNode().size }.getOrElse {
            val dm = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics
            IntSize(dm.widthPixels, dm.heightPixels)
        }
        step(
            "install button bounds ${bounds.left},${bounds.top}..${bounds.right},${bounds.bottom} " +
                "in a ${window.width}x${window.height} window, centre " +
                "${bounds.center.x},${bounds.center.y}"
        )
        val inside = bounds.left >= 0f && bounds.top >= 0f &&
            bounds.right <= window.width && bounds.bottom <= window.height
        assertTrue(
            "the install button is not fully inside the window, so the tap could not reach it: " +
                "bounds ${bounds.left},${bounds.top}..${bounds.right},${bounds.bottom} " +
                "in ${window.width}x${window.height}",
            inside
        )

        compose.onAllNodesWithText("تثبيت", substring = false).onFirst().performClick()
        val landed = runCatching {
            awaitTrue(20_000) { Graph.extensions.records.value.any { it.name == "finance" } }
        }.isSuccess
        if (!landed) {
            // The button is inside the window, it is the node the tap aimed at, and the install still
            // did not happen. That is the app, not the test. Capture the state and fail here: the
            // button's own click action would install it without a finger ever reaching it, and a
            // green run on that path would hide a button that does not work.
            shoot("install-tap-did-not-land")
            val after = runCatching {
                compose.onAllNodesWithText("تثبيت", substring = false).onFirst().fetchSemanticsNode()
            }.getOrNull()
            step(
                "after the tap the button is " + (if (after == null) "gone" else
                    "still there at ${after.boundsInRoot.left},${after.boundsInRoot.top}.." +
                        "${after.boundsInRoot.right},${after.boundsInRoot.bottom}") +
                    ", installed=" + Graph.extensions.records.value.joinToString(",") { it.name }
            )
            throw AssertionError(
                "the install tap did not land: the button is fully inside the " +
                    "${window.width}x${window.height} window at " +
                    "${bounds.left},${bounds.top}..${bounds.right},${bounds.bottom}, was clicked " +
                    "by touch, and after 20s nothing is installed. Test artefact is ruled out by " +
                    "the bounds, so this is the button."
            )
        }
        step("install took ${since(installFrom)}s via touch")

        val shotFrom = System.currentTimeMillis()
        back()
        waitForText("finance", 20_000)
        shoot("addons-list-finance")
        tap("finance")
        awaitTrue(20_000) { hasText("المهارات") || hasText("skills") }
        shoot("addon-finance-open")
        step("navigation and pictures took ${since(shotFrom)}s")
        step("total ${since(started)}s")
    }

    private fun since(from: Long) = (System.currentTimeMillis() - from) / 1000

    private fun step(name: String) = Log.i("MusaedShots", "step: $name")

    /** The review screen's own button, exactly: "التثبيت فشل" also contains the word as a substring. */
    private fun reviewShown() = compose
        .onAllNodesWithText("تثبيت", substring = false)
        .fetchSemanticsNodes()
        .isNotEmpty()

    /** The app said something back: an error banner, or its own refusal of the repository. */
    private fun failedShown() = hasText("رفض") || hasText("خطأ") || hasText("فشل")

    /** The sentence the app is showing, so a failure names the app's words and not the test's. */
    private fun saidSoFar(): String {
        val onScreen = screenText()
        val line = onScreen.split(" | ")
            .firstOrNull { it.contains("خطأ") || it.contains("رفض") || it.contains("فشل") }
        return line ?: onScreen.take(400)
    }

    /**
     * Whether this emulator can reach GitHub at all, measured here instead of assumed. It runs off
     * the main thread because a socket on the main thread throws instead of answering.
     */
    private fun githubProbe(): String {
        val began = System.currentTimeMillis()
        var said = "the probe did not finish within 15s"
        val worker = Thread {
            said = runCatching {
                val connection = java.net.URL("https://api.github.com/rate_limit")
                    .openConnection() as java.net.HttpURLConnection
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                try {
                    "HTTP ${connection.responseCode} in ${System.currentTimeMillis() - began}ms"
                } finally {
                    connection.disconnect()
                }
            }.getOrElse {
                "failed in ${System.currentTimeMillis() - began}ms: " +
                    "${it.javaClass.simpleName}: ${it.message}"
            }
        }
        worker.start()
        worker.join(15_000)
        return said
    }

    private companion object {
        /** How long one scan may take before the test calls it stuck and says what it saw. */
        const val SCAN_CEILING_MS = 120_000L
    }
}
