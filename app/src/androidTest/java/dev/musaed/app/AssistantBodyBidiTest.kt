package dev.musaed.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.musaed.app.ui.MixedBidi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The assistant body that proved the defect, word for word from run 50008040637 on 3fa3ce7.
 *
 * The chat drew it as «reconciliation successful. workbook generated with تم» with «: 4 sheets» on
 * the next line, because the colon at the end of the English clause took the Arabic paragraph's
 * direction once the line broke there. A screenshot catches that only if someone reads it, so this
 * reads the laid-out text the way the add-on description test does: the colon has to stay on its
 * own clause's line and against its last letter.
 */
class AssistantBodyBidiTest {

    @get:Rule
    val compose = createComposeRule()

    private val body = "تم reconciliation successful. workbook generated with 4 sheets:"

    @Test
    fun the_colon_at_the_end_of_the_english_clause_stays_with_it() {
        val drawn = MixedBidi.isolate(body)
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Box(Modifier.width(300.dp)) {
                    Text(
                        text = drawn,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.testTag("assistant-body")
                    )
                }
            }
        }

        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("assistant-body")
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.first()

        val lastOfSheets = drawn.indexOf("sheets") + "sheets".length - 1
        val colon = drawn.indexOf("sheets:") + "sheets:".length - 1
        assertTrue("the drawn body has to carry the colon", colon > lastOfSheets)

        assertEquals(
            "the colon must not be pushed onto a line of its own: it is on line " +
                "${layout.getLineForOffset(colon)} and the word ends on line " +
                "${layout.getLineForOffset(lastOfSheets)}",
            layout.getLineForOffset(lastOfSheets),
            layout.getLineForOffset(colon)
        )
        val word = layout.getBoundingBox(lastOfSheets)
        val mark = layout.getBoundingBox(colon)
        assertTrue(
            "the colon must sit against the last letter of its own clause, not at the far end of " +
                "the line: colon at ${mark.left}..${mark.right}, the word ends at ${word.right}",
            mark.left >= word.right - 4f && mark.left <= word.right + 12f
        )
    }

    /**
     * The same body, drawn by the app, saved as a picture. The layout assertions above are the
     * proof; this is the thing a person can look at, and it is the real body from a real run
     * rather than a sentence written to make a point.
     */
    @Test
    fun the_drawn_body_is_saved_as_a_picture() {
        val drawn = MixedBidi.isolate(body)
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Box(Modifier.width(300.dp)) {
                    Text(
                        text = drawn,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.testTag("assistant-body-shot")
                    )
                }
            }
        }
        val bitmap = compose.onNodeWithTag("assistant-body-shot").captureToImage().asAndroidBitmap()
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val dir = java.io.File(instrumentation.targetContext.filesDir, "screenshots").apply { mkdirs() }
        java.io.File(dir, "bidi-body-56a43a1.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        assertTrue("the picture was written", java.io.File(dir, "bidi-body-56a43a1.png").length() > 0)
    }

    @Test
    fun the_isolate_is_invisible_and_the_words_are_the_same() {
        assertEquals(body, MixedBidi.isolate(body).replace(MixedBidi.LRI, "").replace(MixedBidi.PDI, ""))
    }
}
