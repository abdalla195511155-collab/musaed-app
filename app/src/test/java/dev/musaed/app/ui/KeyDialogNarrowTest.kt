package dev.musaed.app.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodes
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.ApiKey
import dev.musaed.app.ui.settings.KeyEditorDialog
import dev.musaed.app.ui.theme.MusaedTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The add-key dialog on a phone narrower than the one it was built on.
 *
 * A real screenshot from the account holder's phone showed the whole dialog wider than the screen:
 * the title cut off at the right, the provider chips squeezed until "Groq" read as "Gro" over "q",
 * the Anthropic chip reduced to three characters a line, the base URL showing "s://api.openai..."
 * with its scheme off the left edge, and the bottom buttons pushed past the edge. One Row of chips
 * that could not wrap made the dialog's content wider than the window, and everything else paid.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-rSA-ldrtl-w320dp-h640dp-xhdpi", application = Application::class)
class KeyDialogNarrowTest {

    @get:Rule
    val compose = createComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun render() {
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                KeyEditorDialog(
                    initial = ApiKey(label = "", apiKey = ""),
                    isNew = true,
                    onDismiss = {},
                    onSave = {}
                )
            }
        }
    }

    @Test
    fun every_control_is_on_screen_at_three_hundred_and_twenty_dp() {
        render()
        // A dialog is its own window, so there is more than one root: the screen is the largest.
        val screen = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
            .maxBy { it.boundsInRoot.width * it.boundsInRoot.height }
            .boundsInRoot
        // What has to be there for the dialog to be usable, and what his screenshot showed
        // clipped: the provider choices, the way in for any other provider, the fields a key
        // needs, and the two buttons.
        val mustExist = listOf(
            "OpenAI", "OpenRouter", "Groq", "Anthropic", "NVIDIA", "مزوّد تاني",
            "الاسم", "الرابط الأساسي", "الموديل", "مفتاح API", "حفظ", "إلغاء"
        )
        for (label in mustExist) {
            assertTrue(
                "the dialog has to show $label at all",
                compose.onAllNodesWithText(label, substring = true, useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            )
        }
        // Every node the dialog draws, including the price row that used to push the buttons off
        // the edge, has to sit inside the screen. A label that is not drawn cannot be clipped.
        val everything = mustExist + listOf("سعر المليون دخل", "سعر المليون خرج")
        for (label in everything) {
            for (node in compose.onAllNodesWithText(label, substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes()) {
                val box = node.boundsInRoot
                assertTrue(
                    "$label runs off the screen: $box against $screen",
                    box.left >= screen.left - 1 && box.right <= screen.right + 1
                )
            }
        }
    }
}
