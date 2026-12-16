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

    /**
     * The screen starts on the plugin's own folder link. This test used to walk the library
     * screen, tap its import button, type the link and tap "افحص" — and a tap that landed on the
     * wrong one of two nodes with the same words left the screen with no plan, while the app's
     * own static copy ("the app refuses code and says so") was read by this test as an error
     * banner. Starting on the route the app itself navigates to removes both.
     */
    override val startRoute: String
        get() = "extensions-import?source=" + android.net.Uri.encode(FINANCE_FOLDER)

    override val manualClock: Boolean get() = true

    override fun onBeforeLaunch() {
        skipOnboarding()
        // Without a key the app opens on its add-key empty state and the library screen is never
        // reachable, so this test waited for an import screen it could not get to. Every other UI
        // test that needs a usable app seeds one the same way.
        seedKey()
        // The workflow's own GitHub token, when it has one: unauthenticated reads are 60 an hour
        // per IP, which a suite that reads a 123-plugin repository runs through.
        val token = InstrumentationRegistry.getArguments().getString("musaedGithubToken").orEmpty()
        if (token.isNotBlank()) Graph.settings.setGithubToken(token)
    }

    @Test
    fun the_finance_add_on_is_installed_and_photographed() {
        requireGitHub("installing the finance add-on")
        val started = System.currentTimeMillis()
        // Start from nothing installed. The emulator's AVD is cached between runs, so a copy left
        // by an earlier run makes the install finish in zero seconds and hides whether the button
        // works at all: the record is already there before anyone taps.
        Graph.extensions.records.value
            .filter { it.name == "finance" }
            .forEach { Graph.extensions.uninstall(it.id) }
        step("removed any earlier copy: " + Graph.extensions.records.value.joinToString(",") { it.name })

        // The scan is the only network call in this suite, so a scan that hung, a network that was
        // gone and a rate-limited runner produced the same failure. This measures a real read from
        // inside the emulator first, so the log says which of the three it was.
        val probe = githubProbe()
        step("github from the emulator: $probe")

        val scanFrom = System.currentTimeMillis()
        val reviewed = runCatching { awaitTrue(SCAN_CEILING_MS) { reviewShown() } }.isSuccess
        step("scan settled after ${since(scanFrom)}s, review=$reviewed")
        assertTrue(
            "the scan of $FINANCE_FOLDER never reached the review screen. On screen: " +
                screenText().take(600) + " · github from the emulator: $probe",
            reviewed
        )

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
        // The screen says the component is installed and offers the library itself: the import
        // screen has no drawer, and back() from a deep link lands on the chat.
        tap("افتح المكتبة")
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

    /**
     * The review is what the scan produces, and it says so at its top: "الفحص قبل التثبيت".
     *
     * This used to look for the install button, which is further down the sheet and only exists
     * once the sheet is scrolled — so a scan that had worked perfectly was reported as one that
     * never reached the review.
     */
    private fun reviewShown() = hasText("الفحص قبل التثبيت")

    /**
     * Whether this emulator can reach GitHub at all, measured here instead of assumed. It runs off
     * the main thread because a socket on the main thread throws instead of answering.
     */
    private fun githubProbe(): String {
        val began = System.currentTimeMillis()
        var said = "the probe did not finish within 15s"
        val worker = Thread {
            said = runCatching {
                val connection = java.net.URL(
                    "https://api.github.com/repos/anthropics/knowledge-work-plugins"
                )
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
        /** The plugin's own folder, which is the link a person actually copies. */
        const val FINANCE_FOLDER =
            "https://github.com/anthropics/knowledge-work-plugins/tree/main/finance"

        /** How long one scan may take before the test calls it stuck and says what it saw. */
        const val SCAN_CEILING_MS = 120_000L
    }
}
