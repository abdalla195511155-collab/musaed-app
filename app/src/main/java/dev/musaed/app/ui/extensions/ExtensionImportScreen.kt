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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.Warning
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
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.musaed.app.ui.CommandBidi
import dev.musaed.app.data.extensions.Capabilities
import dev.musaed.app.data.extensions.ExtensionException
import dev.musaed.app.data.extensions.ExtensionInstaller
import dev.musaed.app.data.extensions.ExtensionStore
import dev.musaed.app.data.extensions.FileChange
import dev.musaed.app.data.extensions.InstallDiff
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.InstallRecord
import dev.musaed.app.data.extensions.PlannedFile
import dev.musaed.app.data.extensions.TrustPolicy
import dev.musaed.app.data.extensions.agentLines
import dev.musaed.app.data.extensions.commandLines
import dev.musaed.app.data.extensions.notImportedLines
import dev.musaed.app.data.extensions.dependencyLines
import dev.musaed.app.data.extensions.headerLines
import dev.musaed.app.data.extensions.signInLines
import dev.musaed.app.data.extensions.userConfigLines
import dev.musaed.app.data.extensions.shownName
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Step 1 to 6 of the import lifecycle: paste a link, look at what the repository is, and see
 * exactly what would be written before anything is written.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtensionImportScreen(
    installer: ExtensionInstaller,
    store: ExtensionStore,
    onBack: () -> Unit,
    onOpenLibrary: () -> Unit,
    initialSource: String = ""
) {
    var url by remember(initialSource) { mutableStateOf(initialSource) }
    var busy by remember { mutableStateOf(false) }
    var plan by remember { mutableStateOf<InstallPlan?>(null) }
    var diff by remember { mutableStateOf<InstallDiff?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var installed by remember { mutableStateOf<InstallRecord?>(null) }
    val installedNames = store.records.collectAsState().value.map { it.name }.toSet()
    var declined by remember { mutableStateOf<Set<String>>(emptySet()) }
    val scope = rememberCoroutineScope()

    fun analyse(target: String = url) {
        if (busy || target.isBlank()) return
        url = target
        busy = true
        error = null
        installed = null
        plan = null
        diff = null
        declined = emptySet()
        scope.launch {
            // How long the scan took, and whether it ended at all. Without this line a scan that is
            // still running and a scan that came back with nothing read the same in a test log.
            val began = System.currentTimeMillis()
            runCatching { installer.analyse(url) }
                .onSuccess { fresh ->
                    plan = fresh
                    diff = fresh.existing?.let { InstallDiff.compute(it, fresh) }
                }
                .onFailure { throwable ->
                    error = when (throwable) {
                        is ExtensionException -> throwable.message
                        else -> "حصل خطأ وأنا بقرا الريبو: ${throwable.message ?: "مش معروف"}"
                    }
                }
            busy = false
            android.util.Log.i(
                "MusaedScan",
                "analyse finished in ${System.currentTimeMillis() - began}ms, " +
                    "plan=${plan != null}, error=$error"
            )
        }
    }

    LaunchedEffect(initialSource) {
        if (initialSource.isNotBlank()) analyse(initialSource)
    }

    fun pickPlugin(root: String) {
        val shown = plan ?: return
        val ref = shown.source.ref.ifBlank { shown.commit }
        analyse("https://github.com/${shown.source.fullName}/tree/$ref/$root")
    }

    fun install() {
        val ready = plan ?: return
        val granted = ready.permissions.filterNot { it.cap in declined }
        runCatching { store.install(ready.copy(permissions = granted)) }
            .onSuccess { record ->
                installed = record
                plan = null
                diff = null
            }
            .onFailure { error = "التثبيت فشل: ${it.message ?: "مش معروف"}" }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("استيراد من GitHub") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "رجوع")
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("github.com/owner/repo", style = MaterialTheme.typography.bodyMedium) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { analyse() })
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = { analyse() }, enabled = !busy && url.isNotBlank()) {
                    Text("افحص")
                }
            }

            if (busy) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                }
            }

            error?.let { message ->
                Surface(
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                ) {
                    Text(
                        message,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            installed?.let { record ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text("اتثبت ${record.shownName()}", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "الإصدار ${record.version.ifBlank { "—" }} · ${record.shortCommit}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "المكوّن بقى في مكتبتك، وممكن تقفله أو تحذفه من هناك.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        OutlinedButton(onClick = onOpenLibrary, modifier = Modifier.padding(top = 6.dp)) {
                            Text("افتح المكتبة")
                        }
                    }
                }
            }

            val current = plan
            if (current == null) {
                Column(Modifier.padding(20.dp)) {
                    Text(
                        "الصق لينك ريبو GitHub، أو owner/repo. التطبيق بيقرا الريبو ويقولك هو إيه " +
                            "وهيثبت إيه بالظبط، ومش بيثبت حاجة قبل ما توافق.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "مش بيتنفذ أي كود من الريبو. لو الريبو فيه كود لازم يشتغل، التطبيق بيرفض " +
                            "ويقولك أقرب طريق.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                ReviewContent(
                    plan = current,
                    diff = diff,
                    declined = declined,
                    installedNames = installedNames,
                    onTogglePermission = { cap ->
                        declined = if (cap in declined) declined - cap else declined + cap
                    },
                    onInstall = { install() },
                    onPickPlugin = { root -> pickPlugin(root) },
                    onCancel = {
                        plan = null
                        diff = null
                    }
                )
            }
        }
    }
}

