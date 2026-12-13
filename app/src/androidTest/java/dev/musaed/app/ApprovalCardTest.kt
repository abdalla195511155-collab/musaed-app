package dev.musaed.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.musaed.app.data.ToolApproval
import dev.musaed.app.ui.chat.ToolApprovalCard
import dev.musaed.app.ui.theme.MusaedTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The approval card in the conversation: the three decisions it offers. Drawn on the device with
 * the real composable; the tool loop behind it is covered by the JVM tests.
 */
class ApprovalCardTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun allowOnceAlwaysAllowAndDeny() {
        var decision = ""
        val approval = ToolApproval(
            id = "call-1",
            server = "سيرفر الاختبار",
            tool = "write_file",
            argumentsJson = """{"path":"notes.md"}"""
        )
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                ToolApprovalCard(
                    approval = approval,
                    onAllowOnce = { decision = "once" },
                    onAlways = { decision = "always" },
                    onDeny = { decision = "deny" }
                )
            }
        }

        // What a person decides on is a sentence, not a wire name: neither the tool's id nor the
        // server it came from is anywhere on the card's face.
        compose.onNodeWithText("أداة هتشتغل على notes.md").assertIsDisplayed()
        compose.onNodeWithText("write_file").assertDoesNotExist()
        compose.onNodeWithText("سيرفر الاختبار", substring = true).assertDoesNotExist()

        compose.onNodeWithText("السماح مرة").performClick()
        assertEquals("once", decision)

        compose.onNodeWithText("السماح دايماً").performClick()
        assertEquals("always", decision)

        compose.onNodeWithText("رفض").performClick()
        assertEquals("deny", decision)

        // The id and the server are still there for support, one tap away.
        compose.onNodeWithText("التفاصيل التقنية").performClick()
        compose.onNodeWithText("سيرفر الاختبار · write_file").assertIsDisplayed()
    }
}
