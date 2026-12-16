package dev.musaed.app

import androidx.test.uiautomator.UiDevice
import org.junit.Test

/**
 * Back out of the plugin import screen, on the device.
 *
 * The import screen is a destination in the app's own navigation graph, opened from the components
 * library, from the add-ons screen and from the drawer. A person who presses back there is going
 * back to where they came from, not closing the app. The file viewer had the same defect earlier
 * today and was fixed with a `BackHandler`; this holds the import screen to the same rule.
 *
 * The test starts on the import screen with the chat underneath it, which is the stack a person has
 * when they arrive there, presses the system back button, and asserts the chat is on screen and the
 * app is still in the foreground.
 */
class ImportBackTest : AppUiTest() {

    override val startRoute: String? get() = "extensions-import"

    override fun onBeforeLaunch() {
        // Without this the app opens on onboarding, which is not the stack a person has when they
        // reach the import screen, and the first wait would be looking at the wrong screen.
        skipOnboarding()
    }

    private val device: UiDevice
        get() = UiDevice.getInstance(
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        )

    @Test
    fun backFromTheImportScreenReturnsToTheChat() {
        // The import screen is up: its title is the one thing it always shows.
        waitForText("استيراد من GitHub", 20_000)

        device.pressBack()

        // The chat underneath is what a person expects, and the app is still the app: a closed
        // activity would leave no window to find this text in at all. The composer's own hint is
        // what the chat always shows; its welcome line only appears once a key is set up, and this
        // test does not set one.
        waitForText("اسأل أي حاجة", 20_000)
    }
}
