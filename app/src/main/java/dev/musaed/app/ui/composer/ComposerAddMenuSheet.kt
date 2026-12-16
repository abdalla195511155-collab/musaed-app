package dev.musaed.app.ui.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.composer.AddOnComponent
import dev.musaed.app.data.composer.ComponentSkill
import dev.musaed.app.ui.forText

/**
 * What the "+" in the composer opens, in this order: files, design system, add-ons, memory.
 *
 * Files routes to the picker the composer already uses, so there is one attach path and not two.
 * Add-ons opens the installed ones right here, with a search box and each one's skills a tap
 * further, which is the shape Claude's composer uses: pick the add-on, pick its skill, and the
 * `/skill` token lands in the message. Design system and memory have nothing behind them yet:
 * they are listed, they say so in words, and they cannot be tapped.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposerAddMenuSheet(
    onDismiss: () -> Unit,
    onAttachFiles: () -> Unit,
    onAddOns: () -> Unit,
    components: List<AddOnComponent> = emptyList(),
    selectedSkillId: String? = null,
    onPickSkill: (AddOnComponent, ComponentSkill) -> Unit = { _, _ -> },
    onOpenComponent: (AddOnComponent) -> Unit = {}
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        ComposerAddMenuContent(
            onAttachFiles = onAttachFiles,
            onAddOns = onAddOns,
            components = components,
            selectedSkillId = selectedSkillId,
            onPickSkill = onPickSkill,
            onOpenComponent = onOpenComponent
        )
    }
}

/**
 * The sheet's body on its own, so a JVM render test can photograph it: a ModalBottomSheet lives in
 * its own window and never shows up in a capture of the activity's decor view.
 */
