package dev.musaed.app.ui.connectors

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.ConnectorState
import dev.musaed.app.data.ConnectorStateText
import dev.musaed.app.data.McpServer
import dev.musaed.app.data.McpTool
import dev.musaed.app.data.NetSafety
import dev.musaed.app.data.PluginConnectors
import dev.musaed.app.data.ToolBridge
import dev.musaed.app.data.ToolCallEntry

/**
 * Connector setup. A server is only saved after a successful test connection, each tool it
 * exposes carries its own ask / allow / block decision, and the state line always comes from a
 * real `tools/list`: "متصل" is never shown for a server that was merely dialled.
 */
@Composable
fun ConnectorScreen(
    viewModel: ConnectorViewModel,
    onBack: () -> Unit
) {
    val settings by viewModel.settings.collectAsState()
    val tests by viewModel.tests.collectAsState()
    val damage by viewModel.damaged.collectAsState()

    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var headers by remember { mutableStateOf("") }
    val draftKey = "new"
    val draftTest = tests[draftKey] ?: TestState.Idle
    val pluginRows = viewModel.pluginConnectors()

    Column(Modifier.fillMaxSize()) {
        dev.musaed.app.ui.DamagedDataBanner(
            report = damage,
            onDismiss = viewModel::dismissDamage
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
            }
            Text("الكونكتورز", style = MaterialTheme.typography.titleLarge)
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(
                    "الكونكتور سيرفر MCP بيتكلم معاه التطبيق من جهازك مباشرة. " +
                        "مفيش أي حاجة بتعدي على سيرفر وسيط.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text("ضيف كونكتور", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text("الاسم") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = url,
                            onValueChange = { url = it },
                            label = { Text("رابط السيرفر") },
                            placeholder = { Text("https://mcp.example.com/mcp") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (NetSafety.isPublicPlainHttp(url)) {
                            Text(
                                text = NetSafety.WARNING,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = token,
                            onValueChange = { token = it },
                            label = { Text("التوكن (اختياري)") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = headers,
                            onValueChange = { headers = it },
                            label = { Text("هيدرز إضافية (اختياري)") },
                            placeholder = { Text("X-Api-Key: ...") },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "هيدر في كل سطر بصيغة الاسم: القيمة. بيتخزن مشفّر ومش بيظهر تاني.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(
                                onClick = { viewModel.testDraft(draftKey, url, token, headers) },
                                enabled = draftTest !is TestState.Testing
                            ) {
                                Text("اختبار الاتصال")
                            }
                            Spacer(Modifier.width(8.dp))
                            if (draftTest is TestState.Ok) {
                                Button(onClick = {
                                    viewModel.saveDraft(name, url, token, headers)
                                    name = ""; url = ""; token = ""; headers = ""
                                }) {
                                    Text("حفظ")
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        TestLine(draftTest)
                    }
                }
            }

            items(settings.mcpServers, key = { it.id }) { server ->
                ServerCard(
                    server = server,
                    test = tests[server.id] ?: TestState.Idle,
                    state = viewModel.stateFor(server.id),
                    tools = viewModel.toolsFor(server.id),
                    policyFor = viewModel::policyFor,
                    onTest = { viewModel.probeSaved(server.id) },
                    onPolicy = viewModel::setPolicy,
                    onRemove = { viewModel.remove(server.id) },
                    onEnabled = { enabled -> viewModel.setEnabled(server.id, enabled) },
                    onCredential = { newToken, newHeaders ->
                        viewModel.setCredential(server.id, newToken, newHeaders)
                    },
                    audit = viewModel.auditFor(server.name)
                )
            }

            if (pluginRows.isNotEmpty()) {
                item {
                    Text(
                        "كونكتورز جاية مع إضافات متثبتة",
                        style = MaterialTheme.typography.titleSmall
                    )
                }
                item {
                    Text(
                        "الإضافة سجّلت السيرفرات دي في .mcp.json. لما تفعّل واحد، بيتعامل زي أي كونكتور " +
                            "ضفته بإيدك: نفس الأدوات، نفس الصلاحيات، نفس الموافقة والسجل.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                items(pluginRows, key = { it.origin }) { row ->
                    PluginConnectorCard(
                        row = row,
                        onEnabled = { enabled ->
                            if (enabled) viewModel.enablePluginConnector(row)
                            else viewModel.disablePluginConnector(row)
                        }
                    )
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun TestLine(state: TestState) {
    when (state) {
        is TestState.Idle -> Unit
        is TestState.Testing -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.height(14.dp).width(14.dp), strokeWidth = 1.5.dp)
            Spacer(Modifier.width(8.dp))
            Text("بنجرّب…", style = MaterialTheme.typography.labelSmall)
        }

        is TestState.Ok -> Text(
            text = "اتصل بنجاح · ${ConnectorStateText.tools(state.tools.size)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )

        is TestState.Failed -> Text(
            text = state.message,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error
        )
    }
}

@Composable
private fun StateLine(state: ConnectorState?) {
    val known = state?.known == true
    val connected = state?.connected == true
    Text(
        text = ConnectorStateText.label(state),
        style = MaterialTheme.typography.labelMedium,
        color = when {
            !known -> MaterialTheme.colorScheme.onSurfaceVariant
            connected -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.error
        }
    )
}

@Composable
private fun ServerCard(
    server: McpServer,
    test: TestState,
    state: ConnectorState?,
    tools: List<McpTool>,
    policyFor: (String) -> String,
    onTest: () -> Unit,
    onPolicy: (String, String) -> Unit,
    onRemove: () -> Unit,
    onEnabled: (Boolean) -> Unit,
    onCredential: (String, String) -> Unit,
    audit: List<ToolCallEntry>
) {
    var expanded by remember(server.id) { mutableStateOf(false) }
    var editingCredential by remember(server.id) { mutableStateOf(false) }
    var newToken by remember(server.id) { mutableStateOf("") }
    var newHeaders by remember(server.id) { mutableStateOf("") }
    // The saved tool list, plus whatever a test just returned, so the card is never blank.
    val shownTools = ((test as? TestState.Ok)?.tools ?: tools).distinctBy { it.name }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(server.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = server.url,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (NetSafety.isPublicPlainHttp(server.url)) {
                        Text(
                            text = NetSafety.WARNING,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                Switch(checked = server.enabled, onCheckedChange = onEnabled)
                IconButton(onClick = onRemove) {
                    Icon(Icons.Outlined.Delete, contentDescription = "إزالة")
                }
            }
            Spacer(Modifier.height(6.dp))
            StateLine(state)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onTest, enabled = test !is TestState.Testing) {
                    Text("اختبار الاتصال")
                }
                Spacer(Modifier.width(8.dp))
                if (shownTools.isNotEmpty()) {
                    OutlinedButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) "إخفاء" else "الأدوات (${shownTools.size})")
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            TestLine(test)

            Spacer(Modifier.height(8.dp))
            Text(
                text = if (server.hasCredential) {
                    "بيانات الدخول: محفوظة ومشفّرة · مش بتظهر تاني"
                } else {
                    "بيانات الدخول: مفيش توكن محفوظ"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(onClick = { editingCredential = !editingCredential }) {
                Text(if (editingCredential) "إلغاء" else "تغيير بيانات الدخول")
            }
            if (editingCredential) {
                OutlinedTextField(
                    value = newToken,
                    onValueChange = { newToken = it },
                    label = { Text("توكن جديد (سيبه فاضي لو مش هتغيّره)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = newHeaders,
                    onValueChange = { newHeaders = it },
                    label = { Text("هيدرز (الاسم: القيمة في كل سطر)") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Button(onClick = {
                    onCredential(newToken, newHeaders)
                    newToken = ""
                    newHeaders = ""
                    editingCredential = false
                }) {
                    Text("حفظ بيانات الدخول")
                }
            }

            if (audit.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "آخر الأدوات اللي اشتغلت (${audit.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                audit.take(6).forEach { entry ->
                    Text(
                        text = "${entry.tool} · ${if (entry.isError) "خطأ" else "تمام"} · " +
                            "${entry.decision} · ${entry.durationMs}ms",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = if (entry.isError) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (expanded && shownTools.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                shownTools.forEach { tool ->
                    val key = ToolBridge.qualified(server.name, tool.name)
                    val policy = policyFor(key)
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = tool.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (tool.readOnly) "قراءة" else "كتابة",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (tool.readOnly) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.error
                            )
                        }
                        if (tool.description.isNotBlank()) {
                            Text(
                                text = tool.description,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("ask" to "اسأل", "allow" to "اسمح", "block" to "امنع").forEach { (value, label) ->
                                FilterChip(
                                    selected = policy == value,
                                    onClick = { onPolicy(key, value) },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginConnectorCard(
    row: PluginConnectors.Row,
    onEnabled: (Boolean) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(row.serverName, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = row.url,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "من الإضافة: ${row.recordName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = row.enabled, onCheckedChange = onEnabled)
        }
    }
}
