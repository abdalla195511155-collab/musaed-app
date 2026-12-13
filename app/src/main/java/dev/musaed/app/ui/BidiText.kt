package dev.musaed.app.ui

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection

/**
 * A description written in Latin, shown inside an Arabic screen.
 *
 * The bidi algorithm takes a paragraph's direction from its first strong character. In an
 * Arabic-first paragraph the full stop at the end of a Latin sentence is a neutral character, so
 * it is placed at the visual start of the line: the row reads ".Support SOX 404 compliance"
 * instead of "Support SOX 404 compliance." Giving such a paragraph its own LTR direction puts
 * every character of the sentence where it was written, and the right edge keeps it against the
 * same edge as the Arabic rows above and below it.
 */
fun TextStyle.forText(text: String): TextStyle {
    val firstStrong = text.firstOrNull { it.isLetter() }
    val latin = firstStrong != null && firstStrong.code < 0x0590
    return if (latin) copy(textDirection = TextDirection.Ltr, textAlign = TextAlign.Right) else this
}
