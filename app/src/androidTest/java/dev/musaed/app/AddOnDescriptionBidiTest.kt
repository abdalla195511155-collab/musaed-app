package dev.musaed.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.musaed.app.ui.extensions.AddOnDescription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The add-on card sits on an RTL screen but its description is a Latin sentence ending in a period.
 *
 * The picture of the finance add-on showed the last line reading ".keeping your books clean": the
 * period had been reordered to the visual front because the paragraph took its direction from the
 * layout. A screenshot catches that only if someone reads it, so these assertions read the laid-out
 * text instead: the paragraph must be LTR, the period must sit at the right end of its own line,
 * and the whole block must stay inside the width it was given.
 */
class AddOnDescriptionBidiTest {

    @get:Rule
    val compose = createComposeRule()

    private val description =
        "Streamline finance and accounting workflows, from journal entries and reconciliation to " +
            "financial statements and variance analysis. Keep your books clean."

    @Test
    fun a_latin_description_keeps_its_period_at_the_end_of_the_line() {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Box(Modifier.width(260.dp)) {
                    AddOnDescription(description, Modifier.testTag("addon-description"))
                }
            }
        }

        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("addon-description")
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val l = results.first()

        assertEquals(
            "the paragraph direction comes from the content, not the RTL screen",
            TextDirection.Ltr,
            l.layoutInput.style.textDirection
        )

        val periodIndex = description.length - 1
        val line = l.getLineForOffset(periodIndex)
        val period = l.getBoundingBox(periodIndex)
        val lineLeft = l.getLineLeft(line)
        val lineRight = l.getLineRight(line)
        assertTrue(
            "the period must sit at the right end of its line, not at the front: " +
                "period at ${period.left}..${period.right}, line runs $lineLeft..$lineRight",
            period.left > lineLeft + 2f && period.right >= lineRight - 2f
        )

        val width = compose.onNodeWithTag("addon-description").fetchSemanticsNode().size.width
        assertTrue(
            "the description must wrap inside the width it was given: laid out ${l.size.width}px " +
                "for a ${width}px box",
            l.size.width <= width
        )
    }
}
