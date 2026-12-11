package dev.musaed.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** First run: what he sees before anything is configured, and that it ends in the app. */
class OnboardingTest : AppUiTest() {

    @Test
    fun firstRunShowsOnboardingPicksThemeAndEntersTheApp() {
        waitForText("أهلاً بيك في مساعد")

        // The three sections are all on screen before the user commits to anything.
        assertTrue(hasText("المظهر"))
        assertTrue(hasText("اللغة"))
        assertTrue(hasText("الخصوصية"))

        tap("غامق")
        assertEquals("dark", Graph.settings.settings.value.themeMode)
        tap("فاتح")
        assertEquals("light", Graph.settings.settings.value.themeMode)

        tap("يلا نبدأ")
        waitForText("افتح الإعدادات")
        assertTrue(Graph.settings.settings.value.onboardingDone)
    }
}
