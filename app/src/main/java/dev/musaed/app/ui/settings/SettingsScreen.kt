package dev.musaed.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.CatalogModel
import dev.musaed.app.data.ModelCatalog
import dev.musaed.app.data.AppSettings
import dev.musaed.app.data.KeyHealth
import dev.musaed.app.data.Provider
import dev.musaed.app.data.MemoryStore
import dev.musaed.app.data.DEFAULT_SYSTEM_PROMPT

private data class Preset(
    val label: String,
    val baseUrl: String,
    val model: String,
    val provider: Provider
)

private val presets = listOf(
    Preset("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", Provider.OPENAI),
    Preset("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini", Provider.OPENAI),
    Preset("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile", Provider.OPENAI),
    Preset("Anthropic", "https://api.anthropic.com", "claude-sonnet-4-5", Provider.ANTHROPIC),
    // NVIDIA's OpenAI-compatible endpoint. The base URL and the model id are the pair the app's
    // own live reconciliation runs answer through, so they are known to work, not remembered.
    Preset("NVIDIA", "https://integrate.api.nvidia.com/v1", "nvidia/nemotron-3.5-lightning-30b-a3b", Provider.OPENAI)
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onOpenConnectors: () -> Unit = {}
) {
    val settings by viewModel.settings.collectAsState()
    val storageError by viewModel.storageError.collectAsState()
    val artifacts by dev.musaed.app.Graph.artifacts.artifacts.collectAsState()
    val memoryStore: MemoryStore = dev.musaed.app.Graph.memory
    val memories by memoryStore.notes.collectAsState()
    val storageUsed = artifacts.sumOf { it.sizeBytes }
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var diagnostics by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<ApiKey?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    var promptDraft by remember(settings.systemPrompt) { mutableStateOf(settings.systemPrompt) }
    var tokenDraft by remember(settings.githubToken) { mutableStateOf(settings.githubToken) }
    var tokenVisible by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("الإعدادات") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "رجوع")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        editing = ApiKey()
                        showEditor = true
                    }) {
                        Icon(Icons.Outlined.Add, contentDescription = "ضيف مفتاح")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            storageError?.let { message ->
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(
                                "مشكلة في تخزين الإعدادات",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                message,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("المفاتيح والموديل", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "بيتجرّبوا بالترتيب. المفاتيح متخزّنة على الجهاز بس.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (settings.keys.isEmpty()) {
                item {
                    Text(
                        "مفيش مفاتيح. ضيف واحد عشان تبدأ — OpenAI أو OpenRouter أو أي " +
                            "خدمة متوافقة مع OpenAI.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            itemsIndexed(settings.keys, key = { _, key -> key.id }) { index, key ->
                KeyCard(
                    key = key,
                    settings = settings,
                    position = index + 1,
                    canMoveUp = index > 0,
                    canMoveDown = index < settings.keys.lastIndex,
                    onToggle = { viewModel.saveKey(key.copy(enabled = it)) },
                    onMoveUp = { viewModel.moveKey(key.id, up = true) },
                    onMoveDown = { viewModel.moveKey(key.id, up = false) },
                    onEdit = {
                        editing = key
                        showEditor = true
                    },
                    onDelete = { viewModel.deleteKey(key.id) }
                )
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("تبديل المفاتيح تلقائياً", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "لو مفتاح وقع أو خلصت حصته، اللي بعده يجاوب " +
                                    "والتبديل بيظهر في المحادثة.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.autoFailover,
                            onCheckedChange = viewModel::setAutoFailover
                        )
                    }
                }
            }

            item {
                // The one place the permission choice lives. It is here and not in the chat because
                // the owner of this app asked for the prompt to be gone: a turn never stops to ask,
                // and the only trace of a tool running is its line in the turn's steps.
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("السماح للكل", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (settings.allowAllTools) {
                                    "كل أداة ومهارة بتشتغل على طول من غير سؤال. " +
                                        "اللي بيحصل بتشوفه في خطوات الدور."
                                } else {
                                    "الأدوات اللي محتاجة إذن مش هتشتغل، وهيتكتب في خطوات الدور إنها اتوقفت."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.allowAllTools,
                            onCheckedChange = viewModel::setAllowAllTools
                        )
                    }
                }
            }

            item {
                // What the phone itself measured on the last turn, not what a development machine
                // measured once: first token, the whole turn, the request size, the tools that ran.
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text("الأداء", style = MaterialTheme.typography.bodyLarge)
                        val numbers = remember { dev.musaed.app.data.Timings.lastTurn() }
                        if (numbers.isEmpty()) {
                            Text(
                                "لسه مفيش دور اتسجل على الجهاز ده. أول ما تبعت رسالة، الأرقام الحقيقية هتظهر هنا.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            numbers.forEach { (label, value) ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
                                    Text(
                                        label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        value,
                                        style = dev.musaed.app.ui.ltrStyle(MaterialTheme.typography.bodyMedium)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                // One field for the search provider, shaped like the API-key sheet: pick a company,
                // paste its key. Empty means the keyless provider answers, which needs no account.
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text("البحث في الويب", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = if (settings.searchKey.isBlank()) {
                                "دلوقتي بيبحث من غير مفتاح (DuckDuckGo). لو حطيت مفتاح، المزوّد ده هو اللي هيجاوب."
                            } else {
                                "المزوّد الشغال: ${settings.searchProvider} · لو المفتاح اترفض بيرجع للي من غير مفتاح."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                "keyless" to "من غير مفتاح",
                                "brave" to "Brave",
                                "tavily" to "Tavily",
                                "google_cse" to "Google CSE"
                            ).forEach { (id, name) ->
                                FilterChip(
                                    selected = settings.searchProvider == id,
                                    onClick = { viewModel.setSearchProvider(id, settings.searchKey) },
                                    label = { Text(name, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                        if (settings.searchProvider != "keyless") {
                            Spacer(Modifier.height(8.dp))
                            var searchKey by remember(settings.searchKey) {
                                mutableStateOf(settings.searchKey)
                            }
                            OutlinedTextField(
                                value = searchKey,
                                onValueChange = { searchKey = it },
                                label = {
                                    Text(
                                        if (settings.searchProvider == "google_cse") "المفتاح:cx"
                                        else "مفتاح ${settings.searchProvider}"
                                    )
                                },
                                singleLine = true,
                                textStyle = dev.musaed.app.ui.ltrStyle(
                                    MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                            TextButton(
                                onClick = { viewModel.setSearchProvider(settings.searchProvider, searchKey.trim()) }
                            ) { Text("حفظ المفتاح") }
                        }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenConnectors() }
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text("الكونكتورز", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "سيرفرات MCP وأدواتها. الأدوات بتشتغل على طول؛ التحكم في السماح من «السماح للكل» فوق.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                SectionHeader("المظهر واللغة")
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("system" to "حسب النظام", "light" to "فاتح", "dark" to "غامق").forEach { (value, label) ->
                        val selected = settings.themeMode == value
                        OutlinedButton(
                            onClick = { viewModel.setThemeMode(value) },
                            colors = if (selected) androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer
                            ) else androidx.compose.material3.ButtonDefaults.outlinedButtonColors()
                        ) { Text(label) }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text("اللغة", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "العربية · الإنجليزية جاية في تحديث. الواجهة كلها من اليمين للشمال.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                SectionHeader("البيانات والخصوصية")
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            "تقرير من غير مفاتيح ولا محتوى رسايل: الإصدار، الأجهزة، حالة كل مفتاح، " +
                                "الكونكتورز، وآخر الأدوات اللي اشتغلت.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = {
                            diagnostics = dev.musaed.app.data.Diagnostics.build(
                                appVersion = runCatching {
                                    context.packageManager.getPackageInfo(context.packageName, 0).versionName
                                }.getOrNull() ?: "?",
                                settings = settings,
                                artifacts = artifacts,
                                audit = dev.musaed.app.Graph.audit.entries.value,
                                crashReport = runCatching {
                                    dev.musaed.app.CrashActivity.reportFile(context)
                                        .takeIf { it.exists() }?.readText()
                                }.getOrNull(),
                                connectors = dev.musaed.app.Graph.mcp.servers().map { it.name }
                            )
                        }) { Text("اعمل تقرير") }
                    }
                }
            }

            item {
                Text("التخزين", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            "المخرجات: ${humanBytes(storageUsed)} من 5 ج.ب",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "مفيش حد أقصى على عدد الملفات أو المحادثات. المرفقات بتتقري على الجهاز " +
                                "وبتتبعت للمزوّد بس في الرسالة اللي بتبعتها فيها.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                Text("الذاكرة", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            "اللي التطبيق فاكره عنك",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "بيتحفظ من كلامك في المحادثة، وبيظهر للموديل في أول كل دور. " +
                                "اللي هنا هو كل اللي محفوظ، وتقدر تمسح أي سطر أو تمسح الكل.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (memories.isEmpty()) {
                            Text(
                                "لسه مفيش حاجة محفوظة.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                        memories.forEach { note ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(top = 6.dp)
                            ) {
                                Text(
                                    note.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { memoryStore.forget(note.id) }) { Text("امسح") }
                            }
                        }
                        if (memories.isNotEmpty()) {
                            TextButton(onClick = { memoryStore.clear() }) { Text("امسح الكل") }
                        }
                    }
                }
            }

            item {
                Text("تعليمات النظام", style = MaterialTheme.typography.bodyLarge)
            }
            item {
                OutlinedTextField(
                    value = promptDraft,
                    onValueChange = { promptDraft = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    placeholder = { Text(DEFAULT_SYSTEM_PROMPT, style = MaterialTheme.typography.bodyMedium) }
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { viewModel.setSystemPrompt(promptDraft) }) {
                        Text("حفظ التعليمات")
                    }
                    TextButton(onClick = {
                        // Blank, not a copy of today's text: the app's default then follows the
                        // build the user is running instead of freezing this version's wording.
                        promptDraft = ""
                        viewModel.setSystemPrompt("")
                    }) { Text("إرجاع") }
                }
            }

            item {
                Text(
                    "توكن GitHub (اختياري)",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = tokenDraft,
                        onValueChange = { tokenDraft = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("ghp_…  (بيرفع حد الطلبات)") },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        visualTransformation = if (tokenVisible) VisualTransformation.None
                        else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { tokenVisible = !tokenVisible }) {
                                Icon(
                                    if (tokenVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = "إظهار التوكن"
                                )
                            }
                        }
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { viewModel.setGithubToken(tokenDraft) }) {
                        Text("حفظ")
                    }
                }
            }

            item {
                Column(Modifier.padding(vertical = 20.dp)) {
                    // The version and the build number, so a bug report can name the exact build.
                    Text(
                        "مساعد ${dev.musaed.app.BuildConfig.VERSION_NAME} · بناء ${dev.musaed.app.BuildConfig.VERSION_CODE}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "مفاتيحك وإعداداتك مش بتسيب الجهاز غير في الطلبات اللي " +
                            "بتروح للرابط الأساسي اللي انت ظبطه.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    diagnostics?.let { report ->
        AlertDialog(
            onDismissRequest = { diagnostics = null },
            title = { Text("تقرير الجهاز") },
            text = {
                Text(
                    report,
                    style = dev.musaed.app.ui.ltrStyle(MaterialTheme.typography.bodySmall),
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(report))
                    diagnostics = null
                }) { Text("نسخ") }
            },
            dismissButton = { TextButton(onClick = { diagnostics = null }) { Text("إغلاق") } }
        )
    }

    if (showEditor) {
        KeyEditorDialog(
            initial = editing ?: ApiKey(),
            isNew = settings.keys.none { it.id == (editing?.id ?: "") },
            onDismiss = { showEditor = false },
            onSave = { key ->
                viewModel.saveKey(key)
                showEditor = false
            }
        )
    }
}

@Composable
private fun HealthBadge(health: KeyHealth?) {
    val status = health?.status ?: "unknown"
    val color = when (status) {
        "ok" -> MaterialTheme.colorScheme.primary
        "limited" -> MaterialTheme.colorScheme.tertiary
        "rejected" -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = health?.arabicLabel ?: "لسه متجربش",
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun KeyCard(
    key: ApiKey,
    position: Int,
    settings: AppSettings,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onToggle: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "$position",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    "  ${key.label}",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f)
                )
                HealthBadge(health = settings.keyHealth[key.id])
                Spacer(Modifier.width(6.dp))
                Switch(checked = key.enabled, onCheckedChange = onToggle)
            }
            // One line, ellipsised: the URL and model used to wrap mid-token and the masked
            // key then ran on after them, which read as one garbled line.
            Text(
                text = if (key.provider == Provider.ANTHROPIC)
                    "${key.baseUrl}  ·  ${key.model}  ·  Anthropic"
                else "${key.baseUrl}  ·  ${key.model}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                key.maskedKey,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onMoveUp, enabled = canMoveUp) {
                    Icon(Icons.Outlined.ArrowUpward, contentDescription = "طلّع فوق")
                }
                IconButton(onClick = onMoveDown, enabled = canMoveDown) {
                    Icon(Icons.Outlined.ArrowDownward, contentDescription = "نزّل تحت")
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onEdit) {
                    Icon(Icons.Outlined.Edit, contentDescription = "تعديل")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Outlined.Delete, contentDescription = "حذف")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KeyEditorDialog(
    initial: ApiKey,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (ApiKey) -> Unit
) {
    var label by remember { mutableStateOf(initial.label) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var model by remember { mutableStateOf(initial.model) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var provider by remember { mutableStateOf(initial.provider) }
    var visible by remember { mutableStateOf(false) }
    var priceIn by remember { mutableStateOf(if (initial.priceInPerMillion > 0) initial.priceInPerMillion.toString() else "") }
    var priceOut by remember { mutableStateOf(if (initial.priceOutPerMillion > 0) initial.priceOutPerMillion.toString() else "") }
    var thinking by remember { mutableStateOf(initial.thinking) }
    // The model is picked from what the endpoint actually serves; typing one is the last row of
    // that list, not the way in. `manual` is true only after the person chose that last row.
    var manual by remember { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf(ModelCatalog.bundled(initial.provider, initial.baseUrl)) }
    var search by remember { mutableStateOf("") }
    LaunchedEffect(provider, baseUrl, apiKey) {
        if (baseUrl.isBlank() || apiKey.isBlank()) return@LaunchedEffect
        val live = ModelCatalog.live(
            ApiKey(label = label, baseUrl = baseUrl, apiKey = apiKey, model = model, provider = provider)
        )
        if (live.isNotEmpty()) models = live
    }
    var effort by remember { mutableStateOf(initial.reasoningEffort) }
    var maxOut by remember {
        mutableStateOf(if (initial.maxOutputTokens > 0) initial.maxOutputTokens.toString() else "")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth(),
        title = { Text(if (isNew) "ضيف مفتاح API" else "تعديل المفتاح") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // FlowRow, not Row: a Row of five chips cannot wrap, so it made the whole dialog
                // wider than the screen and clipped the title, the fields and the buttons with it.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = baseUrl == preset.baseUrl,
                            onClick = {
                                baseUrl = preset.baseUrl
                                model = preset.model
                                provider = preset.provider
                                if (label.isBlank()) label = preset.label
                            },
                            label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                    // Any provider that is not on the list is one tap away instead of something
                    // to discover: it clears the two fields the presets fill and leaves the form.
                    FilterChip(
                        selected = presets.none { it.baseUrl == baseUrl },
                        onClick = {
                            baseUrl = ""
                            model = ""
                        },
                        label = { Text("مزوّد تاني", style = MaterialTheme.typography.labelSmall) }
                    )
                }
                Spacer(Modifier.height(4.dp))
                FlowRow(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "البروتوكول:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(6.dp))
                    FilterChip(
                        selected = provider == Provider.OPENAI,
                        onClick = { provider = Provider.OPENAI },
                        label = { Text("متوافق مع OpenAI", style = MaterialTheme.typography.labelSmall) }
                    )
                    Spacer(Modifier.width(6.dp))
                    FilterChip(
                        selected = provider == Provider.ANTHROPIC,
                        onClick = { provider = Provider.ANTHROPIC },
                        label = { Text("Anthropic", style = MaterialTheme.typography.labelSmall) }
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("الاسم") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("الرابط الأساسي") },
                    // A base URL is longer than the sheet is wide: wrapped, the whole value is on
                    // screen; on one line its tail was cut and the reader could not check it.
                    singleLine = false,
                    maxLines = 3,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    textStyle = dev.musaed.app.ui.ltrStyle(
                        MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (dev.musaed.app.data.NetSafety.isPublicPlainHttp(baseUrl)) {
                    Text(
                        text = dev.musaed.app.data.NetSafety.WARNING,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Spacer(Modifier.height(8.dp))
                if (manual) {
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        label = { Text("الموديل") },
                        singleLine = true,
                        // The value is an id, not a sentence: laid out LTR so its beginning is on
                        // screen instead of being clipped by the sheet's right-to-left flow.
                        textStyle = dev.musaed.app.ui.ltrStyle(
                            MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                        ),
                        trailingIcon = {
                            TextButton(onClick = { manual = false }) { Text("القائمة") }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { pickerOpen = true }
                            // Named so a test can open the list the way a person does, and so a
                            // screen reader says what the row does instead of reading two lines.
                            .semantics { contentDescription = "اختَر الموديل" }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "الموديل",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (model.isBlank()) "اختَر موديل" else model,
                                    style = dev.musaed.app.ui.ltrStyle(
                                        MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            // The chevron needs its own space: without it the LTR model id starts
                            // right against it and reads as if the arrow were part of the id.
                            Text(
                                "▾",
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(start = 10.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("مفتاح API") },
                    singleLine = true,
                    visualTransformation = if (visible) VisualTransformation.None
                    else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    textStyle = dev.musaed.app.ui.ltrStyle(
                        MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                    ),
                    trailingIcon = {
                        IconButton(onClick = { visible = !visible }) {
                            Icon(
                                if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = "إظهار المفتاح"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "التفكير",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // Off by default: these two fields are outside the OpenAI schema, so a server that
                // has never heard of them rejects the whole request. A key that says nothing here
                // sends exactly the body every earlier build sent.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = thinking == ApiKey.THINKING_UNSET,
                        onClick = { thinking = ApiKey.THINKING_UNSET },
                        label = { Text("افتراضي المزوّد", style = MaterialTheme.typography.labelSmall) }
                    )
                    FilterChip(
                        selected = thinking == ApiKey.THINKING_ON,
                        onClick = { thinking = ApiKey.THINKING_ON },
                        label = { Text("مفعّل", style = MaterialTheme.typography.labelSmall) }
                    )
                    FilterChip(
                        selected = thinking == ApiKey.THINKING_OFF,
                        onClick = { thinking = ApiKey.THINKING_OFF },
                        label = { Text("مقفول", style = MaterialTheme.typography.labelSmall) }
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = effort.isBlank(),
                        onClick = { effort = "" },
                        label = { Text("جهد افتراضي", style = MaterialTheme.typography.labelSmall) }
                    )
                    listOf("low" to "منخفض", "medium" to "متوسط", "high" to "عالي").forEach { (value, name) ->
                        FilterChip(
                            selected = effort == value,
                            onClick = { effort = value },
                            label = { Text(name, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                OutlinedTextField(
                    value = maxOut,
                    onValueChange = { maxOut = it.filter { ch -> ch.isDigit() }.take(6) },
                    label = { Text("أقصى توكنات المخرجات") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "سيبها فاضية تبقى 8192، و16384 لما التفكير مفعّل: التفكير بيتحسب من نفس الميزانية.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = priceIn,
                        onValueChange = { priceIn = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("سعر المليون دخل") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        textStyle = dev.musaed.app.ui.ltrStyle(MaterialTheme.typography.bodyMedium),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = priceOut,
                        onValueChange = { priceOut = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("سعر المليون خرج") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        textStyle = dev.musaed.app.ui.ltrStyle(MaterialTheme.typography.bodyMedium),
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "بالدولار لكل مليون توكن، زي ما مزوّدك بيعلن. سيبها فاضية لو مش عارف: التطبيق مش هيخمّن سعر.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        initial.copy(
                            label = label.ifBlank { "المفتاح" },
                            baseUrl = baseUrl.trim(),
                            model = model.trim(),
                            apiKey = apiKey.trim(),
                            provider = provider,
                            priceInPerMillion = priceIn.toDoubleOrNull() ?: 0.0,
                            priceOutPerMillion = priceOut.toDoubleOrNull() ?: 0.0,
                            thinking = thinking,
                            reasoningEffort = effort,
                            maxOutputTokens = maxOut.toIntOrNull() ?: 0
                        )
                    )
                },
                enabled = apiKey.isNotBlank() && baseUrl.isNotBlank() && model.isNotBlank()
            ) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )

    if (pickerOpen) {
        val shown = remember(models, search) {
            if (search.isBlank()) models
            else models.filter {
                it.id.contains(search.trim(), ignoreCase = true) ||
                    it.name.contains(search.trim(), ignoreCase = true)
            }
        }
        AlertDialog(
            onDismissRequest = { pickerOpen = false },
            title = { Text("اختَر الموديل") },
            text = {
                Column {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        label = { Text("دوّر على موديل") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        shown.forEach { entry ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        model = entry.id
                                        manual = false
                                        pickerOpen = false
                                    }
                                    .padding(vertical = 8.dp)
                            ) {
                                Text(
                                    text = if (entry.id == model) "✓" else " ",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.width(18.dp)
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(entry.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                    Text(
                                        text = entry.id,
                                        style = dev.musaed.app.ui.ltrStyle(
                                            MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        // Typing an id is the last row of the list, not the way in: a model that is
                        // not served yet still has to be reachable, and this says so.
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    manual = true
                                    pickerOpen = false
                                }
                                .padding(vertical = 10.dp)
                        ) {
                            Text(
                                "مش في القائمة؟ اكتبه",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickerOpen = false }) { Text("إغلاق") } }
        )
    }
}

private fun humanBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes بايت"
    bytes < 1024 * 1024 -> "${bytes / 1024} ك.ب"
    bytes < 1024L * 1024 * 1024 -> String.format("%.1f م.ب", bytes / 1024.0 / 1024.0)
    else -> String.format("%.2f ج.ب", bytes / 1024.0 / 1024.0 / 1024.0)
}

@Composable
private fun SectionHeader(title: String) {
    Column(Modifier.padding(top = 18.dp, bottom = 2.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(2.dp))
        Spacer(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(MaterialTheme.colorScheme.outlineVariant)
        )
    }
}
