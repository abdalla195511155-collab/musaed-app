package dev.musaed.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.musaed.app.ui.theme.MusaedTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The account sheet on its own: every row is there and every row answers. Drawn with the real
 * composable, which is the same thing the app shows from the drawer.
 */
class AccountSheetTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun everyRowInTheAccountSheetAnswers() {
        var last = ""
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                AccountSheet(
                    onDismiss = { last = "dismiss" },
                    onSettings = { last = "settings" },
                    onAddOns = { last = "addons" },
                    onMessage = { last = it }
                )
            }
        }

        compose.onNodeWithText("عبدالله أحمد").assertExists()

        compose.onNodeWithText("الإعدادات").performClick()
        assertEquals("settings", last)

        compose.onNodeWithText("التطبيقات والإضافات").performClick()
        assertEquals("addons", last)

        compose.onNodeWithText("اللغة").performClick()
        assertEquals("العربية (مصر) · English — v2", last)

        compose.onNodeWithText("مساعدة").performClick()
        assertEquals("مركز المساعدة في النسخة الجاية", last)

        compose.onNodeWithText("ترقية الخطة").performClick()
        assertEquals("مفيش خطط دلوقتي، بتدفع للمزوّد مباشرة", last)

        compose.onNodeWithText("تسجيل الخروج").performClick()
        assertEquals("مفيش حساب متوصل عشان تسجّل خروجه", last)
    }
}
