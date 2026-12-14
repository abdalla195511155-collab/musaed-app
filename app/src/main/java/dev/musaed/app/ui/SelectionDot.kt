package dev.musaed.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The round mark at the end of a skill row: filled with a check when it is the one in use, an
 * empty ring when it is not.
 *
 * One composable for the picker sheet and the add-on page, so the two cannot drift apart: the same
 * skill looks the same in both places.
 */
@Composable
internal fun SelectionDot(selected: Boolean, modifier: Modifier = Modifier) {
    if (selected) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .size(22.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
        ) {
            Icon(
                Icons.Outlined.Check,
                contentDescription = "مختارة",
                modifier = Modifier.size(13.dp),
                tint = MaterialTheme.colorScheme.onPrimary
            )
        }
    } else {
        Box(
            modifier = modifier
                .size(22.dp)
                .border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape)
                .background(Color.Transparent, CircleShape)
        )
    }
}
