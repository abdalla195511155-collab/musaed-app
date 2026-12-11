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
import androidx.compose.material3.Text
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
import dev.musaed.app.data.McpServer
import dev.musaed.app.data.McpTool
import dev.musaed.app.data.ToolBridge

/**
 * Connector setup. A server is only saved after a successful test connection, and each tool
 * it exposes carries its own ask / allow / block decision, editable here at any time.
 */
@Composable
fun ConnectorScreen(
    viewModel: ConnectorViewModel,
    onBack: () -> Unit
) {
    val settings by viewModel.settings.collectAsState()
    val tests by viewModel.tests.collectAsState()

    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    val draftKey = "new"
    val draftTest = tests[draftKey] ?: TestState.Idle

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
                        if (dev.musaed.app.data.NetSafety.isPublicPlainHttp(url)) {
                            Text(
                                text = dev.musaed.app.data.NetSafety.WARNING,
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
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(
                                onClick = { viewModel.test(draftKey, url, token) },
                                enabled = draftTest !is TestState.Testing
                            ) {
                                Text("اختبار الاتصال")
                            }
                            Spacer(Modifier.width(8.dp))
                            if (draftTest is TestState.Ok) {
                                Button(onClick = {
                                    viewModel.save(null, name, url, token)
                                    name = ""; url = ""; token = ""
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
                    policyFor = viewModel::policyFor,
                    onTest = { viewModel.test(server.id, server.url, server.token) },
                    onPolicy = viewModel::setPolicy,
                    onRemove = { viewModel.remove(server.id) },
                    audit = viewModel.auditFor(server.name)
                )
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
            text = "اتصل بنجاح · ${state.tools.size} أداة",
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
private fun ServerCard(
    server: McpServer,
    test: TestState,
    policyFor: (String) -> String,
    onTest: () -> Unit,
    onPolicy: (String, String) -> Unit,
    onRemove: () -> Unit,
    audit: List<dev.musaed.app.data.ToolCallEntry>
) {
    var expanded by remember(server.id) { mutableStateOf(true) }
    val tools: List<McpTool> = (test as? TestState.Ok)?.tools ?: emptyList()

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
                    if (dev.musaed.app.data.NetSafety.isPublicPlainHttp(server.url)) {
                        Text(
                            text = dev.musaed.app.data.NetSafety.WARNING,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                IconButton(onClick = onRemove) {
                    Icon(Icons.Outlined.Delete, contentDescription = "إزالة")
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onTest, enabled = test !is TestState.Testing) {
                    Text(if (tools.isEmpty()) "اختبار وجلب الأدوات" else "تحديث الأدوات")
                }
                Spacer(Modifier.width(8.dp))
                if (tools.isNotEmpty()) {
                    OutlinedButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) "إخفاء" else "الأدوات (${tools.size})")
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            TestLine(test)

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

            if (expanded && tools.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                tools.forEach { tool ->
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
