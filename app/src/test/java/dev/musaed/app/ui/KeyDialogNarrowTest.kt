package dev.musaed.app.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isRoot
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
        // A dialog is a window of its own, so there are two roots here: the activity's and the
        // dialog's. onRoot() asserts exactly one root and fails with "found 2 nodes that satisfy
        // (isRoot)"; the dialog is the smaller of the two and it is what has to fit.
        val roots = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
        // One of the two roots is a zero-height placeholder, so the widest root is the window the
        // dialog is laid out in and the one node bounds are measured against.
        val dialogWidth = roots.maxByOrNull { it.size.width.toLong() * it.size.height }!!.size.width
        val mustFit = listOf(
            "OpenAI", "OpenRouter", "Groq", "Anthropic", "NVIDIA", "مزوّد تاني",
            "الاسم", "الرابط الأساسي", "الموديل", "مفتاح API",
            "سعر المليون دخل", "سعر المليون خرج", "حفظ", "إلغاء"
        )
        for (label in mustFit) {
            val nodes = compose.onAllNodesWithText(label, substring = true).fetchSemanticsNodes()
            assertTrue("the dialog has to show $label at all", nodes.isNotEmpty())
            for (node in nodes) {
                val box = node.boundsInRoot
                assertTrue(
                    "$label runs off the dialog: $box against a ${dialogWidth}px wide window",
                    box.left >= -1f && box.right <= dialogWidth + 1
                )
            }
        }
    }
}
