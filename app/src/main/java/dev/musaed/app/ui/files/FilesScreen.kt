package dev.musaed.app.ui.files

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.DamagedData
import dev.musaed.app.data.Artifact
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.FileExport
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileTypeDetect
import dev.musaed.app.ui.artifacts.ArtifactRow
import dev.musaed.app.ui.artifacts.FileViewer
import dev.musaed.app.ui.artifacts.ArtifactViewer
import dev.musaed.app.ui.artifacts.human
import java.io.File

/**
 * The files, in one list: what the user brought in, and what the assistant produced.
 *
 * They live in two stores on disk, a record of what arrived and an artifact of what was written,
 * and for a while that split was the whole story: a workbook a skill wrote appeared under
 * المخرجات and the tool that wrote it said it was "in the Files screen", which was not true.
 * Both kinds are here now, with the same row and the same viewer, so the sentence is true and
 * there is one place to look for a file.
 */
@Composable
fun FilesScreen(
    viewModel: FilesViewModel,
    artifacts: ArtifactStore,
    onBack: () -> Unit,
    /**
     * The ticked files leave this screen for the chat, with [withSkill] saying whether the skill
     * sheet should be waiting there. The chat owns what happens next, so this screen only hands
     * the set over.
     */
    onSendToChat: (List<FileRecord>, Boolean) -> Unit
) {
    val files by viewModel.files.collectAsState()
    val outputs by viewModel.outputs.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val damage by viewModel.damaged.collectAsState()
    val pressure by viewModel.pressure.collectAsState()
    val selected by viewModel.selected.collectAsState()
    val picking by viewModel.picking.collectAsState()
    val projects by viewModel.projectList.collectAsState()
    val query by viewModel.query.collectAsState()
    val hits by viewModel.hits.collectAsState()
    val indexStatus by viewModel.indexStatus.collectAsState()
    val fileStates by viewModel.fileStates.collectAsState()

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> viewModel.ingest(uris) }

    val context = LocalContext.current
    var pendingExport by remember { mutableStateOf<FileRecord?>(null) }
    var pendingFile by remember { mutableStateOf<File?>(null) }
    // Copies the app kept when a store could not be read: listed here so the recovery is still
    // reachable after the banner is gone, not only while it is on screen.
    val keptCopies = remember { DamagedData.copies(context.filesDir) }
    var openArtifact by remember { mutableStateOf<Artifact?>(null) }
    var openFile by remember { mutableStateOf<FileRecord?>(null) }
    var pendingArtifactDelete by remember { mutableStateOf<Artifact?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var showMove by remember { mutableStateOf(false) }

    if (showMove) {
        MoveToProjectDialog(
            projects = projects.map { it.id to it.name },
            onPick = { projectId ->
                viewModel.moveSelectionTo(projectId)
                showMove = false
            },
            onDismiss = { showMove = false }
        )
    }

    // Above both viewers, for the same reason as the artifacts screen: this composable returns
    // early while a file or an artifact is open, so a dialog composed below those returns was
    // never shown, and deleting an artifact from its viewer did nothing at all.
    pendingArtifactDelete?.let { artifact ->
        dev.musaed.app.ui.ConfirmDeleteDialog(
            title = "تحذف المخرج؟",
            body = "«${artifact.name}» هيتشال من الجهاز ومش هيرجع.",
            onConfirm = {
                viewModel.deleteArtifact(artifact.id)
                pendingArtifactDelete = null
                // Deleting from the viewer has to close the viewer: it was showing the thing that
                // no longer exists, so the row stayed on screen after the delete and the list was
                // never seen again. The artifacts screen already did this.
                if (openArtifact?.id == artifact.id) openArtifact = null
            },
            onDismiss = { pendingArtifactDelete = null }
        )
    }

    if (openFile != null) {
        val open = openFile!!
        // The text was read once, when the file arrived, so the viewer draws that instead of
        // reading the whole file again every time it is opened.
        val stored = remember(open.id) { viewModel.contentFor(open.id) }
        FileViewer(file = open, stored = stored, onBack = { openFile = null })
        return
    }

    if (openArtifact != null) {
        val current = openArtifact!!
        ArtifactViewer(
            artifact = current,
            store = artifacts,
            onBack = { openArtifact = null },
            onDelete = { pendingArtifactDelete = current }
        )
        return
    }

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
            if (picking) {
                IconButton(onClick = viewModel::stopPicking) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "إلغاء الاختيار")
                }
                Text(
                    "مختار · ${selected.size}",
                    style = MaterialTheme.typography.titleLarge
                )
            } else {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                }
                Text("الملفات", style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.weight(1f))
            if (!picking) {
                // A set is picked from files that were stored: a failed row has nothing to send.
                if (files.any { it.isReady }) {
                    TextButton(onClick = viewModel::startPicking) { Text("اختار") }
                }
                TextButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("ضيف ملفات") }
            }
        }

        if (busy) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
            )
        }

        FileSearchField(
            query = query,
            onQueryChange = viewModel::search,
            onClear = viewModel::clearSearch
        )
        IndexStatusLine(status = indexStatus)

        pressure?.let { report ->
            Text(
                text = dev.musaed.app.data.StoragePressure.sentence(report),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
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
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp)
                // Named so a test scrolls this list and not the drawer's, which is composed
                // first in the tree and swallows a scroll meant for the rows.
                .testTag(FILES_LIST_TAG),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (query.isNotBlank()) {
                // One answer, from both lists: the user does not remember which side a file came
                // from, and the result opens in the same viewer its row would have opened.
                item { SearchResultsHeader(query = query, count = hits.size) }
                if (hits.isEmpty()) {
                    item { SearchEmpty(query = query, status = indexStatus) }
                }
                items(hits, key = { "hit-" + it.fileId }) { hit ->
                    SearchResultRow(hit = hit, onClick = {
                        val asFile = files.firstOrNull { it.id == hit.fileId }
                        if (asFile != null) openFile = asFile
                        else openArtifact = outputs.firstOrNull { it.id == hit.fileId }
                    })
                }
                item { Spacer(Modifier.height(24.dp)) }
            } else {
                if (files.isEmpty() && outputs.isEmpty()) {
                    item {
                        Text(
                            "مفيش ملفات لسه. اضغط «ضيف ملفات» واختار ملف أو أكتر، وهيتحفظوا هنا " +
                                "ويفضلوا موجودين بعد ما تقفل التطبيق وتفتحه تاني. وأي ملف المساعد " +
                                "بيعمله هيظهر هنا كمان.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (files.isNotEmpty()) {
                    item { SectionHeader("ملفاتك · ${files.size}") }
                    items(files, key = { "file-" + it.id }) { file ->
                        FileRow(
                            file = file,
                            projectName = viewModel.projectName(file.projectId),
                            picking = picking,
                            checked = file.id in selected,
                            state = fileStates[file.id],
                            onOpen = { openFile = file },
                            onToggle = { viewModel.toggle(file.id) },
                            onExport = { startExport(file) }
                        )
                    }
                }

                if (outputs.isNotEmpty()) {
                    item { SectionHeader("مخرجات المساعد · ${outputs.size}") }
                    items(outputs, key = { "artifact-" + it.id }) { artifact ->
                        ArtifactRow(
                            artifact = artifact,
                            onClick = { openArtifact = artifact },
                            onDelete = { pendingArtifactDelete = artifact }
                        )
                    }
                }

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

        // The set, and the two things it can become: a message the chat reads, or a project's
        // files. It sits below the list rather than in a sheet so the count is visible while the
        // last file is ticked.
        if (picking) {
            val picked = selected.size
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Button(
                    onClick = { onSendToChat(viewModel.takeSelection(), false) },
                    enabled = picked > 0,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("ابعتهم للشات · $picked") }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    TextButton(
                        onClick = { onSendToChat(viewModel.takeSelection(), true) },
                        enabled = picked > 0
                    ) { Text("مع مهارة") }
                    TextButton(onClick = { showMove = true }, enabled = picked > 0) {
                        Text("حطهم في مشروع")
                    }
                }
            }
        }
    }

}

