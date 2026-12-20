package dev.musaed.app

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The route a person takes to Settings: drawer, then the account row at the bottom, then
 * «الإعدادات» in the sheet that opens.
 *
 * This exists because a device test once reported that the row did not open the sheet, and the
 * difference between «the app has a dead route» and «the test tapped something that was not there
 * yet» is the difference between a product bug and a harness bug. So the row is tapped by
 * coordinates here, on the bounds of what is on screen, the way a finger reaches it - not by a
 * selector - and each screen on the way is photographed.
 *
 * Settings is where the API keys, the model picker and the allow-all switch live. If this route is
 * dead, nothing on the device can reach any of them.
 */
class SettingsRouteProbeTest : AppUiTest() {

    override val manualClock = true
    private val device get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    override fun onBeforeLaunch() {
        skipOnboarding()
    }

    @Test
    fun the_account_row_opens_the_sheet_and_settings_is_one_row_further() {
        // 1) The drawer, and the row as it actually is on screen.
        tapDesc("القائمة")
        compose.mainClock.advanceTimeBy(600)
        shoot("40-drawer")

        val row = device.wait(Until.findObject(By.textContains("على الجهاز")), 10_000)
        assertTrue("the account row is on screen in the drawer", row != null)
        val bounds = row!!.visibleBounds
        Log.i("MusaedUi", "account row bounds: $bounds")

        // 2) A tap by coordinates on the row, not a tap by text: whatever a selector thinks, this
        // is what a finger does.
        device.click(bounds.centerX(), bounds.centerY())
        compose.mainClock.advanceTimeBy(1_000)

        // The sheet's own rows are what say it opened: none of them exists in the drawer. The
        // picture comes after that, not before it: a sheet is a window of its own and its rows are
        // composed from its enter animation, so a picture taken on the tap catches the chat behind.
        awaitTrue(30_000) { hasText("تسجيل الخروج") }
        assertTrue("the sheet says who is signed in", hasText("مش مسجل دخول"))
        shoot("41-account-sheet")

        // 3) And Settings is the first row in it.
        tap("الإعدادات")
        compose.mainClock.advanceTimeBy(1_000)
        awaitTrue(30_000) { hasText("المفاتيح والموديل") }
        shoot("42-settings")
    }
}
