package dev.musaed.app.ui.artifacts

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import dev.musaed.app.data.ArtifactPreview
import dev.musaed.app.data.ArtifactPreviews
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.FileExport
import dev.musaed.app.data.doc.NumericRuns
import dev.musaed.app.data.FileRecord
import dev.musaed.app.ui.ltrStyle
import java.io.File

/**
 * One produced file, drawn as what it actually is.
 *
 * A workbook is a zip, so the old viewer showed its bytes as letters: the one file a finance person
 * most wants to look at came out as mojibake. The viewer now asks [ArtifactPreviews] what the file
 * is: text for a document, the sheets and their first rows for a workbook, the image itself for a
 * picture, and for anything else a plain line saying it has to be saved and opened elsewhere. The
 * save action is always there, and it writes the real bytes, never the preview.
 */
@Composable
internal fun ArtifactViewer(
    artifact: Artifact,
    store: ArtifactStore,
    onBack: () -> Unit,
    onDelete: () -> Unit
) {
    val sourceFile = remember(artifact.id) { File(store.pathOf(artifact)) }
    ViewerScaffold(
        key = artifact.id,
        name = artifact.name,
        mime = artifact.mime,
        sourceFile = sourceFile,
        onBack = onBack,
        onDelete = onDelete
    )
}

/**
 * A file the user brought in, drawn the same way as one the assistant wrote.
 *
 * It used to have no viewer at all: an uploaded workbook could only be saved out to the phone and
 * opened somewhere else, which is the one thing a person looking at a spreadsheet in the app does
 * not want to hear. Same preview, same sheets, and there is no delete here because the file is the
 * user's own and removing it is a different decision.
 */
@Composable
internal fun FileViewer(
    file: FileRecord,
    stored: dev.musaed.app.data.search.StoredContent? = null,
    onBack: () -> Unit
) {
    ViewerScaffold(
        key = file.id,
        name = file.displayName,
        mime = file.mime,
        sourceFile = remember(file.id) { File(file.storagePath) },
        stored = stored,
        onBack = onBack,
        onDelete = null
    )
}

@Composable
private fun ViewerScaffold(
    key: String,
    name: String,
    mime: String,
    sourceFile: File,
    stored: dev.musaed.app.data.search.StoredContent? = null,
    onBack: () -> Unit,
    onDelete: (() -> Unit)?
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var note by remember { mutableStateOf<String?>(null) }
    val isImage = mime.startsWith("image/")
    val isPdf = mime.equals("application/pdf", ignoreCase = true) ||
        name.substringAfterLast('.', "").equals("pdf", ignoreCase = true)
    // A report is a page, so it is shown as one: the page drawn from the file itself, not the text
    // read back out of it. Text read back is laid out again by the screen, and a date in it comes
    // out with its parts swapped; a page cannot disagree with itself. Null means the file could not
    // be drawn, and then the text is what there is.
    val pages = remember(key) { if (isPdf) PdfPreviewImages.render(sourceFile) else null }
    val preview = remember(key, stored, pages) {
        when {
            isImage || pages != null -> null
            else -> {
                // What was read out of the file when it arrived, when there is such a copy: the
                // whole point of keeping it is that opening a file does not read it again.
                stored?.toPreview() ?: runCatching {
                    ArtifactPreviews.of(name, mime, sourceFile.readBytes())
                }.getOrElse { ArtifactPreview.Binary("مقدرتش أقرا الملف من المخزن.") }
            }
        }
    }
    val copyable = when (preview) {
        is ArtifactPreview.Text -> preview.text
        is ArtifactPreview.Html -> preview.html
        else -> ""
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val target = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && target != null) {
            note = FileExport.write(context, target, sourceFile)
                ?: "اتحفظ في الجهاز: $name"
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
                name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = {
                exportLauncher.launch(
                    Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = mime.ifBlank { "application/octet-stream" }
                        putExtra(Intent.EXTRA_TITLE, FileExport.suggestName(name, mime))
                    }
                )
            }) { Text("حفظ") }
            if (copyable.isNotBlank()) {
                TextButton(onClick = { clipboard.setText(AnnotatedString(copyable)) }) { Text("نسخ") }
            }
            if (onDelete != null) TextButton(onClick = onDelete) { Text("حذف") }
        }
        note?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        when {
            isImage -> {
                val bitmap = remember(key) {
                    android.graphics.BitmapFactory.decodeFile(sourceFile.absolutePath)?.asImageBitmap()
                }
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = name,
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    )
                } else {
                    BinaryPane("الصورة مش قابلة للعرض، بس الملف محفوظ على الجهاز.")
                }
            }

            pages != null && pages.images.isNotEmpty() -> PdfPagesPane(pages)

            preview is ArtifactPreview.Text -> {
                // A report is prose, and Arabic prose in a monospace, left-to-right box is neither
                // of those things: the letters are drawn by the platform's own shaper but the line
                // starts on the wrong side, so an Arabic line is read from its end and the first
                // words are the ones scrolled out of sight. Prose wraps; a code file scrolls.
                val prose = preview.text.any { it.code in 0x0600..0x06FF }
                Text(
                    // A date or a figure inside an Arabic line is held together the same way the
                    // report itself holds it: the text here is already correct, and this stops the
                    // platform's own reordering from swapping the parts of a date on the way to the
                    // screen. What is copied is still the text without the marks.
                    text = if (prose) NumericRuns.guard(preview.text) else preview.text,
                    style = if (prose) MaterialTheme.typography.bodyMedium
                    else ltrStyle(MaterialTheme.typography.bodySmall),
                    fontFamily = if (prose) FontFamily.Default else FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .then(
                            if (prose) Modifier else Modifier.horizontalScroll(rememberScrollState())
                        )
                        .padding(horizontal = 16.dp)
                )
            }

            preview is ArtifactPreview.Html -> HtmlPane(preview.html)

            preview is ArtifactPreview.Workbook -> WorkbookPane(preview)

            preview is ArtifactPreview.Binary -> BinaryPane(preview.note)

            else -> BinaryPane("مفيش حاجة تتعرض.")
        }
    }
}

