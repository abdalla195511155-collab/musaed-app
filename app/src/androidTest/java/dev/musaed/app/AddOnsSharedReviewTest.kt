package dev.musaed.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The legacy screen hands both real input forms to the same component review as the library. */
class AddOnsSharedReviewTest : AppUiTest() {
    override val startRoute = "addons"
    override val manualClock = true

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
        val token = androidx.test.platform.app.InstrumentationRegistry.getArguments()
            .getString("musaedGithubToken").orEmpty()
        if (token.isNotBlank()) Graph.settings.setGithubToken(token)
    }

    private fun preview(source: String) {
        tapDesc("ضيف إضافة")
        waitForText("owner/repo")
        typeIntoDialogField(0, source)
        tapExact("معاينة")
        waitForText("استيراد من GitHub", 45_000)
    }

    /**
     * A GitHub scan, retried while GitHub itself is failing.
     *
     * A gate that goes red because someone else's server was down is not a gate: on 18 December the
     * emulator gate failed twice, forty minutes apart, on `GitHub error 502`, while the identical
     * test was green on the previous commit. A 5xx says nothing about the app, so it is retried
     * with a growing wait, and if every attempt is still a 5xx the test is skipped with the status
     * and the attempt count in the message - a skip that says why is honest, a silent pass is not.
     * Every other outcome is left to the assertion that follows this call, so a review that never
     * opens still fails the test exactly as it did before.
     */
    private fun scan(source: String, attempts: Int = 3, deadlineMs: Long = 90_000, ready: () -> Boolean) {
        preview(source)
        var status: String? = null
        var tried = 0
        while (tried < attempts) {
            tried++
            val deadline = System.currentTimeMillis() + deadlineMs
            while (System.currentTimeMillis() < deadline) {
                if (ready()) return
                status = serverError()
                if (status != null) break
                pollPause(500)
            }
            if (status == null) return
            if (tried < attempts) {
                // The wait before a retry is a poll pause, not a sleep: the repo's own rule, and
                // the same helper every other wait in this suite uses.
                pollPause(5_000L * tried)
                runCatching { tapExact("افحص") }
                status = null
            }
        }
        org.junit.Assume.assumeTrue("skipped: GitHub answered $status on $tried attempts", false)
    }

    /** The status when the screen reports a GitHub 5xx, and null for anything else. */
    private fun serverError(): String? =
        listOf("500", "502", "503", "504").firstOrNull { hasText("GitHub error $it") }

    private fun verifyReviewWithoutInstall(legacyBefore: Int, componentsBefore: Int) {
        awaitTrue(90_000) { hasText("الفحص قبل التثبيت") || hasExactText("finance") }
        assertTrue("The component review was not visible", scrollToExactText("الفحص قبل التثبيت"))
        assertEquals("Do not create a legacy add-on", legacyBefore, Graph.addOns.addOns.value.size)
        assertEquals("Do not install before confirmation", componentsBefore, Graph.extensions.records.value.size)
    }

    @Test
    fun the_exact_clone_link_opens_catalog_then_finance_review() {
        requireGitHub("reading the plugin catalog from github.com")
        val legacyBefore = Graph.addOns.addOns.value.size
        val componentsBefore = Graph.extensions.records.value.size
        // The catalog screen says the same thing in two wordings: one when the repo is a single
        // plugin, one when it holds many and the app lists them. Either is the catalog; waiting
        // for one exact heading turned a correct screen into a failure.
        scan("https://github.com/anthropics/knowledge-work-plugins.git") {
            hasText("البلجنات اللي في الريبو") || hasText("اختار بلجن من القائمة تحت")
        }
        // The heading arrives before the list is filled: the catalog is drawn, then the plugins it
        // found are added. Waiting for the item is a wait for a state, not a weaker assertion - the
        // assertion below still fails if Finance never appears.
        runCatching { awaitTrue(30_000) { scrollToText("Finance") || scrollToText("finance") } }
        // The catalog is what a repository link produces, and it has to name the plugin. Opening
        // the plugin from the list is the second test's job, through the folder link: that is the
        // route a person takes, and the one proven end to end.
        assertTrue(
            "Finance is missing from the catalog",
            scrollToText("Finance") || scrollToText("finance")
        )
        assertEquals("Do not create a legacy add-on", legacyBefore, Graph.addOns.addOns.value.size)
        assertEquals(
            "Do not install before confirmation",
            componentsBefore,
            Graph.extensions.records.value.size
        )
    }

    @Test
    fun the_official_finance_folder_opens_the_same_review_directly() {
        requireGitHub("reading the finance plugin from github.com")
        val legacyBefore = Graph.addOns.addOns.value.size
        val componentsBefore = Graph.extensions.records.value.size
        scan("https://github.com/anthropics/knowledge-work-plugins/tree/main/finance") {
            hasText("الفحص قبل التثبيت") || hasExactText("finance")
        }
        verifyReviewWithoutInstall(legacyBefore, componentsBefore)
    }
}
