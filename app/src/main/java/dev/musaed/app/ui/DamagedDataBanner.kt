package dev.musaed.app.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.DamageReport
import dev.musaed.app.data.FileExport

/**
 * What the user is told when a store on disk could not be read.
 *
 * The old behaviour was silence: a damaged index loaded as an empty list, so the screen looked
 * exactly like a fresh install and the user's chats or projects seemed to have been deleted. This
 * banner says which data it was, that a copy of the damaged file was kept, and gives one button
 * that puts that copy somewhere the user can keep it. Nothing here overwrites or deletes the
 * damaged bytes; "تم" only closes the banner.
 */
@Composable
fun DamagedDataBanner(
    report: DamageReport?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (report == null) return
    val context = LocalContext.current
    var note by remember(report) { mutableStateOf<String?>(null) }

    val saver = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val target = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && target != null) {
            note = FileExport.write(context, target, report.kept ?: report.file)
                ?: "اتحفظت نسخة من الملف التالف."
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                text = "بيانات ${report.what} على الجهاز مش مقروءة",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (report.kept != null) {
                    "الملف اللي فيه البيانات اتلف، فبدأت بقائمة فاضية. حفظت نسخة منه باسم " +
                        "«${report.name}» ومفيش حاجة اتمسحت. لو عندك نسخة احتياطية تقدر ترجعها."
                } else {
                    "الملف اللي فيه البيانات اتلف ومقدرتش أحفظ منه نسخة، فبدأت بقائمة فاضية. " +
                        "مفيش حاجة اتمسحت من الجهاز."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            note?.let { text ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (report.kept != null) {
                    TextButton(onClick = {
                        saver.launch(
                            Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = "application/json"
                                putExtra(
                                    Intent.EXTRA_TITLE,
                                    FileExport.suggestName(report.name, "application/json")
                                )
                            }
                        )
                    }) { Text("احفظ نسخة من الملف التالف") }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("تم") }
            }
        }
    }
}
