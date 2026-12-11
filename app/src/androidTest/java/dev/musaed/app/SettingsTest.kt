package dev.musaed.app

import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every control on the settings screen, one tap each. */
class SettingsTest : AppUiTest() {

    override val startRoute: String get() = "settings"

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey(label = "المفتاح الأساسي")
    }

    @Test
    fun togglesAndAppearance() {
        waitForText("المفاتيح والموديل")

        // Auto failover: the key card's switch is first, this one is the last toggle on screen.
        assertTrue(Graph.settings.settings.value.autoFailover)
        scrollToText("تبديل المفاتيح تلقائياً")
        val failoverSwitch = compose.onAllNodes(isToggleable()).fetchSemanticsNodes().size - 1
        compose.onAllNodes(isToggleable())[failoverSwitch].performClick()
        compose.waitForIdle()
        assertFalse(Graph.settings.settings.value.autoFailover)

        tap("غامق")
        assertEquals("dark", Graph.settings.settings.value.themeMode)
        tap("فاتح")
        assertEquals("light", Graph.settings.settings.value.themeMode)
        tap("حسب النظام")
        assertEquals("system", Graph.settings.settings.value.themeMode)

        // The storage card is below the fold; scroll to it before reading it.
        scrollToText("التخزين")
        assertTrue(hasText("من 5 ج.ب"))
    }

    @Test
    fun promptTokenAndDiagnosticsReport() {
        waitForText("المفاتيح والموديل")

        // The system prompt field is the first text field in its section.
        scrollToText("تعليمات النظام")
        typeIntoField(0, "ردود قصيرة بالعربي")
        tap("حفظ التعليمات")
        assertEquals("ردود قصيرة بالعربي", Graph.settings.settings.value.systemPrompt)

        // The GitHub token field sits right below it, and its save button says only "حفظ".
        scrollToText("تعليمات النظام")
        typeIntoField(1, "ghp_instrumented_token")
        tapExact("حفظ")
        assertEquals("ghp_instrumented_token", Graph.settings.settings.value.githubToken)

        // The diagnostics report is built and then shown, with a copy action.
        tap("اعمل تقرير")
        waitForText("تقرير الجهاز")
        assertTrue(hasText("Musaed diagnostics"))
        tap("نسخ")
        waitGone("تقرير الجهاز")
    }

    @Test
    fun theConnectorsRowOpensConnectors() {
        waitForText("المفاتيح والموديل")
        tap("الكونكتورز")
        waitForText("ضيف كونكتور")
    }
}
