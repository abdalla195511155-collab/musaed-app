package dev.musaed.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.musaed.app.ui.theme.MusaedTheme
import java.io.File

/**
 * Shown instead of the system crash dialog: a sentence he can read, the detail he can copy to
 * send on, and a way back into the app. The report is also written to a file on the device.
 */
class CrashActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val detail = intent.getStringExtra(EXTRA_DETAIL)
            ?.takeIf { it.isNotBlank() }
            ?: runCatching { reportFile(this).readText() }.getOrDefault("")
        setContent {
            MusaedTheme {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    CrashScreen(
                        detail = detail,
                        onCopy = { copy(detail) },
                        onRestart = {
                            val intent = packageManager.getLaunchIntentForPackage(packageName)
                            if (intent != null) startActivity(intent)
                            finish()
                        }
                    )
                }
            }
        }
    }

    private fun copy(text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("musaed-crash", text))
    }

    companion object {
        const val EXTRA_DETAIL = "detail"

        fun reportFile(context: Context): File = File(context.filesDir, "last-crash.txt")
    }
}

@Composable
private fun CrashScreen(detail: String, onCopy: () -> Unit, onRestart: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("حصل خطأ ومقفلناش عشان نعرف السبب", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "التفاصيل تحت. انسخها وابعتها، ومفيش أي حاجة منها بتطلع من الجهاز لوحدها.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(14.dp))
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = detail.take(6000),
                // A crash report is machine text: keep it left to right and left aligned, or the
                // bidi algorithm reorders the stack trace and makes it useless to read.
                style = dev.musaed.app.ui.ltrStyle(MaterialTheme.typography.bodySmall),
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(12.dp)
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onRestart) { Text("افتح التطبيق تاني") }
            OutlinedButton(onClick = onCopy) { Text("انسخ التفاصيل") }
        }
    }
}
