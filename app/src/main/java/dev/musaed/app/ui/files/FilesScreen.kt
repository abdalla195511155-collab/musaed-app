package dev.musaed.app.ui.files

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.DamagedData
import dev.musaed.app.data.FileExport
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileTypeDetect
import dev.musaed.app.ui.artifacts.human
import java.io.File

/**
 * The files the user brought in, with what each one is and whether it made it.
 *
 * Deliberately a list and nothing else: no extraction, no preview, no chat link. The point of this
 * slice is that the row exists, is right, and is still there after the app is closed.
 */
@Composable
fun FilesScreen(
    viewModel: FilesViewModel,
    onBack: () -> Unit
) {
    val files by viewModel.files.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val damage by viewModel.damaged.collectAsState()

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> viewModel.ingest(uris) }

    val context = LocalContext.current
    var pendingExport by remember { mutableStateOf<FileRecord?>(null) }
    var pendingFile by remember { mutableStateOf<File?>(null) }
    // Copies the app kept when a store could not be read: listed here so the recovery is still
    // reachable after the banner is gone, not only while it is on screen.
    val keptCopies = remember { DamagedData.copies(File(context.filesDir)) }
    var note by remember { mutableStateOf<String?>(null) }

    // The picker's grant is the permission: the app writes to the one place the user chose.
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val record = pendingExport
        val file = pendingFile
        val target = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && target != null) {
            if (record != null) {
                note = FileExport.write(context, target, File(record.storagePath))
                    ?: "اتحفظ: ${record.originalName}"
            } else if (file != null) {
                note = FileExport.write(context, target, file) ?: "اتحفظت نسخة من الملف التالف."
            }
        }
        pendingExport = null
        pendingFile = null
    }

    fun saveFile(file: File) {
        pendingExport = null
        pendingFile = file
        exportLauncher.launch(
            Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, FileExport.suggestName(file.name, "application/json"))
            }
        )
    }

    fun startExport(record: FileRecord) {
        pendingExport = record
        exportLauncher.launch(
            Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = record.mime.ifBlank { "application/octet-stream" }
                putExtra(Intent.EXTRA_TITLE, FileExport.suggestName(record.originalName, record.mime))
            }
        )
    }

    Column(Modifier.fillMaxSize()) {
        dev.musaed.app.ui.DamagedDataBanner(report = damage, onDismiss = viewModel::dismissDamage)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
            }
            Text("الملفات", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("ضيف ملفات") }
        }

        if (busy) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
            )
        }

        note?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
            )
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (files.isEmpty()) {
                item {
                    Text(
                        "مفيش ملفات لسه. اضغط «ضيف ملفات» واختار ملف أو أكتر، وهيتحفظوا هنا " +
                            "ويفضلوا موجودين بعد ما تقفل التطبيق وتفتحه تاني.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(files, key = { it.id }) { file -> FileRow(file, onExport = { startExport(file) }) }
            if (keptCopies.isNotEmpty()) {
                item {
                    Text(
                        "نسخ محفوظة من بيانات تالفة · ${keptCopies.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
                items(keptCopies, key = { "kept-" + it.name }) { copy ->
                    KeptCopyRow(copy = copy, onSave = { saveFile(copy) })
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/**
 * A copy the app kept from a file that could not be read. It is listed on this screen on purpose:
 * the banner that announced the damage can be closed, and the copy has to stay reachable after it.
 */
@Composable
private fun KeptCopyRow(copy: File, onSave: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    copy.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "نسخة من بيانات تالفة · ${human(copy.length())}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onSave) {
                Icon(Icons.Outlined.SaveAlt, contentDescription = "حفظ في الجهاز")
            }
        }
    }
}

@Composable
private fun FileRow(file: FileRecord, onExport: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                file.displayName,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${typeLabel(file)} · ${human(file.sizeBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (file.isReady) {
                Text(
                    "جاهز",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                Text(
                    text = "فشل · ${file.failureReason}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
            // Only a file that was stored has bytes to hand out.
            if (file.isReady) {
                IconButton(onClick = onExport) {
                    Icon(Icons.Outlined.SaveAlt, contentDescription = "حفظ في الجهاز")
                }
            }
        }
    }
}

/** A short Arabic label for the type; the raw MIME stays for anything not worth naming. */
internal fun typeLabel(file: FileRecord): String = when (file.mime) {
    "" -> "—"
    "application/pdf" -> "PDF"
    "image/png" -> "صورة PNG"
    "image/jpeg" -> "صورة JPEG"
    "image/gif" -> "صورة GIF"
    "image/webp" -> "صورة WEBP"
    FileTypeDetect.DOCX -> "Word"
    FileTypeDetect.XLSX -> "Excel"
    FileTypeDetect.PPTX -> "PowerPoint"
    "application/zip" -> "ZIP"
    "text/plain" -> "نص"
    else -> file.mime
}