@Composable
internal fun ComposerAddMenuContent(
    onAttachFiles: () -> Unit,
    onAddOns: () -> Unit,
    components: List<AddOnComponent> = emptyList(),
    selectedSkillId: String? = null,
    onPickSkill: (AddOnComponent, ComponentSkill) -> Unit = { _, _ -> },
    onOpenComponent: (AddOnComponent) -> Unit = {}
) {
    var addOnsOpen by remember { mutableStateOf(false) }
    var openId by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }

    val open = components.firstOrNull { it.id == openId }

    Column(Modifier.padding(horizontal = 18.dp, vertical = 4.dp)) {
        Text("إضافة للمحادثة", style = MaterialTheme.typography.titleLarge)
        Text(
            "اللي لسه مش جاهز مكتوب جنبه إنه مش متاح، ومش بيتفتح.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))
        AddMenuRow(
            label = "إرفاق ملف أو صورة",
            description = "ملفات من الموبايل تتقرا مع رسالتك.",
            icon = Icons.Outlined.AttachFile,
            enabled = true,
            onClick = onAttachFiles
        )
        AddMenuRow(
            label = "نظام التصميم",
            description = "لسه مش موجود في النسخة دي.",
            icon = Icons.Outlined.Palette,
            enabled = false,
            onClick = {}
        )
        AddMenuRow(
            label = "المهارات والإضافات",
            description = "اختار مهارة جاهزة وابدأ بيها.",
            icon = Icons.Outlined.Extension,
            enabled = true,
            accent = true,
            trailing = if (addOnsOpen) "︿" else "﹀",
            onClick = {
                addOnsOpen = !addOnsOpen
                if (!addOnsOpen) openId = null
            }
        )
        AddMenuRow(
            label = "الذاكرة",
            description = "لسه مش موجودة في النسخة دي.",
            icon = Icons.Outlined.Psychology,
            enabled = false,
            onClick = {}
        )

        if (addOnsOpen) {
            Spacer(Modifier.height(4.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (open == null) {
                    PluginList(
                        components = components,
                        query = query,
                        onQuery = { query = it },
                        onOpen = { openId = it.id },
                        onManage = onAddOns
                    )
                } else {
                    PluginSkills(
                        component = open,
                        selectedSkillId = selectedSkillId,
                        onBack = { openId = null },
                        onPick = { skill -> onPickSkill(open, skill) },
                        onOpenPage = { onOpenComponent(open) }
                    )
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

/** The installed add-ons inside the sheet: a search box, then one row each, then management. */
@Composable
private fun PluginList(
    components: List<AddOnComponent>,
    query: String,
    onQuery: (String) -> Unit,
    onOpen: (AddOnComponent) -> Unit,
    onManage: () -> Unit
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        placeholder = {
            Text("دوّر على إضافة", style = MaterialTheme.typography.labelSmall)
        },
        leadingIcon = {
            Icon(
                Icons.Outlined.Search,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        textStyle = MaterialTheme.typography.bodyMedium,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
    )
    Spacer(Modifier.height(6.dp))

    val needle = query.trim()
    val matches = if (needle.isEmpty()) components else components.filter {
        it.name.contains(needle, ignoreCase = true) ||
            it.description.contains(needle, ignoreCase = true) ||
            it.skills.any { skill -> skill.name.contains(needle, ignoreCase = true) }
    }

    if (matches.isEmpty()) {
        Text(
            if (components.isEmpty()) "مفيش إضافة متثبتة. ثبّت واحدة من إدارة الإضافات."
            else "مفيش إضافة بالاسم ده.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 10.dp)
        )
    }

    matches.forEach { component ->
        PluginRow(component = component, onClick = { onOpen(component) })
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onManage)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Outlined.Extension,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(10.dp))
        Text(
            "إدارة الإضافات وإضافة جديدة",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/** One add-on inside the sheet: its name, one line of status, and a chevron to its skills. */
@Composable
private fun PluginRow(component: AddOnComponent, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Outlined.Extension,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                component.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                component.status,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            "﹀",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** One add-on's skills, inside the sheet: pick one and its `/token` goes to the composer. */
@Composable
private fun PluginSkills(
    component: AddOnComponent,
    selectedSkillId: String?,
    onBack: () -> Unit,
    onPick: (ComponentSkill) -> Unit,
    onOpenPage: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onBack)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "الإضافات",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(6.dp))
        Text("‹", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(6.dp))
        Text(
            component.name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }

    if (component.skills.isEmpty()) {
        Text(
            "الإضافة دي مفيهاش مهارات، فمفيش حاجة تختارها.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 10.dp)
        )
    }

    // Tapping a skill marks it; the skill is used when the person confirms. A tap that
    // immediately changed the conversation is how a wrong skill got used by accident.
    var picked by remember(component.id, selectedSkillId) { mutableStateOf(selectedSkillId) }
    component.skills.forEach { skill ->
        val selected = skill.id == picked
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { picked = skill.id }
                .padding(vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.AutoAwesome,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    skill.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (skill.description.isNotBlank()) {
                    Text(
                        skill.description,
                        style = MaterialTheme.typography.labelSmall.forText(skill.description),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (selected) {
                Text(
                    "مختارة",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }

    val chosen = component.skills.firstOrNull { it.id == picked }
    Button(
        onClick = { chosen?.let(onPick) },
        enabled = chosen != null,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
    ) {
        Text("استخدم المهارة")
    }
    Text(
        "تقدر تغيّرها في أي وقت من زر الإضافة.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp)
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenPage)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "افتح صفحة الإضافة",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun AddMenuRow(
    label: String,
    description: String,
    icon: ImageVector,
    enabled: Boolean,
    trailing: String? = null,
    /** The row that leads somewhere the person came for is tinted, as in the approved design. */
    accent: Boolean = false,
    onClick: () -> Unit
) {
    val dim = if (enabled) 1f else 0.55f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .then(
                if (accent) Modifier.background(
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    RoundedCornerShape(12.dp)
                ) else Modifier
            )
            .padding(horizontal = if (accent) 8.dp else 0.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = dim)
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                description,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = dim)
            )
        }
        when {
            !enabled -> Text(
                "لسه مش متاح",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            )

            trailing != null -> Text(
                trailing,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
