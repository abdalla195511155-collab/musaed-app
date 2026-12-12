package dev.musaed.app.ui.extensions

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.musaed.app.ui.forText

/**
 * A component's own description, drawn inside the add-on card.
 *
 * Descriptions come from the repository as a single Latin sentence that ends in a period. In this
 * RTL screen the paragraph direction has to come from the content, not from the layout: without
 * that the trailing period, a neutral character at the end of an LTR run, is reordered to the
 * visual front and the sentence reads ".keeping your books clean". [forText] picks the paragraph
 * direction from the first strong letter, and [fillMaxWidth] keeps the lines inside the card so
 * they wrap instead of pushing past its padding.
 */
@Composable
internal fun AddOnDescription(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium.forText(text),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth()
    )
}
