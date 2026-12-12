package dev.musaed.app

import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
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

        // The GitHub token field sits right below it, in a row with its own "حفظ" button.
        // Indexes are the wrong tool on this screen: it is a LazyColumn, so which fields are
        // composed depends on where it is scrolled, and typeIntoField(1) typed into whichever
        // field happened to be second. Anchor on the row instead: the field whose sibling is the
        // save button, and the save button whose sibling is a field. tapExact("حفظ") alone could
        // not work, because the row is a separate list item and was not composed until scrolled to.
        scrollToText("توكن GitHub")
        // Qualified on purpose: AppUiTest has its own hasText(String): Boolean, and an unqualified
        // hasText here resolves to that member, not to the SemanticsMatcher. That is a compile
        // error, and it is exactly what broke the first attempt at this fix.
        val saveLabel = androidx.compose.ui.test.hasText("حفظ")
        // The field is the one carrying the show/hide eye, which nothing else on this screen has.
        // The sibling-save-button match alone was ambiguous: the system prompt field also sits in a
        // row with a save button ("حفظ التعليمات"), so two nodes matched and the click threw.
        val tokenField = compose.onNode(
            hasSetTextAction() and androidx.compose.ui.test.hasAnyDescendant(
                androidx.compose.ui.test.hasContentDescription("إظهار التوكن", substring = true)
            )
        )
        // Text entry needs the field focused; the node is found by its sibling rather than by a
        // tap, so nothing has focused it yet and the previous attempt failed with "Failed to
        // perform text input".
        tokenField.performClick()
        tokenField.performTextClearance()
        tokenField.performTextInput("ghp_instrumented_token")
        compose.onNode(saveLabel and hasAnySibling(hasSetTextAction())).performClick()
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
