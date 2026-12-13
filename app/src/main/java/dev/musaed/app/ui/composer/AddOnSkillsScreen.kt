package dev.musaed.app.ui.composer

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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.composer.AddOnComponent
import dev.musaed.app.data.composer.AddOnComponents
import dev.musaed.app.data.composer.ComponentSkill
import dev.musaed.app.ui.forText

/**
 * One add-on's skills: one row per skill it declares, with its name and one line about it.
 *
 * The list is what the add-on or the imported plugin actually declares on the device, nothing
 * added and nothing guessed. Picking one puts `/skill-name` in the composer and goes back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddOnSkillsScreen(
    component: AddOnComponent?,
    selectedSkillId: String?,
    onBack: () -> Unit,
    onSelect: (AddOnComponent, ComponentSkill) -> Unit,
    onManage: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(component?.name ?: "الإضافة") },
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
            if (component == null) {
                Message(
                    title = "الإضافة مش موجودة",
                    body = "الإضافة دي اتشالت أو اتغيّر اسمها. ارجع للإضافات واختار واحدة تانية.",
                    action = "الإضافات" to onBack
                )
            } else if (component.skills.isEmpty()) {
                Message(
                    title = "الإضافة دي مفيهاش مهارات",
                    body = "مفيش أي SKILL.md جوه «${component.name}»، فمفيش حاجة تختارها. " +
                        "لو الإضافة المفروض فيها مهارات، شوف مصدرها من إدارة الإضافات.",
                    action = "إدارة الإضافات" to onManage
                )
            } else {
                Text(
                    "المهارات اللي الإضافة دي بتعلنها: ${component.skills.size}. " +
                        "اختار واحدة تتضاف كأمر في المحادثة.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp)
                )
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 14.dp, end = 14.dp, top = 4.dp, bottom = 12.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(component.skills, key = { it.id }) { skill ->
                        SkillRow(
                            skill = skill,
                            selected = skill.id == selectedSkillId,
                            onClick = { onSelect(component, skill) }
                        )
                    }
                }
            }

            if (component != null && component.skills.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(
                        onClick = onManage,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    ) {
                        Text("إدارة الإضافات", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun SkillRow(skill: ComponentSkill, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
        else MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.AutoAwesome,
                contentDescription = null,
                modifier = Modifier.size(17.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    AddOnComponents.skillName(skill.name),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val sentence = AddOnComponents.skillDescription(skill.name, skill.description)
                if (sentence.isNotBlank()) {
                    Text(
                        sentence,
                        style = MaterialTheme.typography.labelSmall.forText(sentence),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (selected) {
                Spacer(Modifier.width(6.dp))
                Icon(
                    Icons.Outlined.Check,
                    contentDescription = "مختارة للمحادثة",
                    modifier = Modifier.size(17.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun Message(title: String, body: String, action: Pair<String, () -> Unit>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 30.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(6.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = action.second) { Text(action.first) }
    }
}
