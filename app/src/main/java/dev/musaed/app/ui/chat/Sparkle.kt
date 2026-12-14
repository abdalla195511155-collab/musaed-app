package dev.musaed.app.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The four-point star of the design: beside the wordmark, above the greeting, on a chosen skill.
 *
 * Drawn from four curves rather than typed as a character, because a glyph depends on whichever
 * font the phone resolves for it, and this shape is part of the app's own look.
 */
@Composable
internal fun SparkleStar(
    color: Color,
    side: Dp = 14.dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(side)) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f
        // How far the waist of the star is pulled in from the middle, as a share of its width.
        val waist = w * 0.14f
        val path = Path().apply {
            moveTo(cx, 0f)
            cubicTo(cx + waist, cy - waist, w - waist, cy - waist, w, cy)
            cubicTo(w - waist, cy + waist, cx + waist, cy + waist, cx, h)
            cubicTo(cx - waist, cy + waist, waist, cy + waist, 0f, cy)
            cubicTo(waist, cy - waist, cx - waist, cy - waist, cx, 0f)
            close()
        }
        drawPath(path, color)
    }
}

/**
 * What the empty chat says hello with, by the clock on the phone.
 *
 * Pure, so the wording is testable without a screen, and the hour is passed in rather than read
 * inside, so a test is not at the mercy of when it runs.
 */
object GreetingText {

    fun forHour(hour: Int): String {
        val h = ((hour % 24) + 24) % 24
        return if (h in 4..11) "صباح الخير" else "مساء الخير"
    }
}
