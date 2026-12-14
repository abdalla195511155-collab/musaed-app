package dev.musaed.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChangeHistory
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.Artifact
import dev.musaed.app.ui.SelectionDot
import java.util.Locale

/** One app on this phone that says it can open a file. */
data class Viewer(val packageName: String, val label: String)

/**
 * The four apps the design draws, matched by package name so their marks are the right ones.
 *
 * Matching by package and not by label is the point: an app's name is whatever its publisher
 * translated it to, and a row is only allowed to wear a brand's mark when it really is that app.
 */
enum class Brand(
    val packageName: String,
    val label: String,
    /** The colour of the tile in the design. */
    val color: Long
) {
    EXCEL("com.microsoft.office.excel", "Microsoft Excel", 0xFF4FA279),
    SHEETS("com.google.android.apps.docs.editors.sheets", "Google Sheets", 0xFF4FA279),
    WPS("cn.wps.moffice_eng", "WPS Office", 0xFF6B2A2A),
    DRIVE("com.google.android.apps.docs", "Drive", 0xFF2A3F6B);

    companion object {
        fun of(packageName: String): Brand? = values().firstOrNull { it.packageName == packageName }
    }
}

/**
 * What the sheet shows and in what order.
 *
 * Pure, so the order can be tested without a phone: the design's four first, in the design's order,
 * then everything else by name. Nothing is invented - the list is whatever the device answered -
 * and the first row is the one the sheet badges «الأفضل».
 */
object OpenWith {

    fun rank(viewers: List<Viewer>): List<Viewer> {
        val known = Brand.values().map { it.packageName }
        return viewers.sortedWith(
            compareBy(
                { viewer ->
                    val at = known.indexOf(viewer.packageName)
                    if (at < 0) known.size else at
                },
                { it.label.lowercase(Locale.ROOT) }
            )
        )
    }

    /** The name to draw: the brand's own when the package is one of the four, else the app's. */
    fun labelOf(viewer: Viewer): String = Brand.of(viewer.packageName)?.label ?: viewer.label

    /** The package the sheet marks «الأفضل», or null when the phone has nothing that can open it. */
    fun best(viewers: List<Viewer>): String? = rank(viewers).firstOrNull()?.packageName

    /** `<name> · <FORMAT>`, the line under the sheet's title. */
    fun subtitle(artifact: Artifact): String {
        val format = artifact.name.substringAfterLast('.', "").uppercase(Locale.ROOT)
        return if (format.isBlank()) artifact.name else "${artifact.name} · $format"
    }
}

/**
 * The sheet that asks which app opens this file.
 *
 * It lists what the phone really has. On a phone with only one of the four the sheet shows one row,
 * which is honest and is what the person can actually tap; a fixed list of four would be a picture
 * of a phone that is not this one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenWithSheet(
    artifact: Artifact,
    viewers: List<Viewer>,
    onOpenWith: (Viewer) -> Unit,
    onOtherApp: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        OpenWithContent(
            artifact = artifact,
            viewers = viewers,
            onOpenWith = onOpenWith,
            onOtherApp = onOtherApp
        )
    }
}

/**
 * The sheet's body on its own, so a JVM render test can photograph it: a ModalBottomSheet lives in
 * its own window and never shows up in a capture of the activity's decor view.
 */
@Composable
internal fun OpenWithContent(
    artifact: Artifact,
    viewers: List<Viewer>,
    onOpenWith: (Viewer) -> Unit,
    onOtherApp: () -> Unit
) {
    val ranked = OpenWith.rank(viewers)
    val best = OpenWith.best(viewers)

    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
        Column(Modifier.padding(start = 6.dp, bottom = 10.dp)) {
            Text(
                "فتح باستخدام",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                OpenWith.subtitle(artifact),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (ranked.isEmpty()) {
            Text(
                "مفيش تطبيق على الجهاز قال إنه بيفتح النوع ده. جرّب تطبيق تاني من تحت.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp)
            )
        }

        ranked.forEach { viewer ->
            OpenWithRow(
                viewer = viewer,
                best = viewer.packageName == best,
                onClick = { onOpenWith(viewer) }
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOtherApp)
                .padding(horizontal = 6.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.OpenInNew,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(10.dp))
            Text(
                "فتح باستخدام تطبيق آخر",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
        }

        Text(
            "صلاحية قراءة مؤقتة للملف — بيتقفل بعد الفتح",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
        )
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun OpenWithRow(viewer: Viewer, best: Boolean, onClick: () -> Unit) {
    val brand = Brand.of(viewer.packageName)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start
    ) {
        BrandTile(brand = brand, label = OpenWith.labelOf(viewer))
        Spacer(Modifier.width(12.dp))
        Text(
            OpenWith.labelOf(viewer),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (best) {
            Surface(
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(
                    "الأفضل",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
        }
        // The ring the design draws on every row. Tapping the row is what opens the file; the ring
        // is the row's own mark, not a choice that waits for a second confirmation.
        SelectionDot(selected = false)
    }
}

/** The app's tile: the brand's own colour and mark when the package is one of the four. */
@Composable
private fun BrandTile(brand: Brand?, label: String) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .background(
                brand?.let { Color(it.color) } ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                RoundedCornerShape(10.dp)
            )
    ) {
        when (brand) {
            Brand.EXCEL -> Text(
                "X",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )

            Brand.WPS -> Text(
                "W",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )

            Brand.SHEETS -> Icon(
                Icons.Outlined.GridOn,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = Color.White
            )

            Brand.DRIVE -> Icon(
                Icons.Outlined.ChangeHistory,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = Color(0xFFFFC64B)
            )

            null -> Text(
                label.take(1).uppercase(Locale.ROOT),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
