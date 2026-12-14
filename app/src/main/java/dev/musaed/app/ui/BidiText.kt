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
fun TextStyle.forText(text: String): TextStyle =
    if (latinFirst(text)) copy(textDirection = TextDirection.Ltr, textAlign = TextAlign.Right) else this

/**
 * True when a paragraph's first strong character is Latin, so the paragraph reads left to right.
 *
 * The digit of a numbered heading is not a strong character, which is the point: "1. Expense Report
 * Analysis" is a Latin paragraph that happens to start with a number, and in an Arabic paragraph
 * the bidi algorithm puts that number at the visual end of the line and the full stop to its left.
 * That is how the answer read "Expense Report Analysis .1" on the phone on 2026-12-13.
 */
internal fun latinFirst(text: String): Boolean {
    val firstStrong = text.firstOrNull { it.isLetter() }
    return firstStrong != null && firstStrong.code < 0x0590
}

/**
 * One Latin value, held together inside an Arabic sentence.
 *
 * "31 B" is two Latin runs with a space between them. The letter is a strong left-to-right
 * character and the digits are weak, so an Arabic paragraph lays the letter out first and the size
 * reads "B 31". A path that begins with a slash is the same problem at the other end: the slash is
 * neutral, so it is placed at the visual end of the line. The Unicode isolates (LRI and PDI) say
 * "everything between these marks is one left-to-right object", so the paragraph cannot reorder
 * anything inside it and the value keeps the order it was written in. Nothing about the string
 * itself changes, which is the point: no reassembling values by hand.
 */
fun isolate(value: String): String = "\u2066$value\u2069"

/**
 * One value that mixes Arabic and Latin, held together as a single object.
 *
 * A file called "كشف-مصروفات-رقم-1--a95bb68b-63917684.xlsx" is Arabic and Latin in one name, and
 * the hyphens between the two are neutral characters. Inside an Arabic row the bidi algorithm
 * splits the name at exactly those hyphens and lays the Latin half down somewhere else on the
 * line: the message read "9.xlsx" on one line and "63917684" on the next. The isolates say "this
 * is one object", so nothing inside it can be reordered. A name that is one script needs none of
 * this, so nothing is added to it.
 */
fun heldTogether(value: String): String {
    val arabic = value.any { it in '\u0600'..'\u06FF' }
    val latin = value.any { (it in 'a'..'z') || (it in 'A'..'Z') }
    return if (arabic && latin) isolate(value) else value
}

/**
 * A step's title with its value held together: "تحليل الملف · كشف-…xlsx".
 *
 * The label and the value are one string, and only the value can be a mixed name, so only the part
 * after the separator is isolated. A title with no value, or a value in one script, comes back
 * unchanged.
 */
fun titleForDisplay(title: String): String {
    val at = title.indexOf(" · ")
    if (at < 0) return title
    val head = title.substring(0, at)
    val tail = title.substring(at + 3)
    return head + " · " + heldTogether(tail)
}

/** A sentence with the file names in it held together, so a mixed name cannot be split. */
fun withNamesHeld(text: String, names: List<String>): String {
    var out = text
    names.filter { it.isNotBlank() }.sortedByDescending { it.length }.forEach { name ->
        if (out.contains(name)) out = out.replace(name, heldTogether(name))
    }
    return out
}
