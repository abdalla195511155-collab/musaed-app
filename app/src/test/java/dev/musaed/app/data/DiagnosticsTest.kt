package dev.musaed.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {

    @Test
    fun `the report never carries a full key`() {
        val key = ApiKey(label = "My key", apiKey = "sk-secret-value-1234", model = "gpt-4o-mini")
        val report = Diagnostics.build(
            appVersion = "1.10.0",
            settings = AppSettings(keys = listOf(key), keyHealth = mapOf(key.id to KeyHealth(status = "ok"))),
            artifacts = emptyList(),
            audit = emptyList(),
            crashReport = null,
            connectors = listOf("files")
        )
        assertFalse(report.contains("sk-secret-value-1234"))
        assertTrue(report.contains("sk-se…1234"))
        assertTrue(report.contains("health=ok"))
        assertTrue(report.contains("last crash: none recorded"))
    }

    @Test
    fun `tool calls and connectors are listed`() {
        val report = Diagnostics.build(
            appVersion = "1.10.0",
            settings = AppSettings(),
            artifacts = listOf(
                Artifact(name = "a.kt", kind = ArtifactKind.CODE, sizeBytes = 12)
            ),
            audit = listOf(
                ToolCallEntry(connector = "files", tool = "search", decision = "allow", durationMs = 40)
            ),
            crashReport = null,
            connectors = listOf("files")
        )
        assertTrue(report.contains("artifacts: 1 files, 12 bytes"))
        assertTrue(report.contains("files/search"))
    }
}
