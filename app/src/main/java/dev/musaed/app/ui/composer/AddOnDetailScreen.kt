package dev.musaed.app.ui.composer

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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import dev.musaed.app.ui.forText
import dev.musaed.app.data.composer.AddOnComponent
import dev.musaed.app.data.composer.AddOnComponents
import dev.musaed.app.data.composer.ComponentFile
import dev.musaed.app.data.composer.ComponentSkill

/**
 * One add-on or imported plugin, opened: the same shape as the page Claude shows for a plugin.
 *
 * Overview carries the description, the connectors the component declares and its skills; Files
 * carries every file that was actually installed, and opening one shows what is in it. Nothing is
 * invented: the connectors and the files come from the install record on the device, and a skill
 * with no SKILL.md on disk says so instead of pretending.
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
    /** Which tab opens first: 0 is Overview, 1 is Files. */
    initialTab: Int = 0,
    /** A file to open straight away, so a caller can land on what it points at. */
    initialOpenFile: String? = null
) {
    var tab by remember { mutableStateOf(initialTab) }
    var showAllSkills by remember { mutableStateOf(false) }
    var expandedSkill by remember { mutableStateOf<String?>(null) }
    var openFile by remember { mutableStateOf(initialOpenFile) }
    var codeView by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(component?.name ?: "الإضافة", maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        }
    ) { padding ->
        if (component == null) {
            MissingComponent(onBack = onBack, onManage = onManage, modifier = Modifier.padding(padding))
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            ComponentHeader(component)
            TabRow(selectedTabIndex = tab) {
                Tab(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    text = { Text("نظرة عامة") }
                )
                Tab(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    text = { Text("الملفات · ${component.files.size}") }
                )
            }

            if (tab == 0) {
                Overview(
                    component = component,
                    selectedSkillId = selectedSkillId,
                    showAllSkills = showAllSkills,
                    expandedSkill = expandedSkill,
                    onToggleAll = { showAllSkills = !showAllSkills },
                    onToggleSkill = { id -> expandedSkill = if (expandedSkill == id) null else id },
                    onSelectSkill = { skill -> onSelectSkill(component, skill) },
                    onOpenFile = { path ->
                        openFile = path
                        tab = 1
                    },
                    onConnectors = onConnectors,
                    onAllSkills = onAllSkills
                )
            } else {
                FilesTab(
                    component = component,
                    openFile = openFile,
                    codeView = codeView,
                    onOpenFile = { path -> openFile = if (openFile == path) null else path },
                    onToggleCode = { codeView = !codeView },
                    readFile = readFile
                )
            }
        }
    }
}

@Composable
private fun ComponentHeader(component: AddOnComponent) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            shape = CircleShape,
            modifier = Modifier.size(44.dp)
        ) {
            Icon(
                Icons.Outlined.Extension,
                contentDescription = null,
                modifier = Modifier.padding(11.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(component.name, style = MaterialTheme.typography.titleMedium)
            Text(
                component.source.ifBlank { "مصدر محلي" },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            component.status,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun Overview(
    component: AddOnComponent,
    selectedSkillId: String?,
    showAllSkills: Boolean,
    expandedSkill: String?,
    onToggleAll: () -> Unit,
    onToggleSkill: (String) -> Unit,
    onSelectSkill: (ComponentSkill) -> Unit,
    onOpenFile: (String) -> Unit,
    onConnectors: (() -> Unit)?,
    onAllSkills: (() -> Unit)?
) {
    val shown = if (showAllSkills) component.skills else component.skills.take(COLLAPSED_SKILLS)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 16.dp, end = 16.dp, top = 12.dp, bottom = 20.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (component.description.isNotBlank()) {
            item {
                Text(
                    component.description,
                    style = MaterialTheme.typography.bodyMedium.forText(component.description),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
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

        item { SectionTitle("المهارات") }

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
                SkillAccordion(
                    skill = skill,
                    expanded = expandedSkill == skill.id,
                    selected = skill.id == selectedSkillId,
                    onToggle = { onToggleSkill(skill.id) },
                    onSelect = { onSelectSkill(skill) },
                    onOpenFile = { onOpenFile(skill.entryPath) }
                )
            }
            val toggle = AddOnComponents.skillToggleLabel(shown.size, component.skills.size)
            if (toggle != null || onAllSkills != null) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        if (toggle != null) {
                            TextButton(onClick = onToggleAll) {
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

        item { SectionTitle("عن الإضافة") }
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

@Composable
private fun FilesTab(
    component: AddOnComponent,
    openFile: String?,
    codeView: Boolean,
    onOpenFile: (String) -> Unit,
    onToggleCode: () -> Unit,
    readFile: (String) -> String?
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                buildString {
                    append("الإصدار ")
                    append(component.version.ifBlank { "غير مذكور" })
                    if (component.commit.isNotBlank()) append(" · ").append(component.commit.take(7))
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Text(
                AddOnComponents.fileCountLabel(component.files.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (component.files.isEmpty()) {
            Text(
                "مفيش ملفات متخزنة للإضافة دي على الجهاز، فمفيش حاجة تتعرض.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
            )
            return@Column
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 12.dp, end = 12.dp, top = 2.dp, bottom = 12.dp
            ),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(component.files, key = { "file:" + it.path }) { file ->
                FileRow(
                    file = file,
                    open = openFile == file.path,
                    onClick = { onOpenFile(file.path) }
                )
                if (openFile == file.path) {
                    FilePreview(
                        path = file.path,
                        codeView = codeView,
                        onToggleCode = onToggleCode,
                        body = readFile(file.path)
                    )
                }
            }
        }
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
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (file.size.isNotBlank()) {
                Text(
                    file.size,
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
                    style = MaterialTheme.typography.labelSmall,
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
private fun SkillAccordion(
    skill: ComponentSkill,
    expanded: Boolean,
    selected: Boolean,
    onToggle: () -> Unit,
    onSelect: () -> Unit,
    onOpenFile: () -> Unit
) {
    Surface(
        color = if (expanded) MaterialTheme.colorScheme.surfaceVariant
        else MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            // Only the header toggles: the opened part holds a button of its own, and a tap on it
            // must not be swallowed by the row that opened it.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
            ) {
                Icon(
                    Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    skill.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                if (selected) {
                    Icon(
                        Icons.Outlined.Check,
                        contentDescription = "مختارة للمحادثة",
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    if (expanded) "︿" else "﹀",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (skill.description.isNotBlank()) {
                Text(
                    skill.description,
                    style = MaterialTheme.typography.labelSmall.forText(skill.description),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (expanded) 12 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
            if (expanded) {
                if (skill.entryPath.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 8.dp)
                    ) {
                        Text(
                            "الملف",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            skill.entryPath,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .weight(1f)
                                .clickable(onClick = onOpenFile),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onSelect, modifier = Modifier.height(32.dp)) {
                        Text("استخدمها في المحادثة", style = MaterialTheme.typography.labelSmall)
                    }
                }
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

/** How many skills the overview shows before "show all", the same five Claude shows. */
private const val COLLAPSED_SKILLS = 5
