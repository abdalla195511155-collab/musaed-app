package dev.musaed.app.ui.chat

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.ToolApproval

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSheet(
    keys: List<ApiKey>,
    activeId: String?,
    onDismiss: () -> Unit,
    onSelect: (ApiKey) -> Unit,
    health: Map<String, dev.musaed.app.data.KeyHealth> = emptyMap()
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 4.dp)) {
            Text("الموديل", style = MaterialTheme.typography.titleLarge)
            Text(
                "اختار المفتاح اللي يجاوب. الباقي احتياطي.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            if (keys.isEmpty()) {
                Text(
                    "مفيش مفاتيح. ضيف واحد من الإعدادات.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(keys, key = { it.id }) { key ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(key) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            // key label + health
                            Text(key.model, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "${key.label} · ${key.provider.name.lowercase()} · ${key.host}" +
                                    " · ${health[key.id]?.arabicLabel ?: "لسه متجربش"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (key.id == activeId) {
                            Icon(
                                Icons.Outlined.Check,
                                contentDescription = "مختار",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectSheet(
    projects: List<dev.musaed.app.data.Project>,
    currentId: String?,
    onDismiss: () -> Unit,
    onNone: () -> Unit,
    onPick: (String) -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 4.dp)) {
            Text("المشروع", style = MaterialTheme.typography.titleLarge)
            Text(
                "المحادثة دي تنتمي لمشروع؟ المشروع بيجمع تعليماته وملفاته مع بعض.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            SheetRow(
                label = "من غير مشروع",
                selected = currentId == null,
                onClick = onNone
            )
            projects.forEach { project ->
                SheetRow(
                    label = project.name,
                    selected = project.id == currentId,
                    onClick = { onPick(project.id) }
                )
            }
            if (projects.isEmpty()) {
                Text(
                    "مفيش مشاريع لسه. اعمل واحد من «المشاريع» في القائمة.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun SheetRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Outlined.FolderOpen,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "  $label",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            Icon(
                Icons.Outlined.Check,
                contentDescription = "مختار",
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkillSheet(
    skills: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 4.dp)) {
            Text("المهارات", style = MaterialTheme.typography.titleLarge)
            Text(
                "اختار مهارة للرسالة دي. بتتضاف لتعليمات الرسالة بس، ومش بتفضل بعدها.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            if (skills.isEmpty()) {
                Text(
                    "مفيش مهارات مفعّلة. ضيف واحدة من الإضافات.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(skills, key = { it.first }) { (name, description) ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(name) }
                            .padding(vertical = 10.dp)
                    ) {
                        Text("/" + name.replace(" ", "-").lowercase(), style = MaterialTheme.typography.bodyLarge)
                        if (description.isNotBlank()) {
                            Text(
                                description,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/**
 * The approval card, drawn inside the conversation at the point of the call. The turn is
 * suspended while it is on screen: allow once, allow this tool from now on, or deny.
 *
 * The card speaks the same language as a step row: one sentence about what is about to happen and
 * which files it touches, then what will be sent, then the decision. The tool's wire name and its
 * server are support details, not something a person has to read to say yes, so they sit behind
 * «التفاصيل التقنية» along with the raw request.
 */
@Composable
fun ToolApprovalCard(
    approval: ToolApproval,
    onAllowOnce: () -> Unit,
    onAlways: () -> Unit,
    onDeny: () -> Unit
) {
    var technical by remember(approval.id) { mutableStateOf(false) }
    val headline = remember(approval.server, approval.tool, approval.argumentsJson) {
        dev.musaed.app.data.TurnSteps.approval(
            approval.server,
            approval.tool,
            approval.argumentsJson
        )
    }
    val preview = remember(approval.argumentsJson) {
        dev.musaed.app.data.ApprovalPreview.preview(approval.argumentsJson)
    }

    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                RoundedCornerShape(18.dp)
            )
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.Build,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "محتاج موافقتك",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = headline,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            if (approval.changeNote.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = approval.changeNote,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            if (!preview.isEmpty) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "اللي هيتبعت فعلًا",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                )
                Spacer(Modifier.height(4.dp))
                // The values, in a sentence, and not the tool's own field names: a person giving
                // consent reads what will be sent, and the keys are wire material. They are one tap
                // away in «التفاصيل التقنية», with the raw request they belong to.
                Text(
                    text = preview.fields.joinToString(" · ") { it.value },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            // Code execution is the one call where a summary is not enough: the card shows the
            // script itself, so the yes is given to the code that will actually run.
            if (approval.code.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "الكود اللي هيتشغّل",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                )
                Spacer(Modifier.height(4.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = approval.code,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            TextButton(
                onClick = { technical = !technical },
                contentPadding = PaddingValues(0.dp)
            ) {
                Text(
                    text = if (technical) "اخفاء التفاصيل التقنية" else "التفاصيل التقنية",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                )
            }
            if (technical) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${approval.server} · ${approval.tool}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "الطلب الخام",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                )
                Spacer(Modifier.height(4.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = approval.argumentsJson.take(800),
                        style = dev.musaed.app.ui.ltrStyle(MaterialTheme.typography.bodySmall),
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .heightIn(max = 180.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = "هتتنفذ على جهازك. مفيش حاجة بتتحفظ غير لما توافق.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
            )

            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onAllowOnce,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("السماح مرة", style = MaterialTheme.typography.bodyLarge)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                // The refusal leads the row: the reading edge is where the eye lands first, and on
                // a card whose job is to make someone think, the safe answer is the easy one to
                // reach. The standing permission is the more dangerous of the two, so it is second.
                OutlinedButton(
                    onClick = onDeny,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    Text("رفض", style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onAlways,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    Text("السماح دايماً", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
