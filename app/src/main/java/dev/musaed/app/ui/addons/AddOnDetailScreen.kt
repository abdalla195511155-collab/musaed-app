package dev.musaed.app.ui.addons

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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.AddOnKind
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.UpdateCheck
import dev.musaed.app.data.UpdateState

/** One add-on: what it contains, which commit it came from, and how to turn it off. */
@Composable
fun AddOnDetailScreen(
    store: AddOnStore,
    addOnId: String,
    onBack: () -> Unit,
    onOpenConnectors: () -> Unit
) {
    val addOns by store.addOns.collectAsState()
    val addOn = addOns.firstOrNull { it.id == addOnId }
    val scope = rememberCoroutineScope()
    var update by remember(addOnId) { mutableStateOf<UpdateState>(UpdateState.Idle) }
    var updating by remember(addOnId) { mutableStateOf(false) }

    if (addOn == null) {
        Column(Modifier.fillMaxSize().padding(20.dp)) {
            Text("الإضافة دي مش متثبتة.", style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onBack, modifier = Modifier.padding(top = 12.dp)) { Text("رجوع") }
        }
        return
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
            Text(addOn.name, style = MaterialTheme.typography.titleLarge)
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text(
                    addOn.description.ifBlank { "من غير وصف." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp)) {
                        InfoLine("المصدر", addOn.source)
                        InfoLine("النوع", if (addOn.kind == AddOnKind.SKILL) "مهارة" else "كونكتور")
                        if (addOn.version.isNotBlank()) InfoLine("الإصدار", addOn.version)
                        if (addOn.commit.isNotBlank()) InfoLine("الـ commit", UpdateCheck.short(addOn.commit))
                        if (addOn.endpoint.isNotBlank()) InfoLine("السيرفر", addOn.endpoint)
                        InfoLine("متثبتة من", dev.musaed.app.data.ArabicDate.dayMonthYear(addOn.installedAt))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("مفعّلة", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Switch(
                                checked = addOn.enabled,
                                onCheckedChange = { store.setEnabled(addOn.id, it) }
                            )
                        }
                    }
                }
            }

            // The install is pinned to a commit, so checking for a newer one is an explicit tap.
            if (addOn.commit.isNotBlank() || addOn.source.isNotBlank()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text("التحديثات", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = when (val state = update) {
                                    UpdateState.Idle ->
                                        "الإضافة متثبتة على الـ commit اللي فوق. التطبيق مش بيحدّثها لوحده."
                                    UpdateState.Checking -> "بيسأل GitHub…"
                                    UpdateState.UpToDate -> "مفيش جديد: الريبو لسه على نفس الـ commit."
                                    is UpdateState.Available ->
                                        "فيه commit أحدث (${UpdateCheck.short(state.commit)})."
                                    is UpdateState.Failed -> state.message
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (update is UpdateState.Failed) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.padding(top = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    enabled = update !is UpdateState.Checking && !updating,
                                    onClick = {
                                        update = UpdateState.Checking
                                        scope.launch {
                                            update = checkHead(addOn.source, addOn.commit)
                                        }
                                    }
                                ) { Text("تحقق من التحديثات") }

                                if (update is UpdateState.Available) {
                                    Button(
                                        enabled = !updating,
                                        onClick = {
                                            updating = true
                                            scope.launch {
                                                val result = runCatching {
                                                    val fresh = dev.musaed.app.Graph.installer.inspect(addOn.source)
                                                    dev.musaed.app.Graph.addOns.install(fresh)
                                                    fresh
                                                }
                                                update = result.fold(
                                                    onSuccess = { UpdateState.UpToDate },
                                                    onFailure = {
                                                        UpdateState.Failed(
                                                            it.message ?: "مش قادر أحدّث الإضافة."
                                                        )
                                                    }
                                                )
                                                updating = false
                                            }
                                        }
                                    ) { Text(if (updating) "بيحدّث…" else "حدّث") }
                                }
                            }
                        }
                    }
                }
            }

            if (addOn.skills.isNotEmpty()) {
                item {
                    Text("المهارات (${addOn.skills.size})", style = MaterialTheme.typography.titleSmall)
                }
                item {
                    Text(
                        "ملف SKILL.md بيتحمّل وقت الاستخدام، مش مع كل رسالة: المساعد بيشوف الاسم " +
                            "والوصف بس، ولما السؤال يخص المهارة بيقرا الملف كامل.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                items(addOn.skills, key = { it.name }) { skill ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(skill.name, style = MaterialTheme.typography.bodyLarge)
                            if (skill.description.isNotBlank()) {
                                Text(
                                    skill.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                "${skill.body.length} حرف",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (addOn.endpoint.isNotBlank()) {
                item {
                    Button(onClick = onOpenConnectors) { Text("صلاحيات أدوات الكونكتور") }
                }
            }

            item {
                Button(
                    onClick = {
                        store.remove(addOn.id)
                        onBack()
                    },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                ) { Text("إزالة الإضافة") }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.padding(vertical = 1.dp)) {
        Text(
            "$label: ",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            value,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace
        )
    }
}

/** Asks GitHub for the repo head and compares it with the pinned commit. */
private suspend fun checkHead(source: String, pinned: String): UpdateState {
    val client = dev.musaed.app.Graph.github
    val ref = client.parseRepoInput(source)
        ?: return UpdateState.Failed("مش قادر أقرا مصدر الإضافة.")
    return try {
        val info = client.repo(ref)
        UpdateCheck.compare(pinned, client.headCommit(ref, info.defaultBranch))
    } catch (t: Throwable) {
        UpdateState.Failed(t.message ?: "مش قادر أوصل لـ GitHub.")
    }
}
