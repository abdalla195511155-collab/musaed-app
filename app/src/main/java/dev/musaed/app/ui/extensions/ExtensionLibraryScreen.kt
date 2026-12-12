package dev.musaed.app.ui.extensions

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
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.extensions.Capabilities
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.ExtensionInstaller
import dev.musaed.app.data.extensions.ExtensionStore
import dev.musaed.app.data.extensions.InstallDiff
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.InstallRecord
import dev.musaed.app.ui.forText
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.extensions.TrustPolicy
import dev.musaed.app.data.extensions.shownName
import kotlinx.coroutines.launch

/**
 * Step 7 and 9: the library, and what an installed component can do afterwards: enable, disable,
 * update (with the file diff shown first), roll back to the version kept before, and uninstall.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtensionLibraryScreen(
    store: ExtensionStore,
    installer: ExtensionInstaller,
    settings: SettingsStore,
    onBack: () -> Unit,
    onImport: () -> Unit
) {
    val records by store.records.collectAsState()
    val damage by store.damaged.collectAsState()
    var openId by remember { mutableStateOf<String?>(null) }
    val open = records.firstOrNull { it.id == openId }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("مكتبة المكوّنات") },
                navigationIcon = {
                    IconButton(onClick = { if (open != null) openId = null else onBack() }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "رجوع")
                    }
                },
                actions = {
                    IconButton(onClick = onImport) {
                        Icon(Icons.Outlined.Add, contentDescription = "استيراد من GitHub")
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
            dev.musaed.app.ui.DamagedDataBanner(report = damage, onDismiss = store::dismissDamage)
            if (open != null) {
                ExtensionDetail(
                    record = open,
                    store = store,
                    installer = installer,
                    settings = settings,
                    onClose = { openId = null }
                )
            } else if (records.isEmpty()) {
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
                    Text("مفيش مكوّنات متثبتة", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "استورد مهارة أو إضافة أو كونكتور من GitHub، وشوف كل ملف قبل ما يتثبت.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onImport) { Text("استيراد من GitHub") }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 14.dp, end = 14.dp, top = 8.dp, bottom = 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(records, key = { it.id }) { record ->
                        RecordRow(
                            record = record,
                            onOpen = { openId = record.id },
                            onToggle = { store.setEnabled(record.id, it) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordRow(record: InstallRecord, onOpen: () -> Unit, onToggle: (Boolean) -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        record.shownName(),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (TrustPolicy.isVerified(record.source)) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.Outlined.Verified,
                            contentDescription = "موثّق",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
                Text(
                    "${kindLabel(record.type)} · ${record.version.ifBlank { "من غير إصدار" }} · ${record.shortCommit}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "github.com/${record.source}${if (record.sourcePath.isBlank()) "" else "/${record.sourcePath}"}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Switch(checked = record.enabled, onCheckedChange = onToggle)
        }
    }
}

@Composable
private fun ExtensionDetail(
    record: InstallRecord,
    store: ExtensionStore,
    installer: ExtensionInstaller,
    settings: SettingsStore,
    onClose: () -> Unit
) {
    var busy by remember(record.id) { mutableStateOf(false) }
    var updatePlan by remember(record.id) { mutableStateOf<InstallPlan?>(null) }
    var diff by remember(record.id) { mutableStateOf<InstallDiff?>(null) }
    var message by remember(record.id) { mutableStateOf<String?>(null) }
    var confirmRemove by remember(record.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun checkUpdate() {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            runCatching { installer.analyse(recordUrl(record)) }
                .onSuccess { plan ->
                    val changes = InstallDiff.compute(record, plan)
                    if (plan.refusal != null) {
                        message = plan.refusal!!.reason
                    } else if (!changes.hasChanges) {
                        message = "مفيش تحديث: الريبو لسه على نفس النسخة اللي متثبتة."
                    } else {
                        updatePlan = plan
                        diff = changes
                    }
                }
                .onFailure { message = it.message ?: "مش قادر أفحص التحديث." }
            busy = false
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 14.dp, end = 14.dp, top = 8.dp, bottom = 28.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(record.shownName(), style = MaterialTheme.typography.titleMedium)
                    if (record.description.isNotBlank()) {
                        AddOnDescription(record.description)
                    }
                    Spacer(Modifier.height(6.dp))
                    InfoLine("النوع", kindLabel(record.type))
                    InfoLine("الإصدار", record.version.ifBlank { "من غير إصدار" })
                    InfoLine("المصدر", "github.com/${record.source}")
                    if (record.sourcePath.isNotBlank()) InfoLine("المسار", record.sourcePath)
                    if (record.ref.isNotBlank()) InfoLine("الفرع", record.ref)
                    InfoLine("الـ commit", record.commit.take(12))
                    if (record.homepage.isNotBlank()) InfoLine("الصفحة", record.homepage)
                    if (record.keywords.isNotEmpty()) InfoLine("كلمات", record.keywords.joinToString("، "))
                    InfoLine("الأذونات", record.permissions.size.toString())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "مفعّل",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = record.enabled,
                            onCheckedChange = { store.setEnabled(record.id, it) }
                        )
                    }
                    Text(
                        if (TrustPolicy.isVerified(record.source)) TrustPolicy.BADGE_NOTE
                        else TrustPolicy.COMMUNITY_NOTE,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (record.skills.isNotEmpty()) {
            item { Text("المهارات", style = MaterialTheme.typography.titleSmall) }
            items(record.skills, key = { "skill-" + it.entryPath }) { skill ->
                Column(Modifier.padding(vertical = 2.dp)) {
                    Text(skill.name, style = MaterialTheme.typography.bodyMedium)
                    if (skill.description.isNotBlank()) {
                        Text(
                            skill.description,
                            style = MaterialTheme.typography.labelSmall.forText(skill.description),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (record.connectors.isNotEmpty()) {
            item { Text("الموصّلات المعلنة", style = MaterialTheme.typography.titleSmall) }
            items(record.connectors, key = { "connector-" + it.name }) { connector ->
                Text(
                    "${connector.name} · ${if (connector.configured) connector.host else "من غير عنوان"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (connector.configured) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (record.permissions.isNotEmpty()) {
            item { Text("الأذونات الممنوحة", style = MaterialTheme.typography.titleSmall) }
            items(record.permissions, key = { it.cap }) { permission ->
                Column {
                    Text(
                        permission.cap,
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
                    )
                    Text(
                        Capabilities.meaning(permission.cap),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        val secretCaps = record.permissions.map { it.cap }
            .filter { it.startsWith(Capabilities.SECRET_PREFIX) }
            .map { it.removePrefix(Capabilities.SECRET_PREFIX) }
        if (secretCaps.isNotEmpty()) {
            item { Text("الأسرار", style = MaterialTheme.typography.titleSmall) }
            items(secretCaps, key = { "secret-" + it }) { name ->
                SecretRow(
                    name = name,
                    saved = settings.extensionSecret(name) != null,
                    onSave = { value -> settings.setExtensionSecret(name, value) }
                )
            }
        }

        if (record.tools.isNotEmpty()) {
            item { Text("الأدوات اللي بيقدمها", style = MaterialTheme.typography.titleSmall) }
            items(record.tools, key = { "tool-" + it.name }) { tool ->
                Column(Modifier.padding(vertical = 2.dp)) {
                    Text(
                        "${tool.name} · ${tool.method} ${tool.path}",
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
                    )
                    Text(
                        tool.description.ifBlank { "من غير وصف" } +
                            if (tool.isReadOnly) "" else " · بيغيّر حاجة",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item { Text("الملفات المثبتة", style = MaterialTheme.typography.titleSmall) }
        items(record.active?.files ?: emptyList(), key = { it.path }) { file ->
            Row(Modifier.fillMaxWidth()) {
                Text(
                    file.path,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    bytesText(file.bytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        message?.let { text ->
            item {
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(10.dp))
                }
            }
        }

        if (busy) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }
        }

        val pending = updatePlan
        if (pending != null) {
            item { Text("التحديث المتاح", style = MaterialTheme.typography.titleSmall) }
            item {
                Column {
                    val changes = diff
                    if (changes != null) {
                        InfoLine("الإصدار", changes.versionChange)
                        for (change in changes.added) Text("جديد: ${change.path}", style = MaterialTheme.typography.labelSmall)
                        for (change in changes.modified) Text("اتعدل: ${change.path}", style = MaterialTheme.typography.labelSmall)
                        for (change in changes.removed) Text("هيتشال: ${change.path}", style = MaterialTheme.typography.labelSmall)
                        if (changes.newPermissions.isNotEmpty()) {
                            Text(
                                "قدرات جديدة: " + changes.newPermissions.joinToString("، "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            runCatching { store.install(pending) }
                                .onSuccess {
                                    message = "اتحدّث لـ ${it.version.ifBlank { it.shortCommit }}"
                                    updatePlan = null
                                    diff = null
                                }
                                .onFailure { message = it.message }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("طبّق التحديث") }
                    OutlinedButton(
                        onClick = {
                            updatePlan = null
                            diff = null
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("بعدين") }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { checkUpdate() }, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text("افحص تحديث")
                }
                if (record.canRollback) {
                    OutlinedButton(
                        onClick = {
                            val rolled = store.rollback(record.id)
                            message = if (rolled == null) "مفيش نسخة قديمة محفوظة."
                            else "رجعت لـ ${rolled.version.ifBlank { rolled.shortCommit }}"
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("رجوع لنسخة سابقة") }
                }
            }
        }

        item {
            OutlinedButton(
                onClick = { confirmRemove = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("احذف المكوّن")
            }
        }

        item { TextButton(onClick = onClose) { Text("رجوع للمكتبة") } }
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("تحذف ${record.name}؟") },
            text = {
                Text(
                    "هيتشال ${record.active?.files?.size ?: 0} ملف من على الجهاز، ومعاهم " +
                        "الأذونات الممنوحة (${record.permissions.size}) وسجل النسخ. " +
                        "مش هيتشال أي حاجة تانية."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    store.uninstall(record.id)
                    onClose()
                }) { Text("احذف") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text("إلغاء") }
            }
        )
    }
}

/** One declared secret: typed once, stored encrypted, never shown again. */
@Composable
private fun SecretRow(name: String, saved: Boolean, onSave: (String) -> Unit) {
    var draft by remember(name) { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            if (saved) "$name · محفوظ" else "$name · مش محفوظ",
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
            color = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("القيمة", style = MaterialTheme.typography.bodySmall) },
                shape = RoundedCornerShape(10.dp)
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                onSave(draft)
                draft = ""
            }, enabled = draft.isNotBlank()) { Text("احفظ") }
        }
    }
}

/** The link to re-read for an update: the same repo, folder and ref the install came from. */
internal fun recordUrl(record: InstallRecord): String {
    val base = record.source
    if (record.sourcePath.isBlank()) {
        return if (record.ref.isBlank()) base else "$base/tree/${record.ref}"
    }
    return if (record.ref.isBlank()) "$base/${record.sourcePath}"
    else "$base/tree/${record.ref}/${record.sourcePath}"
}

private fun kindLabel(type: String): String =
    ComponentKind.fromTag(type)?.arabic ?: type