/**
 * A page drawn as a page, in a WebView that can do nothing else.
 *
 * The page came from a model and possibly from a document, so it is treated as hostile: JavaScript
 * is on (that is the point of an interactive artifact) but there is no network, no file access and
 * no content-provider access, and every request it tries to make is answered with nothing. It
 * cannot reach the phone's files, the app's storage, or the internet.
 */
@Composable
private fun HtmlPane(html: String) {
    androidx.compose.ui.viewinterop.AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            android.webkit.WebView(context).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                settings.loadsImagesAutomatically = true
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: android.webkit.WebView,
                        request: android.webkit.WebResourceRequest
                    ): android.webkit.WebResourceResponse? =
                        // Anything that is not the page itself is refused: an artifact has no
                        // business phoning home.
                        android.webkit.WebResourceResponse(
                            "text/plain",
                            "utf-8",
                            java.io.ByteArrayInputStream(ByteArray(0))
                        )
                }
                loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            }
        },
        update = { view ->
            // A rebuilt page replaces the old one; loading the same page again would reset it.
            if (view.tag != html) {
                view.tag = html
                view.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            }
        }
    )
}

/**
 * A PDF, as the pages it really is.
 *
 * The first pages are drawn from the file and shown one under the other, each with the page number
 * it carries, so what the screen shows is what the document holds. The rest of a long document is
 * not silently cut: the last line says how many pages there are.
 */
@Composable
private fun PdfPagesPane(pages: PdfPreviewImages.Pages) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        pages.images.forEachIndexed { index, bitmap ->
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "صفحة ${index + 1}",
                contentScale = androidx.compose.ui.layout.ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = if (index == 0) 4.dp else 12.dp)
            )
            Text(
                text = "صفحة ${index + 1} من ${pages.total}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        if (pages.total > pages.images.size) {
            Text(
                text = "دي أول ${pages.images.size} صفحات من ${pages.total}. احفظ الملف عشان تشوف الباقي.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 10.dp, bottom = 20.dp)
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** A workbook, as the sheets it really has: the name, the first rows, and how many there are. */
@Composable
private fun WorkbookPane(workbook: ArtifactPreview.Workbook) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        workbook.sheets.forEach { sheet ->
            Text(
                text = sheet.name,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)
            )
            Column(Modifier.horizontalScroll(rememberScrollState())) {
                sheet.rows.forEach { row ->
                    Text(
                        text = row.joinToString("  |  ").trimEnd(),
                        style = ltrStyle(MaterialTheme.typography.bodySmall),
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                }
            }
            Text(
                text = "${sheet.rowCount} صف",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        if (workbook.truncated) {
            Text(
                text = "دي أول صفوف من الملف. احفظه عشان تشوف الباقي في Excel.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 10.dp)
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** A format this screen cannot show: said plainly, with the way out being the save action above. */
@Composable
private fun BinaryPane(note: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = note,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "اضغط «حفظ» فوق، وهيتنزّل على الجهاز ويتفتح في التطبيق اللي بيفتح النوع ده.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** One produced file in a list: what it is called, what it is, and how big. */
@Composable
internal fun ArtifactRow(
    artifact: Artifact,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    artifact.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                // What it is, when it was made, and how big: a row that says only "مستند · 7 ك.ب"
                // is the same row for every file in the list.
                Text(
                    text = "${typeLabel(artifact)} · ${human(artifact.sizeBytes)} · ${when_(artifact.createdAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.Delete, contentDescription = "حذف")
            }
        }
    }
}

/** What the file is, by its own extension, because "مستند" says nothing about an xlsx. */
internal fun typeLabel(artifact: Artifact): String {
    val extension = artifact.name.substringAfterLast('.', "").lowercase()
    return when (extension) {
        "xlsx", "xls" -> "إكسل"
        "csv" -> "CSV"
        "pdf" -> "PDF"
        "docx", "doc" -> "وورد"
        "pptx" -> "عرض"
        "md", "txt" -> "نص"
        "py", "kt", "json", "js", "html" -> "كود"
        "png", "jpg", "jpeg", "webp" -> "صورة"
        else -> label(artifact.kind)
    }
}

/** "15/12 · 22:14" in the phone's clock. */
internal fun when_(at: Long): String {
    if (at <= 0L) return ""
    return java.text.SimpleDateFormat("d/M · HH:mm", java.util.Locale.US).format(java.util.Date(at))
}

internal fun label(kind: ArtifactKind): String = when (kind) {
    ArtifactKind.CODE -> "كود"
    ArtifactKind.DOCUMENT -> "مستند"
    ArtifactKind.IMAGE -> "صورة"
}
