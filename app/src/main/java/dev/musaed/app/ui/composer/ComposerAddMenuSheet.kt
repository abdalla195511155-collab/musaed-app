package dev.musaed.app.ui.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.musaed.app.ui.chat.SparkleStar

/**
 * What the "+" in the composer opens, in the design's three rows.
 *
 * Files routes to the picker the composer already uses, so there is one attach path and not two.
 * The middle row is the one the design tints: it leads to the add-ons and the conversations they
 * belong to. The last row is a plain chat, with no skill and nothing attached.
 *
 * The installed add-ons used to be listed inside this sheet. They are their own screen now (the
 * middle row opens it), so the same list is not drawn in two places with two different sets of
 * behaviour.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposerAddMenuSheet(
    onDismiss: () -> Unit,
    onAttachFiles: () -> Unit,
    onAddOns: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        ComposerAddMenuContent(
            onAttachFiles = onAttachFiles,
            onAddOns = onAddOns
        )
    }
}

/**
 * The sheet's body on its own, so a JVM render test can photograph it: a ModalBottomSheet lives in
 * its own window and never shows up in a capture of the activity's decor view.
 */
@Composable
internal fun ComposerAddMenuContent(
    onAttachFiles: () -> Unit,
    onAddOns: () -> Unit
) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
        Text(
            "إضافة",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 6.dp, bottom = 10.dp)
        )
        AddMenuRow(
            label = "إرفاق ملف أو صورة",
            icon = Icons.Outlined.AttachFile,
            onClick = onAttachFiles
        )
        AddMenuRow(
            label = "المهارات والإضافات",
            description = "اختار مهارة جاهزة وابدأ بيها",
            icon = null,
            accent = true,
            chevron = true,
            onClick = onAddOns
        )
        // The map lists a memory row, and the app has no memory: a project's instructions and the
        // conversation itself are the only things it remembers. The row says that rather than
        // opening something that would not be memory.
        AddMenuRow(
            label = "الذاكرة",
            description = "لسه مش موجودة في النسخة دي",
            icon = Icons.Outlined.Psychology,
            onClick = null
        )
        Spacer(Modifier.height(18.dp))
    }
}

/**
 * One row of the sheet.
 *
 * The tinted row is the one the design highlights: it is the row that goes somewhere, so it is
 * drawn as a card of its own with a chevron on its far side. [icon] is null for that row, which
 * carries the app's own star instead of a stock icon.
 */
@Composable
private fun AddMenuRow(
    label: String,
    description: String = "",
    icon: ImageVector?,
    accent: Boolean = false,
    chevron: Boolean = false,
    onClick: (() -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .then(
                if (accent) Modifier.background(
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    RoundedCornerShape(14.dp)
                ) else Modifier
            )
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            SparkleStar(
                color = MaterialTheme.colorScheme.primary,
                side = 17.dp
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Normal,
                color = if (onClick != null) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (description.isNotBlank()) {
                Text(
                    description,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (chevron) {
            Icon(
                Icons.Outlined.ChevronLeft,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
