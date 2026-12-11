package dev.musaed.app.ui.explore

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Explore. There is no public directory yet, and inventing one would mean listing repos that
 * may not exist, so this screen says exactly what it can do today: install from a repo you know,
 * add a connector by URL, or browse any public repo read-only.
 */
@Composable
fun ExploreScreen(
    onBack: () -> Unit,
    onInstallFromGitHub: () -> Unit,
    onAddConnector: () -> Unit,
    onBrowseGitHub: () -> Unit
) {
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
            Text("استكشف (بيتا)", style = MaterialTheme.typography.titleLarge)
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text(
                    "دليل الإضافات العام لسه مش منشور. لحد ما يبقى فيه دليل، تقدر تضيف حاجة " +
                        "انت عارفها: إضافة من ريبو GitHub، أو كونكتور MCP برابطه. " +
                        "التطبيق بيقرا ملفات الإضافة بس ومش بينفّذ كود من عند حد، " +
                        "وكل أداة كتابة بتوقف على موافقتك.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            item {
                ActionCard(
                    title = "ضيف إضافة من GitHub",
                    body = "الصق owner/repo. بتشوف معاينة قبل التثبيت: الاسم والنوع والإصدار " +
                        "والـ commit والمهارات اللي جواها.",
                    onClick = onInstallFromGitHub
                )
            }
            item {
                ActionCard(
                    title = "ضيف كونكتور MCP",
                    body = "رابط السيرفر وتوكن اختياري، واختبار اتصال قبل الحفظ، وصلاحيات لكل أداة.",
                    onClick = onAddConnector
                )
            }
            item {
                ActionCard(
                    title = "اتفرج على ريبو GitHub",
                    body = "استعرض أي ريبو عام واقرا ملفاته قبل ما تثبته، من غير ما تكتب حاجة.",
                    onClick = onBrowseGitHub
                )
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun ActionCard(title: String, body: String, onClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                body,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
