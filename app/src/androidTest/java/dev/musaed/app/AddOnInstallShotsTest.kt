package dev.musaed.app

import android.util.Log
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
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

        val scanFrom = System.currentTimeMillis()
        tap("استيراد من GitHub")
        waitForText("github.com/owner/repo")
        typeIntoField(0, "https://github.com/anthropics/knowledge-work-plugins/tree/main/finance")
        var scanned = false
        for (attempt in 1..2) {
            tap("افحص")
            scanned = runCatching {
                awaitTrue(120_000) { hasText("تثبيت") || hasText("GitHub رفض الطلب") }
            }.isSuccess
            if (scanned) break
        }
        assertTrue("the scan never reached the review screen", scanned && hasText("تثبيت"))
        step("scan took ${since(scanFrom)}s")

        val installFrom = System.currentTimeMillis()
        scrollToExactText("تثبيت")
        if (manualClock) compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onAllNodesWithText("تثبيت", substring = false).onFirst().performClick()
        var via = "touch"
        var landed = runCatching {
            awaitTrue(45_000) { Graph.extensions.records.value.any { it.name == "finance" } }
        }.isSuccess
        if (!landed) {
            // The touch does not always land here: the button is reached by a programmatic scroll
            // and the list re-places under the finger. The button's own click action needs no hit
            // testing, and the step line says which path worked.
            via = "semantics"
            compose.onAllNodesWithText("تثبيت", substring = false).onFirst()
                .performSemanticsAction(SemanticsActions.OnClick) { it() }
            landed = runCatching {
                awaitTrue(45_000) { Graph.extensions.records.value.any { it.name == "finance" } }
            }.isSuccess
        }
        assertTrue("the install did not land, neither by touch nor by the button's own action", landed)
        step("install took ${since(installFrom)}s via $via")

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
}
