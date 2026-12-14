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
        // A failed call is the one thing a report has to explain, and the row above says only that
        // it failed. The arguments and the tool's own answer are what turn "it failed" into a
        // cause, and they are already on the phone: the audit store keeps both. A run that failed
        // at 21:40 on 2026-12-13 could not be diagnosed from the app at all for want of these two
        // lines.
        val failed = audit.filter { it.isError }.takeLast(3)
        if (failed.isNotEmpty()) {
            appendLine()
            appendLine("failed calls, with what they were asked and what they answered:")
            failed.forEach { entry ->
                appendLine("  - ${entry.connector}/${entry.tool} · ${entry.durationMs}ms")
                appendLine("    arguments: " + oneLine(entry.argumentsJson).take(400))
                appendLine("    answer: " + oneLine(entry.result).take(600))
            }
        }
        appendLine()
        if (crashReport.isNullOrBlank()) {
            appendLine("last crash: none recorded")
        } else {
            appendLine("last crash:")
            appendLine(crashReport.take(3000))
        }
    }

    /** One line, so a tool's answer cannot turn one report entry into forty. */
    private fun oneLine(text: String): String =
        text.replace(Regex("\\s+"), " ").trim()
}
