package dev.musaed.app

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import java.util.zip.ZipInputStream

/** A separate APK and UID. Opens only the content URI Android handed it. */
class TestWorkbookReader : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val label = TextView(this).apply { text = "Reading workbook"; textSize = 22f }
        setContentView(label)
        Thread {
            val verified = runCatching {
                require(packageName != "dev.musaed.app")
                val uri = requireNotNull(intent.data)
                require(uri.scheme == "content")
                require(intent.type == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                val sheets = requireNotNull(contentResolver.openInputStream(uri)).use { bytes ->
                    ZipInputStream(bytes).use { zip ->
                        var count = 0
                        while (true) {
                            val entry = zip.nextEntry ?: break
                            if (entry.name.matches(Regex("xl/worksheets/sheet[1-4]\\.xml"))) count++
                        }
                        count
                    }
                }
                require(sheets == 4)
            }.isSuccess
            runOnUiThread { label.text = if (verified) "Workbook verified: 4 sheets" else "Workbook could not be read" }
        }.start()
    }
}
