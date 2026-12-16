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
        preview("https://github.com/anthropics/knowledge-work-plugins.git")
        // The catalog screen says the same thing in two wordings: one when the repo is a single
        // plugin, one when it holds many and the app lists them. Either is the catalog; waiting
        // for one exact heading turned a correct screen into a failure.
        awaitTrue(90_000) {
            hasText("البلجنات اللي في الريبو") || hasText("اختار بلجن من القائمة تحت")
        }
        assertTrue("Finance is missing from the catalog", scrollToText("Finance") || scrollToText("finance"))
        // A row is a card: a tap aimed at its text does not always reach the card's own click, so
        // the tap is sent to where the text is.
        // The catalog is long: a row below the fold cannot be tapped, so it is scrolled to first.
        val row = if (hasText("Finance")) "Finance" else "finance"
        scrollToText(row)
        tapRowStartingWith(row)
        verifyReviewWithoutInstall(legacyBefore, componentsBefore)
    }

    @Test
    fun the_official_finance_folder_opens_the_same_review_directly() {
        requireGitHub("reading the finance plugin from github.com")
        val legacyBefore = Graph.addOns.addOns.value.size
        val componentsBefore = Graph.extensions.records.value.size
        preview("https://github.com/anthropics/knowledge-work-plugins/tree/main/finance")
        verifyReviewWithoutInstall(legacyBefore, componentsBefore)
    }
}
