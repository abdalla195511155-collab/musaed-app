package dev.musaed.app.ui.composer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * What the "+" in the composer opens, in this order: files, design system, add-ons, memory.
 *
 * Files routes to the picker the composer already uses, so there is one attach path and not two.
 * Design system and memory have nothing behind them yet: they are listed, they say so in words,
 * and they cannot be tapped. An entry that looks tappable and does nothing would be a lie.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposerAddMenuSheet(
    onDismiss: () -> Unit,
    onAttachFiles: () -> Unit,
    onAddOns: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        ComposerAddMenuContent(onAttachFiles = onAttachFiles, onAddOns = onAddOns)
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
    Column(Modifier.padding(horizontal = 18.dp, vertical = 4.dp)) {
            Text("إضافة للمحادثة", style = MaterialTheme.typography.titleLarge)
            Text(
                "اللي لسه مش جاهز مكتوب جنبه إنه مش متاح، ومش بيتفتح.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            AddMenuRow(
                label = "إرفاق أو إضافة ملفات",
                description = "ملفات من الموبايل تتقرا مع رسالتك.",
                icon = Icons.Outlined.AttachFile,
                enabled = true,
                onClick = onAttachFiles
            )
            AddMenuRow(
                label = "نظام التصميم",
                description = "لسه مش موجود في النسخة دي.",
                icon = Icons.Outlined.Palette,
                enabled = false,
                onClick = {}
            )
            AddMenuRow(
                label = "الإضافات",
                description = "الإضافات المتثبتة ومهاراتها، وتختار مهارة للمحادثة.",
                icon = Icons.Outlined.Extension,
                enabled = true,
                onClick = onAddOns
            )
            AddMenuRow(
                label = "الذاكرة",
                description = "لسه مش موجودة في النسخة دي.",
                icon = Icons.Outlined.Psychology,
                enabled = false,
                onClick = {}
            )
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun AddMenuRow(
    label: String,
    description: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val dim = if (enabled) 1f else 0.55f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = dim)
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                description,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = dim)
            )
        }
        if (!enabled) {
            Text(
                "لسه مش متاح",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            )
        }
    }
}
