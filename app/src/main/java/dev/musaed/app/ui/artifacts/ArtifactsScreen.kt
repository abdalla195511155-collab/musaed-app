package dev.musaed.app.ui.artifacts

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.Artifact
import dev.musaed.app.data.ArtifactKind
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.ui.DamagedDataBanner
import dev.musaed.app.data.FileExport
import java.io.File

/** Everything the assistant produced, filterable by kind, with a viewer that can copy it back out. */
@Composable
fun ArtifactsScreen(
    store: ArtifactStore,
    onBack: () -> Unit
) {
    val artifacts by store.artifacts.collectAsState()
    val damage by store.damaged.collectAsState()
    var filter by remember { mutableStateOf<ArtifactKind?>(null) }
    var open by remember { mutableStateOf<Artifact?>(null) }
    var pendingDelete by remember { mutableStateOf<Artifact?>(null) }

    if (open != null) {
        val current = open!!
        ArtifactViewer(
            artifact = current,
            content = if (current.kind == ArtifactKind.IMAGE) "" else store.content(current),
            imagePath = if (current.kind == ArtifactKind.IMAGE) store.pathOf(current) else null,
            sourceFile = File(store.pathOf(current)),
            onBack = { open = null },
            onDelete = { pendingDelete = current }
        )
        return
    }

    val visible = artifacts.filter { filter == null || it.kind == filter }

    Column(Modifier.fillMaxSize()) {
        DamagedDataBanner(report = damage, onDismiss = store::dismissDamage)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
            }
            Text("المخرجات", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            Text(
                text = human(store.totalBytes()),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 12.dp)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("الكل") })
            FilterChip(
                selected = filter == ArtifactKind.CODE,
                onClick = { filter = ArtifactKind.CODE },
                label = { Text("كود") }
            )
            FilterChip(
                selected = filter == ArtifactKind.DOCUMENT,
                onClick = { filter = ArtifactKind.DOCUMENT },
                label = { Text("مستندات") }
            )
            FilterChip(
                selected = filter == ArtifactKind.IMAGE,
                onClick = { filter = ArtifactKind.IMAGE },
                label = { Text("صور") }
            )
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (visible.isEmpty()) {
                item {
                    Text(
                        "مفيش مخرجات لسه. أي كود أو مستند مساعد بيعمله تقدر تحفظه من المحادثة " +
                            "وهيظهر هنا.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(visible, key = { it.id }) { artifact ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { open = artifact }
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                artifact.name,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${label(artifact.kind)} · ${human(artifact.sizeBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { pendingDelete = artifact }) {
                            Icon(Icons.Outlined.Delete, contentDescription = "حذف")
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    pendingDelete?.let { artifact ->
        dev.musaed.app.ui.ConfirmDeleteDialog(
            title = "تحذف المخرج؟",
            body = "«${artifact.name}» هيتشال من الجهاز ومش هيرجع.",
            onConfirm = {
                store.delete(artifact.id)
                if (open?.id == artifact.id) open = null
            },
            onDismiss = { pendingDelete = null }
        )
    }
}

@Composable
private fun ArtifactViewer(
    artifact: Artifact,
    content: String,
    imagePath: String?,
    sourceFile: File,
    onBack: () -> Unit,
    onDelete: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var note by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val target = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && target != null) {
            note = FileExport.write(context, target, sourceFile)
                ?: "اتحفظ في الجهاز: ${artifact.name}"
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
            }
            Text(
                artifact.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = {
                exportLauncher.launch(
                    Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = artifact.mime
                        putExtra(Intent.EXTRA_TITLE, FileExport.suggestName(artifact.name, artifact.mime))
                    }
                )
            }) { Text("حفظ") }
            TextButton(onClick = { clipboard.setText(AnnotatedString(content)) }) { Text("نسخ") }
            TextButton(onClick = onDelete) { Text("حذف") }
        }
        note?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        if (imagePath != null) {
            val bitmap = remember(imagePath) {
                android.graphics.BitmapFactory.decodeFile(imagePath)?.asImageBitmap()
            }
            if (bitmap != null) {
                androidx.compose.foundation.Image(
                    bitmap = bitmap,
                    contentDescription = artifact.name,
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                )
            } else {
                Text(
                    "الصورة مش قابلة للعرض، بس الملف محفوظ على الجهاز.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            Text(
                text = content,
                style = dev.musaed.app.ui.ltrStyle(MaterialTheme.typography.bodySmall),
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
            )
        }
    }
}

private fun label(kind: ArtifactKind): String = when (kind) {
    ArtifactKind.CODE -> "كود"
    ArtifactKind.DOCUMENT -> "مستند"
    ArtifactKind.IMAGE -> "صورة"
}

internal fun human(bytes: Long): String = when {
    bytes < 1024 -> "$bytes بايت"
    bytes < 1024 * 1024 -> "${bytes / 1024} ك.ب"
    bytes < 1024L * 1024 * 1024 -> String.format("%.1f م.ب", bytes / 1024.0 / 1024.0)
    else -> String.format("%.2f ج.ب", bytes / 1024.0 / 1024.0 / 1024.0)
}
