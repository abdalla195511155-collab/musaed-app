package dev.musaed.app

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pictures of the two things the owner reported on his own key sheet: values clipped on their
 * leading side by the right-to-left layout, and the model being typed instead of chosen.
 *
 * Nothing here asserts pixels. It drives the real screens and saves a PNG of each, so the claim
 * "fixed" arrives with a picture of the app rather than a description of one.
 */
class KeySheetShotsTest : AppUiTest() {

    override val startRoute: String get() = "settings"

    override fun onBeforeLaunch() {
        skipOnboarding()
        // The owner's phone is dark, and a picture taken in the emulator's default light mode is
        // not a picture of what he will see. The app follows the system theme, so the theme is set
        // here rather than left to whichever mode the runner booted in.
        Graph.settings.setThemeMode("dark")
        seedKey(
            label = "NVIDIA",
            baseUrl = "https://integrate.api.nvidia.com/v1",
            model = "nvidia/nemotron-3.5-super-vl-120b-a12b",
            apiKey = "nvapi-instrumented-test"
        )
    }

    /**
     * The whole screen, not the Compose root.
     *
     * A dialog is its own window: capturing the activity's root photographs the settings list
     * behind the sheet, which is exactly what the first attempt produced - three identical pictures
     * of the screen underneath. The device's own screenshot is what a person sees.
     */
    private fun capture(name: String) {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "screenshots")
            .apply { mkdirs() }
        val file = File(dir, "$name.png")
        assertTrue("the picture $name was not taken", device.takeScreenshot(file))
    }

    @Test
    fun theSearchProviderSectionIsOnTheSettingsScreen() {
        waitForText("المفاتيح والموديل")
        assertTrue("the search section is reachable", scrollToText("البحث في الويب"))
        capture("05-search-provider")
        assertTrue("the performance card is reachable", scrollToText("الأداء"))
        capture("06-performance")
    }

    /**
     * Memory has to be readable, not just written: the section shows every line the app keeps and
     * a way to drop it, so the picture is of real notes on the real screen.
     */
    @Test
    fun theMemorySectionShowsWhatIsKept() {
        Graph.memory.remember("بيسلّم التقارير بصيغة PDF", source = "user")
        Graph.memory.remember("دفتر الأستاذ بتاع شركة النور", scope = "chat-demo")
        waitForText("المفاتيح والموديل")
        // The section lives below the fold in a lazy list: its rows do not exist until the list
        // has scrolled to them, so performScrollTo on the text itself has nothing to hold. Scroll
        // the list to the node instead, then let the frame settle before taking the picture.
        assertTrue("the memory section is reachable", scrollToText("اللي التطبيق فاكره عنك"))
        capture("07-memory")
    }

    @Test
    fun theKeySheetShowsItsWholeValuesAndOffersTheModels() {
        waitForText("المفاتيح والموديل")
        tapDesc("تعديل")
        waitForText("تعديل المفتاح")
        // The whole base URL and the whole model id have to be on screen here: that is the defect.
        capture("01-key-sheet")

        tapDesc("اختَر الموديل")
        waitForText("مش في القائمة؟ اكتبه")
        capture("02-model-list")

        tap("nemotron 3 ultra 550b a55b")
        waitForText("تعديل المفتاح")
        // The sheet has to have taken the pick before the picture is worth anything: waiting only
        // for the sheet to be back produced a frame identical to 01, which proves nothing.
        // The field shows the model's id, not the list's display name: asking for the name back
        // searched for something the sheet never shows and failed on a correct pick.
        assertTrue("the chosen model is on the sheet", scrollToText("nemotron-3-ultra-550b-a55b"))
        capture("03-model-chosen")

        // The prices live below the fold; the earlier pictures could not show whether their values
        // are clipped, which is half of what the owner reported.
        // The key sheet is a plain scrolling column, not a lazy list: every field is composed even
        // when it is off screen, so scrollToText finds the text and returns without scrolling, and
        // the picture came out identical to 03. performScrollTo moves the column itself.
        compose.onNodeWithText("سعر المليون دخل").performScrollTo()
        compose.waitForIdle()
        capture("04-prices")
    }
}
