package dev.musaed.app.ui.addons

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.AddOn
import dev.musaed.app.data.AddOnKind

private enum class AddOnTab(val label: String) {
    ALL("الكل"), SKILLS("المهارات"), CONNECTORS("الكونكتورز")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddOnsScreen(
    viewModel: AddOnsViewModel,
    onBack: () -> Unit,
    onOpenLocalSkills: () -> Unit,
    onOpenAddOn: (String) -> Unit = {},
    /** Components imported from GitHub (skills, Claude plugins, connectors) live in their own
     *  library; this row is how someone who thinks of them as add-ons finds them. */
    importedCount: Int = 0,
    onOpenImported: () -> Unit = {}
) {
    val addOns by viewModel.addOns.collectAsState()
    val state by viewModel.state.collectAsState()
    val preview by viewModel.preview.collectAsState()
    val damage by viewModel.damaged.collectAsState()

    var tab by remember { mutableStateOf(AddOnTab.ALL) }
    var query by remember { mutableStateOf("") }
    var showAdd by remember { mutableStateOf(false) }

    val visible = addOns.filter { addOn ->
        val matchesTab = when (tab) {
            AddOnTab.ALL -> true
            AddOnTab.SKILLS -> addOn.kind == AddOnKind.SKILL
            AddOnTab.CONNECTORS -> addOn.kind == AddOnKind.CONNECTOR
        }
        val matchesQuery = query.isBlank() ||
            addOn.name.contains(query, ignoreCase = true) ||
            addOn.source.contains(query, ignoreCase = true)
        matchesTab && matchesQuery
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("الإضافات") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "رجوع")
                    }
                },
                actions = {
                    IconButton(onClick = { showAdd = true }) {
                        Icon(Icons.Outlined.Add, contentDescription = "ضيف إضافة")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            dev.musaed.app.ui.DamagedDataBanner(
                report = damage,
                onDismiss = viewModel::dismissDamage
            )
            TabRow(selectedTabIndex = tab.ordinal, containerColor = MaterialTheme.colorScheme.surface) {
                AddOnTab.entries.forEach { entry ->
                    Tab(
                        selected = tab == entry,
                        onClick = { tab = entry },
                        text = { Text(entry.label, style = MaterialTheme.typography.bodyMedium) }
                    )
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                placeholder = { Text("بحث في الإضافات", style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )

            TextButton(
                onClick = onOpenLocalSkills,
                modifier = Modifier.padding(horizontal = 8.dp)
            ) {
                Text(
                    "إدارة ملفات SKILL.md المحلية",
                    style = MaterialTheme.typography.labelSmall
                )
            }

            TextButton(
                onClick = onOpenImported,
                modifier = Modifier.padding(horizontal = 8.dp)
            ) {
                Text(
                    if (importedCount > 0) "المكوّنات المستوردة من GitHub ($importedCount)"
                    else "استيراد مكوّن من GitHub",
                    style = MaterialTheme.typography.labelSmall
                )
            }

            state.error?.let { message ->
                Surface(
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 2.dp)
                        .clickable { viewModel.dismissResult() }
                ) {
                    Text(
                        message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            state.installedName?.let { name ->
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 2.dp)
                        .clickable { viewModel.dismissResult() }
                ) {
                    Text(
                        "اتثبتت $name",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            if (state.installing) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }

            if (visible.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(28.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Outlined.Extension,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (addOns.isEmpty()) "مفيش إضافات لسه" else "مفيش نتائج",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "دوس + والصق ريبو GitHub (owner/repo). التطبيق بيقرا المانيفست " +
                            "وملفات SKILL.md ويثبتها على الجهاز بس.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 14.dp, end = 14.dp, top = 4.dp, bottom = 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(visible, key = { it.id }) { addOn ->
                        AddOnRow(
                            addOn = addOn,
                            onToggle = { viewModel.setEnabled(addOn.id, it) },
                            onDelete = { viewModel.remove(addOn.id) },
                            onOpen = { onOpenAddOn(addOn.id) }
                        )
                    }
                }
            }
        }
    }

    if (showAdd) {
        AddAddOnDialog(
            preview = preview,
            onPreview = viewModel::preview,
            onConfirm = viewModel::confirmInstall,
            onCancelPreview = viewModel::cancelPreview,
            onDismiss = { showAdd = false }
        )
    }
}

@Composable
private fun AddOnRow(
    addOn: AddOn,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onOpen: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        // The row opens the add-on: without this the detail screen (pinned commit, skills inside,
        // updates) could not be reached at all, because only the switch and delete had controls.
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(36.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        addOn.name.take(1).uppercase(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        addOn.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    // Derived, not read from the add-on: the badge is the app's judgement of the
                    // publisher, never a claim the add-on brought with it.
                    if (dev.musaed.app.data.extensions.TrustPolicy.isVerified(addOn.source)) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.Outlined.Verified,
                            contentDescription = "موثّق",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (addOn.kind == AddOnKind.SKILL) "مهارة" else "كونكتور",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (addOn.description.isNotBlank()) {
                    Text(
                        addOn.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    "github.com/${addOn.source}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (addOn.kind == AddOnKind.CONNECTOR) {
                    Text(
                        if (addOn.endpoint.isBlank()) "متظبط" else "متظبط · ${addOn.endpoint}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Switch(checked = addOn.enabled, onCheckedChange = onToggle)
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = "إزالة",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AddAddOnDialog(
    preview: InstallPreview,
    onPreview: (String) -> Unit,
    onConfirm: () -> Unit,
    onCancelPreview: () -> Unit,
    onDismiss: () -> Unit
) {
    var source by remember { mutableStateOf("") }
    val ready = preview as? InstallPreview.Ready

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (ready == null) "ضيف من GitHub" else "مراجعة الإضافة") },
        text = {
            Column {
                when (val current = preview) {
                    is InstallPreview.Ready -> {
                        val addOn = current.addOn
                        Text(addOn.name, style = MaterialTheme.typography.titleSmall)
                        if (addOn.description.isNotBlank()) {
                            Text(
                                addOn.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        PreviewLine("المصدر", addOn.source)
                        PreviewLine("النوع", if (addOn.kind.name == "SKILL") "مهارة" else "كونكتور")
                        if (addOn.version.isNotBlank()) PreviewLine("الإصدار", addOn.version)
                        if (addOn.commit.isNotBlank()) PreviewLine("الـ commit", addOn.commit.take(7))
                        if (addOn.skills.isNotEmpty()) {
                            PreviewLine("المهارات", addOn.skills.joinToString("، ") { it.name })
                        }
                        if (addOn.endpoint.isNotBlank()) PreviewLine("السيرفر", addOn.endpoint)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "بيتثبت على الجهاز بس، وملفاته بيانات مش كود بيتنفّذ.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    is InstallPreview.Choices -> {
                        Text(
                            "الريبو فيه ${current.options.size} إضافات، ومفيش حاجة في الجذر. " +
                                "اختار واحدة:",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        current.options.take(12).forEach { option ->
                            TextButton(
                                onClick = {
                                    source = "${current.repo}/${option.root}"
                                    onPreview(source)
                                }
                            ) {
                                Text(
                                    if (option.skills > 0) {
                                        "${option.name} (${option.skills} مهارة)"
                                    } else {
                                        option.name
                                    }
                                )
                            }
                        }
                    }

                    is InstallPreview.Failed -> {
                        Text(
                            current.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(Modifier.height(8.dp))
                        SourceField(source) { source = it }
                    }

                    is InstallPreview.Loading -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 1.5.dp
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("بنجيب بيانات الريبو…", style = MaterialTheme.typography.bodyMedium)
                        }
                    }

                    is InstallPreview.None -> {
                        Text(
                            "الصق ريبو بصيغة owner/repo أو لينك github.com. الريبو محتاج " +
                                "ملف addon.json أو SKILL.md واحد على الأقل.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        SourceField(source) { source = it }
                    }
                }
            }
        },
        confirmButton = {
            if (ready != null) {
                TextButton(onClick = onConfirm) { Text("تثبيت") }
            } else {
                TextButton(
                    onClick = { onPreview(source) },
                    enabled = source.isNotBlank() && preview !is InstallPreview.Loading
                ) { Text("معاينة") }
            }
        },
        dismissButton = {
            TextButton(onClick = {
                if (ready != null) onCancelPreview()
                onDismiss()
            }) { Text("إلغاء") }
        }
    )
}

@Composable
private fun SourceField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text("owner/repo") },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun PreviewLine(label: String, value: String) {
    Row(Modifier.padding(vertical = 1.dp)) {
        Text(
            text = "$label: ",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace
        )
    }
}
