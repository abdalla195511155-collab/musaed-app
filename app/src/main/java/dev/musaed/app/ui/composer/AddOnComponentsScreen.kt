package dev.musaed.app.ui.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.composer.AddOnComponent
import dev.musaed.app.data.composer.AddOnComponents
import dev.musaed.app.ui.chat.SparkleStar

/**
 * An add-on the app knows about but has not installed.
 *
 * The app has no published catalogue of its own yet, so this list is empty today and the section
 * says so. It exists as a type so that the day there is one, the section fills without the screen
 * changing shape, and so nobody is tempted to invent entries to match a picture.
 */
data class AvailableAddOn(
    val id: String,
    val name: String,
    val description: String = ""
)

/**
 * The add-ons list on its own route, kept for the deep link and the flow that drives it: the app
 * itself opens the same body as a bottom sheet over the chat, the way the design draws it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddOnComponentsScreen(
    components: List<AddOnComponent>,
    onBack: () -> Unit,
    onOpenComponent: (AddOnComponent) -> Unit,
    onManage: () -> Unit,
    /** The add-on the conversation's chosen skill belongs to, when there is one. */
    selectedId: String? = null,
    /** Add-ons the app knows about but has not installed. Empty until there is a catalogue. */
    available: List<AvailableAddOn> = emptyList(),
    onInstall: (AvailableAddOn) -> Unit = {}
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("الإضافات") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "رجوع")
                    }
                },
                actions = {
                    // Management is where a new add-on is installed from GitHub: the map keeps it
                    // out of the list, so it sits in the bar rather than as another row.
                    TextButton(onClick = onManage) { Text("إدارة") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        AddOnComponentsContent(
            components = components,
            selectedId = selectedId,
            available = available,
            onOpenComponent = onOpenComponent,
            onManage = onManage,
            onInstall = onInstall,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        )
    }
}

/**
 * The list's body: the map's search field, «مثبتة» with what is on the phone, «متاحة» with what
 * could be installed, and the one footer that goes where add-ons are added and managed.
 *
 * A row is tinted only when something really is in use: the highlight is the conversation's own
 * state, not a decoration on the first row of the list.
 */
@Composable
fun AddOnComponentsContent(
    components: List<AddOnComponent>,
    selectedId: String?,
    onOpenComponent: (AddOnComponent) -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
    available: List<AvailableAddOn> = emptyList(),
    onInstall: (AvailableAddOn) -> Unit = {},
    /** The sheet draws the map's own header row; the route draws a top bar instead. */
    sheet: Boolean = false,
    onBack: () -> Unit = {}
) {
    var query by remember { mutableStateOf("") }
    val needle = query.trim()
    fun matches(text: String) = needle.isEmpty() || text.contains(needle, ignoreCase = true)

    /** A component answers to the name it declares and to the name the app shows for it. */
    fun matches(component: AddOnComponent): Boolean =
        matches(component.name) ||
            matches(AddOnComponents.componentName(component.name, component.id))

    val installed = components.filter {
        matches(it) || matches(it.description) ||
            it.skills.any { skill -> matches(skill.name) }
    }
    val offered = available.filter { matches(it.name) || matches(it.description) }

    Column(modifier) {
        if (sheet) SheetTitle(title = "الإضافات", onBack = onBack)

        SearchField(query = query, onQueryChange = { query = it })

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 4.dp)
        ) {
            item { SectionLabel("مثبتة") }

            if (installed.isEmpty()) {
                item {
                    EmptyLine(
                        if (components.isEmpty()) "مفيش إضافة متثبتة. ثبّت واحدة من «إدارة»."
                        else "مفيش إضافة متثبتة بالاسم ده."
                    )
                }
            }
            itemsIndexed(installed, key = { _, component -> component.id }) { index, component ->
                AddOnRow(
                    component = component,
                    selected = component.id == selectedId,
                    onClick = { onOpenComponent(component) }
                )
                if (index < installed.lastIndex) Hairline()
            }

            item { SectionLabel("متاحة") }

            if (offered.isEmpty()) {
                // The app has no catalogue to draw from, so the section says that rather than
                // filling with entries that do not exist.
                item {
                    EmptyLine(
                        "مفيش إضافات معلنة لحد دلوقتي: دليل الإضافات العام لسه مش منشور. " +
                            "تقدر تضيف واحدة انت عارفها من GitHub."
                    )
                }
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onManage)
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Description,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(14.dp))
                        Text(
                            "إضافة من GitHub",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            Icons.Outlined.ChevronLeft,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Hairline()
                }
            } else {
                itemsIndexed(offered, key = { _, entry -> "available:" + entry.id }) { index, entry ->
                    AvailableRow(entry = entry, onInstall = { onInstall(entry) })
                    if (index < offered.lastIndex) Hairline()
                }
            }

            // The footer's words are what it does: it goes where add-ons are added and managed,
            // the same place «إدارة» in the bar goes. A label that lands somewhere else reads as a
            // bug, however defensible the destination.
            item {
                Hairline()
                FooterRow(onClick = onManage)
            }
        }
    }
}

/** The map's sheet header: the title at the reading edge and the way back beside it. */
@Composable
private fun SheetTitle(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 18.dp, top = 4.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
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

/** The map's search field: one pill, the words at the reading edge, the lens at the other. */
@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        androidx.compose.foundation.text.BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                color = MaterialTheme.colorScheme.onSurface
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                if (query.isEmpty()) {
                    Text(
                        "ابحث في الإضافات",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                inner()
            }
        )
        Spacer(Modifier.width(10.dp))
        Icon(
            Icons.Outlined.Search,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** A section's name, muted, at the reading edge, the way the map sets it. */
@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp)
    )
}

@Composable
private fun EmptyLine(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
    )
}

/** The map's hairline between rows, in the theme's own divider tone. */
@Composable
private fun Hairline() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp)
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant)
    )
}

/**
 * One installed add-on: its mark, its name, one short line about it, and the chevron that says it
 * opens. The one the conversation is using is tinted and carries the star, because that is what the
 * star means everywhere else in the app.
 */
@Composable
private fun AddOnRow(
    component: AddOnComponent,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else androidx.compose.ui.graphics.Color.Transparent
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selected) {
            SparkleStar(color = MaterialTheme.colorScheme.primary, side = 18.dp)
        } else {
            Icon(
                Icons.Outlined.Description,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                AddOnComponents.componentName(component.name, component.id),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val line = shortLine(component)
            if (line.isNotBlank()) {
                Text(
                    line,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Icon(
            Icons.Outlined.ChevronLeft,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * The one line under an add-on's name: what the add-on itself says it is, in one line. When it
 * says nothing, the skills it carries are the honest answer instead.
 */
private fun shortLine(component: AddOnComponent): String =
    component.description.ifBlank {
        component.skills.take(3).joinToString("، ") { it.name }
    }

/** One add-on that is not installed: the map's name, and a muted pill that installs it. */
@Composable
private fun AvailableRow(entry: AvailableAddOn, onInstall: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Outlined.Description,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(14.dp))
        Text(
            entry.name,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(onClick = onInstall)
                .padding(horizontal = 18.dp, vertical = 8.dp)
        ) {
            Text(
                "تثبيت",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/** The last row, with the map's word and the outbound arrow it draws. */
@Composable
private fun FooterRow(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.AutoMirrored.Outlined.OpenInNew,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.width(10.dp))
        Text(
            "إضافة أو إدارة الإضافات",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}
