package dev.musaed.app

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dark mode is a real setting, so it gets a real check: the screen actually renders dark. */
class DarkModeTest : AppUiTest() {

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
        Graph.settings.update { it.copy(themeMode = "dark") }
    }

    private fun averageLuminance(): Double {
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        var total = 0.0
        var samples = 0
        var x = 0
        while (x < pixels.width) {
            var y = 0
            while (y < pixels.height) {
                val c = pixels[x, y]
                total += 0.299 * c.red + 0.587 * c.green + 0.114 * c.blue
                samples += 1
                y += 12
            }
            x += 12
        }
        return total / samples
    }

    @Test
    fun darkModeRendersADarkScreen() {
        waitForText("إيه اللي في دماغك")
        val luminance = averageLuminance()
        assertTrue("average luminance was $luminance, expected a dark screen", luminance < 0.5)
    }

    @Test
    fun lightModeRendersALightScreen() {
        Graph.settings.update { it.copy(themeMode = "light") }
        scenario.close()
        scenario = androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
        waitForText("إيه اللي في دماغك")

        val luminance = averageLuminance()
        assertTrue("average luminance was $luminance, expected a light screen", luminance > 0.5)
    }
}
