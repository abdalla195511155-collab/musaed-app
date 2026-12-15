package dev.musaed.app.data

import android.os.Build

/**
 * A plain-text report the user can copy and send. It deliberately leaves out API keys, tokens
 * and message content: masked key tails and counts only.
 */
object Diagnostics {

    fun build(
        appVersion: String,
        settings: AppSettings,
        artifacts: List<Artifact>,
        audit: List<ToolCallEntry>,
        crashReport: String?,
        connectors: List<String>
    ): String = buildString {
        appendLine("Musaed diagnostics")
        appendLine("app: $appVersion")
        appendLine("android: ${Build.VERSION.SDK_INT} (${Build.VERSION.RELEASE})")
        appendLine("device: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("theme: ${settings.themeMode}")
        appendLine("onboarding done: ${settings.onboardingDone}")
        appendLine()
        appendLine("timings (seconds since the app started):")
        val timings = Timings.report()
        if (timings.isBlank()) appendLine("  none") else appendLine(timings)
        appendLine()
        appendLine("keys (${settings.keys.size}):")
        if (settings.keys.isEmpty()) appendLine("  none")
        settings.keys.forEach { key ->
            val health = settings.keyHealth[key.id]
            appendLine(
                "  - ${key.label} · ${key.provider.name} · ${key.model} · " +
                    "${key.maskedKey} · enabled=${key.enabled} · " +
                    "health=${health?.status ?: "unknown"}" +
                    (health?.note?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "")
            )
        }
        appendLine()
        appendLine("connectors (${connectors.size}):")
        if (connectors.isEmpty()) appendLine("  none")
        connectors.forEach { appendLine("  - $it") }
        appendLine("tool policies: ${settings.toolPolicies.size}")
        appendLine()
        appendLine("artifacts: ${artifacts.size} files, ${artifacts.sumOf { it.sizeBytes }} bytes")
        appendLine("tool calls recorded: ${audit.size}")
        audit.take(10).forEach { entry ->
            appendLine("  - ${entry.connector}/${entry.tool} · ${entry.decision} · " +
                "error=${entry.isError} · ${entry.durationMs}ms")
        }
        appendLine()
        if (crashReport.isNullOrBlank()) {
            appendLine("last crash: none recorded")
        } else {
            appendLine("last crash:")
            appendLine(crashReport.take(3000))
        }
    }
}
