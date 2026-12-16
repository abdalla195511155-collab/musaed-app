package dev.musaed.app.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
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
            StepRow(
                step = TurnStep(title = "و$hidden خطوة قبل كده", status = StepStatus.DONE),
                glyph = "…"
            )
        }
        shown.forEach { step -> StepRow(step = step, glyph = glyphOf(step)) }
    }
}

@Composable
internal fun StepRow(step: TurnStep, glyph: String) {
    val title = step.title
    val detail = step.detail
    val status = step.status
    // A row says what happened in one line; tapping it opens the answer further in, and tapping
    // it again closes it. The line is never replaced by the body, so the list stays a list.
    var open by remember(step.id) { mutableStateOf(false) }
    val canOpen = step.facts.isNotEmpty()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp)
            .then(if (canOpen) Modifier.clickable { open = !open } else Modifier),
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
            if (canOpen) {
                Text(
                    text = if (open) "▲" else "▼",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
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
            if (open && canOpen) {
                Column(Modifier.padding(top = 2.dp)) {
                    step.facts.forEach { fact ->
                        Text(
                            text = "· $fact",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    // A count read out of the answer's words is not a count the app checked
                    // against the files, and the row says which it is looking at.
                    if (!step.factsVerified) {
                        Text(
                            text = "الأرقام دي من نص نتيجة الأداة، مش من بيانات منظمة",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

internal fun glyphOf(step: TurnStep): String = when (step.status) {
    StepStatus.DONE -> "✓"
    StepStatus.FAILED -> "✕"
    StepStatus.RUNNING -> "›"
    StepStatus.PENDING -> "•"
}

/** How many rows the panel shows before it starts hiding the oldest ones. */
private const val MAX_ROWS = 6
