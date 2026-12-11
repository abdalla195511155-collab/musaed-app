package dev.musaed.app.ui

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection

/**
 * The screen runs right-to-left, but machine text inside it does not. A JSON body, a code block
 * or a file's contents laid out in an RTL paragraph gets its brackets and quotes reordered by the
 * bidi algorithm and reads as gibberish, so those get an explicit left-to-right direction.
 */
fun TextStyle.ltr(): TextStyle = copy(textDirection = TextDirection.Ltr)

/** Same thing as [ltr], for call sites that read better as a plain function call. */
fun ltrStyle(style: TextStyle): TextStyle = style.copy(textDirection = TextDirection.Ltr)
