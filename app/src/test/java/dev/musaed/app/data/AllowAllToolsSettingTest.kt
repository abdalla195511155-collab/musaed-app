package dev.musaed.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The switch that decides whether a tool or skill runs without asking.
 *
 * It defaults to on: the owner of this app asked for the permission prompt to be gone from the
 * chat entirely, and for the choice to live in Settings. A bug here is either a turn that stops to
 * ask a question nobody is looking at, or an action the user expected to run that silently parks.
 */
class AllowAllToolsSettingTest {

    private class MemoryStorage : SettingsStorage {
        val values = mutableMapOf<String, String>()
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

    private class FakeCrypto : SettingsCrypto {
        override fun encrypt(plain: String): String? = "enc:" + plain.reversed()
        override fun decrypt(blob: String): String? =
            if (blob.startsWith("enc:")) blob.removePrefix("enc:").reversed() else null
    }

    @Test
    fun `everything is allowed until the user turns it off, and the choice survives a reload`() {
        val storage = MemoryStorage()
        val settings = SettingsStore(storage, FakeCrypto())
        assertTrue(
            "a fresh install runs tools and skills without asking",
            settings.settings.value.allowAllTools
        )

        settings.setAllowAllTools(false)
        assertFalse("turning it off has to take effect now", settings.settings.value.allowAllTools)

        val reloaded = SettingsStore(storage, FakeCrypto())
        assertFalse("and it has to survive a restart", reloaded.settings.value.allowAllTools)

        reloaded.setAllowAllTools(true)
        assertTrue("and turning it back on works the same way", reloaded.settings.value.allowAllTools)
    }
}
