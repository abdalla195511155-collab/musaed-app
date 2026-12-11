package dev.musaed.app.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSerializationTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun roundTrip(settings: AppSettings): AppSettings =
        json.decodeFromString(AppSettings.serializer(), json.encodeToString(AppSettings.serializer(), settings))

    @Test
    fun `keys and provider survive a round trip`() {
        val original = AppSettings(
            keys = listOf(
                ApiKey(label = "OpenRouter", baseUrl = "https://openrouter.ai/api/v1", apiKey = "sk-or-1", model = "openai/gpt-4o-mini"),
                ApiKey(label = "Claude", baseUrl = "https://api.anthropic.com", apiKey = "sk-ant-1", model = "claude-sonnet-4-5", provider = Provider.ANTHROPIC)
            ),
            activeKeyId = "second",
            githubToken = "ghp_x",
            mcpServers = listOf(McpServer(name = "notes", url = "https://mcp.example.com"))
        )
        val restored = roundTrip(original)
        assertEquals(2, restored.keys.size)
        assertEquals(Provider.ANTHROPIC, restored.keys[1].provider)
        assertEquals(Provider.OPENAI, restored.keys[0].provider)
        assertEquals("second", restored.activeKeyId)
        assertEquals("ghp_x", restored.githubToken)
        assertEquals(1, restored.mcpServers.size)
    }

    @Test
    fun `enabled keys skip blank and disabled entries`() {
        val settings = AppSettings(
            keys = listOf(
                ApiKey(label = "a", apiKey = "k1"),
                ApiKey(label = "b", apiKey = ""),
                ApiKey(label = "c", apiKey = "k3", enabled = false)
            )
        )
        assertEquals(listOf("a"), settings.enabledKeys.map { it.label })
    }

    @Test
    fun `old settings without new fields still load`() {
        val legacy = """{"keys":[{"label":"old","baseUrl":"https://api.openai.com/v1","apiKey":"sk-old","model":"gpt-4o-mini"}],"systemPrompt":"hi"}"""
        val restored = json.decodeFromString(AppSettings.serializer(), legacy)
        assertEquals(1, restored.keys.size)
        assertEquals(Provider.OPENAI, restored.keys[0].provider)
        assertTrue(restored.autoFailover)
        assertEquals("hi", restored.systemPrompt)
    }

    @Test
    fun `api key masks the secret`() {
        val key = ApiKey(apiKey = "sk-or-v1-abcdef123456")
        assertTrue(key.maskedKey.startsWith("sk-or"))
        assertTrue(key.maskedKey.endsWith("3456"))
        assertTrue(!key.maskedKey.contains("abcdef"))
    }
}
