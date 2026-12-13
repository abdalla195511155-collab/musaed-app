package dev.musaed.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.reconcile.ReconcilePreview

/**
 * The reconciliation answer's table, inside the chat.
 *
 * The answer used to end with a sentence and a file card, so the one thing a person checks - the
 * rows, and whether the columns add up - was behind a tap into a spreadsheet. This draws the first
 * few statement rows under the answer with the same four columns the statement prints, and a
 * totals row that adds up exactly the rows above it.
 *
 * Every figure comes from [ReconcilePreview], which the tool built from the reconciliation it ran.
 * Nothing here reads the model's prose, and nothing recomputes a number.
 */
@Composable
internal fun ReconcileTableCard(preview: ReconcilePreview, modifier: Modifier = Modifier) {
    if (preview.rows.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth().padding(top = 10.dp)) {
        if (preview.label.isNotBlank()) {
            Text(
                text = preview.label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
            )
        }

        // One grid for the header and the rows, so the columns line up by construction.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    RoundedCornerShape(10.dp)
                )
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HeaderCell("التاريخ", DATE_WIDTH)
            HeaderCell("البيان", null)
            HeaderCell("مدين", AMOUNT_WIDTH)
            HeaderCell("دائن", AMOUNT_WIDTH)
        }

        preview.rows.forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BodyCell(row.date, DATE_WIDTH, muted = true)
                BodyCell(row.description, null)
                BodyCell(row.debit, AMOUNT_WIDTH)
                BodyCell(row.credit, AMOUNT_WIDTH)
            }
        }

        HorizontalDivider(
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Spacer(Modifier.width(DATE_WIDTH))
            Text(
                text = "الإجمالي",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = CELL_GAP)
            )
            TotalCell(preview.debitTotal)
            TotalCell(preview.creditTotal)
        }

        if (preview.caption.isNotBlank()) {
            Text(
                text = preview.caption,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
            )
        }
    }
}

@Composable
private fun RowScope.HeaderCell(text: String, width: Dp?) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Start,
        maxLines = 1,
        modifier = (if (width != null) Modifier.width(width) else Modifier.weight(1f))
            .padding(horizontal = CELL_GAP)
    )
}

@Composable
private fun RowScope.BodyCell(text: String, width: Dp?, muted: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant
        else MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Start,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = (if (width != null) Modifier.width(width) else Modifier.weight(1f))
            .padding(horizontal = CELL_GAP)
    )
}

@Composable
private fun RowScope.TotalCell(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Start,
        maxLines = 1,
        modifier = Modifier
            .width(AMOUNT_WIDTH)
            .padding(horizontal = CELL_GAP)
    )
}

private val DATE_WIDTH = 52.dp
private val AMOUNT_WIDTH = 82.dp

// The description cell and the amount cells sit edge to edge, so a long description
// ran straight into the figure ("3,931.81TRANSFER OUT REF 252"). Every cell keeps this
// gap on both sides, which leaves a clean space between the columns without moving them.
private val CELL_GAP = 4.dp
