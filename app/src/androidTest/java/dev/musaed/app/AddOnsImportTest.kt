package dev.musaed.app

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The add-ons screen's own install dialog, against the real Claude plugin repository.
 *
 * He pasted https://github.com/anthropics/knowledge-work-plugins.git on a real phone and the
 * dialog answered "الريبو مفيهوش addon.json ولا SKILL.md", because that path only read a manifest
 * at the repository root. The repository keeps each plugin in its own folder behind a catalog, so
 * the dialog now offers the plugins and reads the one that is picked.
 */
class AddOnsImportTest : AppUiTest() {

    override val startRoute: String get() = "addons"

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
    }

    @Test
    fun the_clone_url_offers_the_plugins_in_the_repository() {
        tapDesc("ضيف إضافة")
        waitForText("owner/repo")
        typeIntoDialogField(0, "https://github.com/anthropics/knowledge-work-plugins.git")
        tapExact("معاينة")

        // The repository has no manifest at its root: the answer is its plugins, not a refusal.
        assertTrue(
            "the dialog did not offer the repository's plugins; it says: ${screenText().take(400)}",
            waitForTextOrFalse("finance", 120_000)
        )
        step("choices shown: ${screenText().take(400)}")

        tap("finance")
        assertTrue(
            "picking finance did not reach the review screen; it says: ${screenText().take(400)}",
            waitForTextOrFalse("مراجعة الإضافة", 120_000)
        )
        assertTrue(
            "the review does not name the folder that will be installed: ${screenText().take(400)}",
            hasText("knowledge-work-plugins/finance")
        )
        step("review shown: ${screenText().take(400)}")
        tapExact("إلغاء")
    }

    @Test
    fun the_finance_folder_link_previews_directly() {
        tapDesc("ضيف إضافة")
        waitForText("owner/repo")
        typeIntoDialogField(0, "https://github.com/anthropics/knowledge-work-plugins/tree/main/finance")
        tapExact("معاينة")

        assertTrue(
            "the folder link did not reach the review screen; it says: ${screenText().take(400)}",
            waitForTextOrFalse("مراجعة الإضافة", 120_000)
        )
        assertTrue(
            "the review does not name the folder: ${screenText().take(400)}",
            hasText("knowledge-work-plugins/finance")
        )
        step("review shown: ${screenText().take(400)}")
        tapExact("إلغاء")
    }

    private fun waitForTextOrFalse(text: String, timeoutMs: Long): Boolean =
        runCatching { awaitTrue(timeoutMs) { hasText(text) } }.isSuccess

    private fun step(name: String) = android.util.Log.i("MusaedShots", "step: $name")
}
