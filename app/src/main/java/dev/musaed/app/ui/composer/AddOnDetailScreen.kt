package dev.musaed.app.ui.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Button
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.composer.AddOnComponent
import dev.musaed.app.data.composer.AddOnComponents
import dev.musaed.app.data.composer.ComponentFile
import dev.musaed.app.data.composer.ComponentSkill
import dev.musaed.app.ui.SelectionDot
import dev.musaed.app.ui.chat.SparkleStar
import dev.musaed.app.ui.forText
import dev.musaed.app.ui.isolate
import dev.musaed.app.ui.ltr

/**
 * One add-on, opened, in the design's shape: the skills as rows with the one in use marked, and one
 * full-width button at the bottom that puts the marked skill in the conversation.
 *
 * Nothing is picked by opening a row: a tap marks the skill, and the button is what uses it. That is
 * the same two steps as the picker sheet, so the same skill behaves the same way in both places.
 *
 * The files that were really installed are one row down the page rather than a tab of their own:
 * they are the receipt for the install, not the reason the page is open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddOnDetailScreen(
    component: AddOnComponent?,
    selectedSkillId: String?,
    onBack: () -> Unit,
    onSelectSkill: (AddOnComponent, ComponentSkill) -> Unit,
    onManage: () -> Unit,
    onConnectors: (() -> Unit)? = null,
    onAllSkills: (() -> Unit)? = null,
    readFile: (String) -> String? = { null },
    /** 1 opens the installed files straight away; 0 leaves them folded. */
    initialTab: Int = 0,
    /** A file to open straight away, so a caller can land on what it points at. */
    initialOpenFile: String? = null,
    /**
     * Drawn as a bottom sheet over the chat, the way the design draws it: the map's own header
     * instead of a top bar, because a sheet's title sits with the content, not above it.
     */
    sheet: Boolean = false
) {
    var showAllSkills by remember { mutableStateOf(false) }
    var filesOpen by remember { mutableStateOf(initialTab == 1) }
    var aboutOpen by remember { mutableStateOf(false) }
    var openFile by remember { mutableStateOf(initialOpenFile) }
    var codeView by remember { mutableStateOf(false) }
    var picked by remember(component?.id, selectedSkillId) { mutableStateOf(selectedSkillId) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            if (!sheet) TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            component?.let {
                                AddOnComponents.componentName(it.name, it.id)
                            } ?: "الإضافة",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (component?.verified == true) {
                            Spacer(Modifier.width(5.dp))
                            Icon(
                                Icons.Outlined.Verified,
                                contentDescription = "موثّقة",
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "رجوع")
                    }
                },
                actions = {
                    TextButton(onClick = onManage) { Text("إدارة") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            if (component != null) {
                val chosen = component.skills.firstOrNull { it.id == picked }
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Button(
                            onClick = { chosen?.let { onSelectSkill(component, it) } },
                            enabled = chosen != null,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Text("استخدم المهارة", style = MaterialTheme.typography.bodyLarge)
                        }
                        Text(
                            "تقدر تغيّرها في أي وقت من زر الإضافة",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
            }
        }
    ) { padding ->
        if (component == null) {
            MissingComponent(onBack = onBack, onManage = onManage, modifier = Modifier.padding(padding))
            return@Scaffold
        }

        val shown = if (showAllSkills) component.skills else component.skills.take(COLLAPSED_SKILLS)
        val toggle = AddOnComponents.skillToggleLabel(shown.size, component.skills.size)

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp, end = 16.dp, top = 10.dp, bottom = 16.dp
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (sheet) {
                item { SheetHeader(AddOnComponents.componentName(component.name, component.id), onBack) }
            }
            item {
                Text(
                    AddOnComponents.arabicSkillCount(component.skills.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                )
            }

            if (component.connectors.isNotEmpty()) {
                item { SectionTitle("الكونكتورز") }
                items(component.connectors, key = { "connector:" + it.name }) { connector ->
                    ConnectorRow(connector.name, connector.host, connector.configured)
                }
                if (onConnectors != null) {
                    item {
                        TextButton(onClick = onConnectors) {
                            Text("إدارة الكونكتورز", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            item {
                Text(
                    "اختار مهارة",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)
                )
            }

            if (component.skills.isEmpty()) {
                item {
                    Text(
                        "الإضافة دي مفيهاش مهارات، فمفيش حاجة تختارها.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(shown, key = { it.id }) { skill ->
                    SkillChoiceRow(
                        skill = skill,
                        selected = skill.id == picked,
                        onSelect = { picked = skill.id }
                    )
                }
                if (toggle != null || onAllSkills != null) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            if (toggle != null) {
                                TextButton(onClick = { showAllSkills = !showAllSkills }) {
                                    Text(toggle, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            if (onAllSkills != null) {
                                TextButton(onClick = onAllSkills) {
                                    Text("كل المهارات كقائمة", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }

            item {
                FilesHeader(
                    count = component.files.size,
                    open = filesOpen,
                    onClick = { filesOpen = !filesOpen }
                )
            }
            if (filesOpen) {
                if (component.files.isEmpty()) {
                    item {
                        Text(
                            "مفيش ملفات متخزنة للإضافة دي على الجهاز، فمفيش حاجة تتعرض.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    items(component.files, key = { "file:" + it.path }) { file ->
                        FileRow(
                            file = file,
                            open = openFile == file.path,
                            onClick = { openFile = if (openFile == file.path) null else file.path }
                        )
                        if (openFile == file.path) {
                            FilePreview(
                                path = file.path,
                                codeView = codeView,
                                onToggleCode = { codeView = !codeView },
                                body = readFile(file.path)
                            )
                        }
                    }
                }
            }

            // The map's sheet ends at the button and the line under it. What the map does not draw
            // is folded rather than deleted: the source, the release, the docs and the status are
            // the only place those facts are visible, and a person who wants them asks for them.
            item { AboutHeader(open = aboutOpen, onClick = { aboutOpen = !aboutOpen }) }
            if (aboutOpen) {
                if (component.description.isNotBlank()) {
                    item {
                        Text(
                            component.description,
                            style = MaterialTheme.typography.bodyMedium
                                .forText(component.description),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                item { MetaRow("المصدر", component.source.ifBlank { "مصدر محلي" }) }
                item {
                    MetaRow(
                        "الإصدار",
                        listOfNotNull(
                            component.version.ifBlank { null },
                            component.commit.take(7).ifBlank { null }
                        ).joinToString(" · ").ifBlank { "مش محدد" }
                    )
                }
                item { MetaRow("التوثيق", if (component.verified) "موثّقة من المصدر" else "مش موثّقة") }
                item { MetaRow("الحالة", component.status) }
            }
        }
    }
}

/**
 * One skill: the star, its name and what it does, and the round mark at the far side.
 *
 * The marked row is the one the button will use, so it is drawn as a card of its own with its
 * description in full. The file its instructions live in is a link, because that is the thing a
 * person opens when they want to know what the skill will actually tell the model.
 */
@Composable
private fun SkillChoiceRow(
    skill: ComponentSkill,
    selected: Boolean,
    onSelect: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                else MaterialTheme.colorScheme.surface,
                RoundedCornerShape(14.dp)
            )
            .then(
                if (selected) Modifier.border(
                    1.dp,
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                    RoundedCornerShape(14.dp)
                ) else Modifier
            )
            .clickable(onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SparkleStar(
            color = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            side = 14.dp
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                AddOnComponents.skillName(skill.name),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val sentence = AddOnComponents.skillDescription(skill.name, skill.description)
            if (sentence.isNotBlank()) {
                Text(
                    sentence,
                    style = MaterialTheme.typography.labelSmall.forText(sentence),
                    color = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (selected) 12 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        SelectionDot(selected = selected)
    }
}

/** The map's sheet header: the add-on's name at the reading edge, the way back beside it. */
@Composable
private fun SheetHeader(name: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            name,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
            Icon(
                Icons.Outlined.ChevronLeft,
                contentDescription = "رجوع",
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/** The row that opens the receipt for the install: what was really written to the phone. */
/**
 * «عن الإضافة», folded. Same shape as the files header, so one gesture opens either section and a
 * person learns it once.
 */
@Composable
private fun AboutHeader(open: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "عن الإضافة",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f)
        )
        Text(
            if (open) "︿" else "﹀",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun FilesHeader(count: Int, open: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.AutoMirrored.Outlined.InsertDriveFile,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "ملفات الإضافة",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f)
        )
        Text(
            AddOnComponents.fileCountLabel(count),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(6.dp))
        Text(
            if (open) "︿" else "﹀",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun FileRow(file: ComponentFile, open: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (open) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.InsertDriveFile,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(8.dp))
            Text(
                file.path,
                style = MaterialTheme.typography.bodySmall.ltr(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (file.size.isNotBlank()) {
                Text(
                    isolate(file.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun FilePreview(path: String, codeView: Boolean, onToggleCode: () -> Unit, body: String?) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp)
    ) {
        Column(Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "/" + path,
                    style = MaterialTheme.typography.labelSmall.ltr(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                TextButton(onClick = onToggleCode, modifier = Modifier.height(30.dp)) {
                    Text(
                        if (codeView) "معاينة" else "الكود",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
            if (body.isNullOrBlank()) {
                Text(
                    "الملف ده مش مقروء كنص، أو محتواه مش على الجهاز.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    body,
                    style = if (codeView) MaterialTheme.typography.labelSmall
                    else MaterialTheme.typography.bodySmall,
                    fontFamily = if (codeView) FontFamily.Monospace else null,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState())
                )
            }
        }
    }
}

@Composable
private fun ConnectorRow(name: String, host: String, configured: Boolean) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.Extension,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyMedium)
                if (host.isNotBlank()) {
                    Text(
                        host,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                if (configured) "مضبوط" else "مش متصل",
                style = MaterialTheme.typography.labelSmall,
                color = if (configured) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 6.dp)
    )
}

@Composable
private fun MetaRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(90.dp)
        )
        Text(value, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun MissingComponent(onBack: () -> Unit, onManage: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Outlined.Close,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Text("الإضافة مش موجودة", style = MaterialTheme.typography.bodyLarge)
        Text(
            "اتشالت أو اتغيّر اسمها. ارجع للإضافات واختار واحدة تانية.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Row {
            TextButton(onClick = onBack) { Text("الإضافات") }
            TextButton(onClick = onManage) { Text("إدارة الإضافات") }
        }
    }
}

/** How many skills the page shows before "show all", the same five Claude shows. */
private const val COLLAPSED_SKILLS = 5
