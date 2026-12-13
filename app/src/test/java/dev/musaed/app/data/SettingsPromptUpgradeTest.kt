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

    /**
     * A custom prompt keeps its own words, and gains the sentences the tools need.
     *
     * It used to be kept exactly, and that is no longer the contract: a prompt written before
     * write_rows existed cannot mention it, and the person who wrote it is not going to be asked
     * to edit their own prompt for a tool they have never seen. The app appends its own sentences
     * once, after the user's words, which stay first and stay whole.
     */
    @Test
    fun `a custom prompt keeps its own words and gains the sentences the tools need`() {
        val custom = "ردود قصيرة بالعربي"
        val saved = """{"systemPrompt":${quote(custom)}}"""

        val prompt = storeWith(saved).settings.value.systemPrompt

        assertTrue("the user's own words come first and stay whole", prompt.startsWith(custom))
        assertTrue("and the write-rows sentence is added after them", prompt.contains(WRITE_ROWS_SENTENCE))
        assertTrue("and so is the rule for a failed call", prompt.contains(FALLBACK_SENTENCE))
        assertEquals("appending is idempotent", prompt, repairSystemPrompt(prompt))
    }

    @Test
    fun `a fresh install stores no prompt, so it follows the build`() {
        assertTrue(AppSettings().systemPrompt.isBlank())
    }

    private fun quote(text: String): String =
        "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