/**
 * The review itself, separate from the network so a screen test can render a plan directly.
 * Nothing here can install on its own: the only write is the button the user taps.
 */
@Composable
fun ReviewContent(
    plan: InstallPlan,
    diff: InstallDiff?,
    declined: Set<String>,
    onTogglePermission: (String) -> Unit,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onPickPlugin: (String) -> Unit = {},
    /** The components already installed here, so a dependency can be said to be present. */
    installedNames: Set<String> = emptySet()
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 14.dp, end = 14.dp, top = 4.dp, bottom = 28.dp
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(plan.shownName(), style = MaterialTheme.typography.titleMedium)
                        if (plan.verified) {
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.Outlined.Verified,
                                contentDescription = "موثّق",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                    if (plan.description.isNotBlank()) {
                        Text(
                            plan.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    InfoLine("النوع", "${plan.kind.arabic} · ${plan.runtime.arabic}")
                    InfoLine("الإصدار", plan.version.ifBlank { "من غير إصدار" })
                    InfoLine("المصدر", "github.com/${plan.source.display()}")
                    InfoLine("الـ commit", plan.shortCommit)
                    if (plan.license.isNotBlank()) InfoLine("الترخيص", plan.license)
                    if (plan.homepage.isNotBlank()) InfoLine("الصفحة", plan.homepage)
                    if (plan.keywords.isNotEmpty()) InfoLine("كلمات", plan.keywords.joinToString("، "))
                    if (plan.reason.isNotBlank()) {
                        Text(
                            plan.reason,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
        }

        val refusal = plan.refusal
        if (refusal != null) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.10f)
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(refusal.title, style = MaterialTheme.typography.titleSmall)
                        }
                        Text(
                            refusal.reason,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        Text(
                            refusal.alternative,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
            }
            item {
                OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                    Text("تمام")
                }
            }
            return@LazyColumn
        }

        if (plan.pluginChoices.isNotEmpty()) {
            item { SectionTitle("البلجنات اللي في الريبو") }
            items(plan.pluginChoices, key = { "plugin-" + it.root }) { choice ->
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = choice.installable) { onPickPlugin(choice.root) }
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(choice.shownName, style = MaterialTheme.typography.bodyLarge)
                            if (choice.description.isNotBlank()) {
                                Text(
                                    choice.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 2
                                )
                            }
                            // A catalog entry can point at another repository. Saying so here is
                            // the difference between a plugin that can be imported and a name
                            // that leads nowhere when tapped.
                            if (choice.elsewhere.isNotBlank()) {
                                Text(
                                    "ملفاته في ريبو تاني: ${choice.elsewhere}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            Text(
                                "${choice.skills} مهارة · ${choice.files} ملف" +
                                    if (choice.hasScripts) " · فيه سكربتات" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (choice.hasScripts) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            if (choice.installable) "افحص" else "مش مدعوم",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (choice.installable) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (plan.candidates.isNotEmpty()) {
            item { SectionTitle("مكوّنات جوه الريبو ده") }
            items(plan.candidates, key = { "candidate-" + it }) { path ->
                Text(
                    path,
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
                )
            }
        }

        // The scan card carries what the install brings and what it will not run. A plugin that
        // ships only commands, or only agents, has nothing in the skills count and everything in
        // this card, so it is drawn for those too rather than leaving the review silent about them.
        if (plan.skills.isNotEmpty() || plan.connectors.isNotEmpty() ||
            plan.commands.isNotEmpty() || plan.agents.isNotEmpty()
        ) {
            item { SectionTitle("الفحص قبل التثبيت") }
            item {
                Column {
                    InfoLine("المهارات", plan.skills.size.toString())
                    InfoLine("الملفات", "${plan.files.size} · ${bytesText(plan.totalBytes)}")
                    if (plan.connectors.isNotEmpty()) {
                        InfoLine(
                            "الموصّلات",
                            "${plan.connectors.count { it.configured }} متظبط من ${plan.connectors.size}"
                        )
                    }
                    InfoLine("الأذونات", plan.permissions.size.toString())
                    // Said before the install, not after it: these files are read and kept, but
                    // they do not run here, and a review that stayed quiet would promise them.
                    // A plugin whose dependency is missing does not work, so the review says so
                    // here rather than letting the first failed run be the introduction.
                    for (line in plan.dependencyLines(installedNames)) {
                        Text(
                            line,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    for (line in plan.signInLines()) {
                        Text(
                            line,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    for (line in plan.headerLines()) {
                        Text(
                            line,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    for (line in plan.userConfigLines()) {
                        Text(
                            line,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    for (line in plan.notImportedLines()) {
                        Text(
                            line,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    // What it brings and this app runs, said in the same breath as what it does
                    // not: a command and an agent are typed and called like anything else here.
                    if (plan.commands.isNotEmpty()) {
                        Text("الأوامر اللي هتتثبت", style = MaterialTheme.typography.labelLarge)
                        for (line in plan.commandLines()) {
                            Text(
                                // Isolated so a command name reads `/name` inside the Arabic
                                // list rather than `name/`.
                                CommandBidi.isolate(line),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (plan.agents.isNotEmpty()) {
                        Text("الوكلاء اللي هيتثبتوا", style = MaterialTheme.typography.labelLarge)
                        for (line in plan.agentLines()) {
                            Text(
                                line,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            if (plan.skills.isNotEmpty()) {
                item { Text("المهارات اللي جوه البلجن", style = MaterialTheme.typography.labelLarge) }
                items(plan.skills, key = { "skill-" + it.entryPath }) { skill ->
                    Column(Modifier.padding(vertical = 2.dp)) {
                        Text(skill.name, style = MaterialTheme.typography.bodyMedium)
                        if (skill.description.isNotBlank()) {
                            Text(
                                skill.description,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            "${skill.resources.size} ملف مرجعي · ${skill.entryPath}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (plan.connectors.isNotEmpty()) {
                item { Text("الموصّلات اللي بيعرّفها البلجن", style = MaterialTheme.typography.labelLarge) }
                items(plan.connectors, key = { "connector-" + it.name }) { connector ->
                    Text(
                        "${connector.name} · ${if (connector.configured) connector.host else "من غير عنوان"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (connector.configured) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (diff != null && diff.hasChanges) {
            item { SectionTitle("اللي هيتغير") }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (diff.versionChange.isNotBlank()) InfoLine("الإصدار", diff.versionChange)
                    for (change in diff.added) FileRow(change, "جديد")
                    for (change in diff.modified) FileRow(change, "اتعدل")
                    for (change in diff.removed) FileRow(change, "هيتشال")
                }
            }
            if (diff.newPermissions.isNotEmpty()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "التحديث ده بيطلب قدرات جديدة: " + diff.newPermissions.joinToString("، "),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        }

        item { SectionTitle("اللي هيتثبت") }
        items(plan.files, key = { it.path }) { file -> FileCard(file) }
        item {
            Text(
                "الإجمالي: ${plan.files.size} ملف · ${bytesText(plan.totalBytes)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (plan.permissions.isNotEmpty()) {
            item { SectionTitle("الأذونات المطلوبة") }
            items(plan.permissions, key = { it.cap }) { permission ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                permission.cap,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = FontFamily.Monospace
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            if (Capabilities.isSensitive(permission.cap)) {
                                Switch(
                                    checked = permission.cap !in declined,
                                    onCheckedChange = { onTogglePermission(permission.cap) }
                                )
                            }
                        }
                        Text(
                            Capabilities.meaning(permission.cap),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (permission.reason.isNotBlank()) {
                            Text(
                                "سبب المؤلف: ${permission.reason}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (permission.cap in declined) {
                            Text(
                                "هيتثبت من غير القدرة دي، فهيبقى محدود.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }

        if (plan.dependencies.isNotEmpty()) {
            item { SectionTitle("التبعيات") }
            items(plan.dependencies, key = { it.id }) { dependency ->
                Text(
                    "${dependency.id}${if (dependency.optional) " (اختياري)" else ""} " +
                        dependency.range,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        if (plan.risks.isNotEmpty()) {
            item { SectionTitle("المخاطر") }
            items(plan.risks) { risk -> BulletLine(risk) }
        }

        if (plan.warnings.isNotEmpty()) {
            item { SectionTitle("ملاحظات") }
            items(plan.warnings) { warning -> BulletLine(warning) }
        }

        item {
            Text(
                TrustPolicy.BADGE_NOTE,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onInstall,
                    enabled = plan.installable,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (plan.existing != null) "تحديث" else "تثبيت")
                }
                OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                    Text("إلغاء")
                }
            }
        }
    }
}

@Composable
private fun FileCard(file: PlannedFile) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                file.path,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                bytesText(file.bytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            "${file.role} · ${file.sha256.take(12)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun FileRow(change: FileChange, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            change.path,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun BulletLine(text: String) {
    Row {
        Icon(
            Icons.Outlined.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(14.dp)
                .padding(top = 2.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp)
        )
        Text(
            value,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
    }
}

fun bytesText(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f م.ب", bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> String.format(Locale.US, "%.1f ك.ب", bytes / 1024.0)
    else -> "$bytes بايت"
}