/** The name the list of files answers to in the UI tests. */
const val FILES_LIST_TAG = "files-list"

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp)
    )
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
private fun FileRow(
    file: FileRecord,
    projectName: String?,
    picking: Boolean,
    checked: Boolean,
    /** What the background reader has done with the file, or null when nothing is known yet. */
    state: String?,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onExport: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            // A tap opens the file, except while a set is being picked: then it ticks the row.
            // A failed file has nothing to open and nothing to send, so it does neither.
            .then(
                when {
                    picking && file.isReady -> Modifier.clickable(onClick = onToggle)
                    !picking && file.isReady -> Modifier.clickable(onClick = onOpen)
                    else -> Modifier
                }
            )
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (picking) {
                // The row handles the tap, so the box only reports what the row already did.
                Checkbox(
                    checked = checked,
                    onCheckedChange = null,
                    enabled = file.isReady
                )
            }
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
            projectName?.let { name ->
                Text(
                    text = "في مشروع: $name",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (file.isReady) {
                Text(
                    "جاهز",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                fileStateLine(state)?.let { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Text(
                    text = "فشل · ${file.failureReason}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
            // Only a file that was stored has bytes to hand out.
            if (file.isReady && !picking) {
                IconButton(onClick = onExport) {
                    Icon(Icons.Outlined.SaveAlt, contentDescription = "حفظ في الجهاز")
                }
            }
        }
    }
}

/**
 * Where a ticked set goes: one of the projects, or out of every project. The sheet lists the
 * projects by name because that is what the user named, not by id.
 */
@Composable
private fun MoveToProjectDialog(
    projects: List<Pair<String, String>>,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("حطهم في مشروع") },
        text = {
            Column {
                projects.forEach { (id, name) ->
                    TextButton(onClick = { onPick(id) }, modifier = Modifier.fillMaxWidth()) {
                        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (projects.isEmpty()) {
                    Text(
                        "مفيش مشاريع لسه. اعمل مشروع من «المشاريع» الأول.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { onPick(null) }, modifier = Modifier.fillMaxWidth()) {
                    Text("من غير مشروع")
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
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
