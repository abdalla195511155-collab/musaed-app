package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An upgrade has to reach the phone that already saved the old system prompt.
 *
 * AppSettings wrote its default prompt into the encrypted blob on every save, and the chat only
 * falls back to the shipped default when the stored prompt is blank. So an installation kept the
 * wording of the build it first saved under: a fixed instruction never arrived, and the model kept
 * following the old one. These tests hold the two halves of the fix: a stored prompt is repaired on
 * read, and a fresh install stores nothing so it follows whatever the build ships.
 */
class SettingsPromptUpgradeTest {

    private class FakeStorage : SettingsStorage {
        val values = LinkedHashMap<String, String>()

        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String): Boolean {
            values[key] = value
            return true
        }

        override fun remove(key: String): Boolean {
            values.remove(key)
            return true
        }

        override fun contains(key: String): Boolean = values.containsKey(key)
    }

    /** Reversible stand-in for the Keystore, so the store can be exercised on the JVM. */
    private object PlainCrypto : SettingsCrypto {
        override fun encrypt(plain: String): String = "enc:$plain"
        override fun decrypt(blob: String): String? = blob.removePrefix("enc:").takeIf { it != blob }
    }

    // The store keeps these private, so the fake uses the same strings it writes.
    private val encryptedKey = "settings_enc_v1"

    private fun storeWith(blob: String): SettingsStore {
        val storage = FakeStorage()
        storage.values[encryptedKey] = "enc:$blob"
        return SettingsStore(storage, PlainCrypto)
    }

    @Test
    fun `an installation that saved the old prompt is repaired when settings are read`() {
        val oldPrompt = "You are Musaed. Be concise. $LEGACY_BLOCKS_SENTENCE Be brief."
        val saved = """{"systemPrompt":${quote(oldPrompt)},"githubToken":""}"""

        val settings = storeWith(saved).settings.value.systemPrompt

        assertFalse(
            "the old instruction must not survive the upgrade",
            settings.contains("write_file with format xlsx turns those blocks")
        )
        assertTrue(settings.contains(CURRENT_TOOL_SENTENCE))
        assertTrue("the user's own words stay", settings.startsWith("You are Musaed. Be concise."))
    }

    @Test
    fun `a custom prompt keeps its own words and gains the voice rule`() {
        val custom = "ردود قصيرة بالعربي"
        val saved = """{"systemPrompt":${quote(custom)}}"""

        val stored = storeWith(saved).settings.value.systemPrompt

        assertTrue("nothing the user wrote is lost: $stored", stored.startsWith(custom))
        assertTrue("the voice rule is added, since it has no earlier wording", stored.contains(VOICE_MARKER))
    }

    @Test
    fun `a fresh install stores no prompt, so it follows the build`() {
        assertTrue(AppSettings().systemPrompt.isBlank())
    }

    private fun quote(text: String): String =
        "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
