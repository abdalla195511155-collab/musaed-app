package dev.musaed.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Debug-only: the two ways an instrumented test can put the app in a state without walking to it.
 *
 * This file exists only in the debug source set. The release build compiles the stub in
 * src/release, where both answers are always empty, so a released APK has no way to be started
 * past onboarding, straight into settings, or with a file already attached.
 */
object TestEntryPoint {

    const val EXTRA_START_ROUTE = "dev.musaed.app.START_ROUTE"

    fun startRoute(intent: Intent?): String? =
        intent?.getStringExtra(EXTRA_START_ROUTE)?.takeIf { it.isNotBlank() }

    /**
     * Files a test has staged in the app's own artifacts folder, waiting to be attached.
     *
     * A flow rather than a one-shot: the test may stage a file long after the chat screen has
     * composed, and a value read once at start-up would miss it.
     */
    private val seeded = MutableStateFlow<List<String>>(emptyList())
    val seededAttachments: StateFlow<List<String>> = seeded.asStateFlow()

    fun seedAttachments(paths: List<String>) {
        seeded.value = paths
    }

    /**
     * The staged files as uris, in the shape a picked document arrives in, and the queue is
     * emptied: a test that seeds twice attaches twice, and nothing is attached twice by accident.
     */
    fun takeSeeded(context: Context): List<Uri> {
        val paths = seeded.value
        seeded.value = emptyList()
        return paths.mapNotNull { path ->
            runCatching {
                androidx.core.content.FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.artifacts",
                    java.io.File(path)
                )
            }.getOrNull()
        }
    }
}
