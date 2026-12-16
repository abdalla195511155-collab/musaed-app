package dev.musaed.app.ui.files

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.search.FileIndex
import dev.musaed.app.data.search.FileWorkspace

/**
 * The search box over everything in the Files screen, and what it answers with.
 *
 * The empty answer is the part that matters. "No results" on its own is a lie when the reason is
 * that the picture has no text in it, or that the file is still being read: the user goes looking
 * for a file they know they have. Every answer here says what was searched and what could not be,
 * including while the reading is still going on.
 */
@Composable
internal fun FileSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    enabled: Boolean = true
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        enabled = enabled,
        label = { Text("ابحث في ملفاتك") },
        placeholder = { Text("كلمة من جوه الملف، أو اسمه") },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = onClear) {
                    Icon(Icons.Filled.Close, contentDescription = "امسح البحث")
                }
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
    )
}

/**
 * One line about the index itself: what is being read, and what can never be searched.
 *
 * Shown only when it says something the user does not already know. It is what answers "why is
 * this file missing from the search?" before the question is asked, and it costs a line of the
 * list when it has nothing to add, so it keeps quiet then.
 */
@Composable
internal fun IndexStatusLine(status: FileWorkspace.Status?) {
    val line = indexStatusText(status) ?: return
    Text(
        text = line,
        style = MaterialTheme.typography.labelSmall,
        color = if (status?.broken == true) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
    )
}

/** The sentence for the index, or null when there is nothing worth saying. */
internal fun indexStatusText(status: FileWorkspace.Status?): String? {
    if (status == null) return null
    if (status.broken) {
        return "البحث مش شغال دلوقتي: فهرس البحث مش قادر يتفتح. ملفاتك زي ما هي، " +
            "والمشكلة في الفهرس بس."
    }
    val parts = ArrayList<String>()
    when {
        status.working.isNotBlank() -> parts.add("بقرا «${status.working}» دلوقتي، وفاضل ${status.waiting} ملف.")
        status.waiting > 0 -> parts.add("فاضل ${status.waiting} ملف لسه بتقرا، فالبحث فيهم مش جاهز.")
    }
    if (status.noText > 0) parts.add("${status.noText} ملف مفيش فيهم نص يتقرا.")
    if (status.failed > 0) parts.add("${status.failed} ملف مقدرتش أقراه.")
    // «البحث شغال في N ملف» is not said here: it is true all day and takes a line off the list
    // that the user came for. The line appears while something is being read, and when something
    // could not be read, because those are the two things a person needs to know.
    return if (parts.isEmpty()) null else parts.joinToString(" ")
}

/**
 * What the background reader has done with one file, in the user's words. Null when there is
 * nothing worth saying beyond the row's own "جاهز".
 */
internal fun fileStateLine(state: String?): String? = when {
    state == null -> null
    state == FileWorkspace.STATE_READING -> "بيتقرا دلوقتي…"
    state == FileWorkspace.STATE_WAITING -> "مستني يتقرا"
    state == FileWorkspace.STATE_INDEXED -> "نصه جاهز في البحث"
    state == FileWorkspace.STATE_NO_TEXT -> "اتقرا، بس مفيش نص جواه يتقرا"
    state.startsWith(FileWorkspace.STATE_FAILED_PREFIX) ->
        "مقدرتش أقراه: " + state.removePrefix(FileWorkspace.STATE_FAILED_PREFIX)
    else -> null
}

/** The line above the results: what was searched, and how many files hold it. */
@Composable
internal fun SearchResultsHeader(query: String, count: Int) {
    Text(
        text = "نتايج «${query.trim()}» · $count",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp)
    )
}

/** One result: the file, where it came from, and the words around the match. */
@Composable
internal fun SearchResultRow(hit: FileIndex.Hit, onClick: () -> Unit) {
    val origin = if (hit.source == FileIndex.SOURCE_ARTIFACT) "مخرج المساعد" else "ملفك"
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    hit.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = origin,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val line = hit.snippet.ifBlank { hit.reason }
                if (line.isNotBlank()) {
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** The answer when nothing matched, with the reason nothing could have. */
@Composable
internal fun SearchEmpty(query: String, status: FileWorkspace.Status?) {
    val searched = status?.indexed ?: 0
    val noText = status?.noText ?: 0
    val waiting = status?.waiting ?: 0
    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text(
            "مفيش نتايج عن «${query.trim()}».",
            style = MaterialTheme.typography.bodyMedium
        )
        val detail = buildString {
            if (status?.broken == true) {
                append("البحث مش شغال أصلاً: الفهرس مش قادر يتفتح. ")
            } else {
                append("دورت في $searched ملف. ")
            }
            if (noText > 0) {
                append("$noText ملف مفيش فيهم نص يتقرا (صور أو أنواع مش مقروءة)، فمش هيظهروا في البحث. ")
            }
            if (waiting > 0) {
                append("فاضل $waiting ملف لسه بتقرا، فجرب تاني بعد شوية. ")
            }
        }.trim()
        if (detail.isNotBlank()) {
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
