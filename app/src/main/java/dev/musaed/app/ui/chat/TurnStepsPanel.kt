package dev.musaed.app.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.StepStatus
import dev.musaed.app.data.TurnProgress
import dev.musaed.app.data.TurnStep

/**
 * The turn's steps, live, above the composer.
 *
 * A run that takes minutes looks exactly like a hang unless it says what it is doing. This is that
 * saying: the tasks the model published for itself, then one row per tool the turn actually ran,
 * each closed with the first line of what it answered. When the turn ends the list settles to a
 * summary, so the panel stays as the record of how the answer was reached.
 *
 * No animation and no ticking clock on purpose: every row is a fact that already happened, so the
 * panel changes only when the turn does.
 */
@Composable
internal fun TurnStepsPanel(progress: TurnProgress, modifier: Modifier = Modifier) {
    if (progress.isEmpty) return
    val rows = progress.plan + progress.tools
    val shown = if (rows.size <= MAX_ROWS) rows else rows.takeLast(MAX_ROWS)
    val hidden = rows.size - shown.size

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 4.dp)
    ) {
        Text(
            text = if (progress.running) "خطوات الدور" else progress.summary,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (hidden > 0) {
            StepRow(glyph = "…", title = "و$hidden خطوة قبل كده", detail = "", status = StepStatus.DONE)
        }
        shown.forEach { step -> StepRow(glyph = glyphOf(step), title = step.title, detail = step.detail, status = step.status) }
    }
}

@Composable
private fun StepRow(glyph: String, title: String, detail: String, status: StepStatus) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = glyph,
            style = MaterialTheme.typography.labelMedium,
            color = when (status) {
                StepStatus.FAILED -> MaterialTheme.colorScheme.error
                StepStatus.DONE -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.width(18.dp)
        )
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = if (status == StepStatus.PENDING) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (status == StepStatus.FAILED) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun glyphOf(step: TurnStep): String = when (step.status) {
    StepStatus.DONE -> "✓"
    StepStatus.FAILED -> "✕"
    StepStatus.RUNNING -> "›"
    StepStatus.PENDING -> "•"
}

/** How many rows the panel shows before it starts hiding the oldest ones. */
private const val MAX_ROWS = 6
