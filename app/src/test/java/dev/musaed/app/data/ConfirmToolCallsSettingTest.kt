package dev.musaed.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The switch that decides whether a tool call waits for the user.
 *
 * It defaults to on, and it is what `ChatRepository` reads before it parks on the approval gate,
 * so a bug here is a tool running without being asked or a turn stalling on a gate that nobody
 * will ever see. The function had no test at all, which is why it is kept rather than deleted:
 * nothing called it from the app, and nothing proved what it does either.
 */
class ConfirmToolCallsSettingTest {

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
    fun `asking is on until the user turns it off, and the choice survives a reload`() {
        val storage = MemoryStorage()
        val settings = SettingsStore(storage, FakeCrypto())
        assertTrue("a fresh install asks before running a tool", settings.settings.value.confirmToolCalls)

        settings.setConfirmToolCalls(false)
        assertFalse("turning it off has to take effect now", settings.settings.value.confirmToolCalls)

        val reloaded = SettingsStore(storage, FakeCrypto())
        assertFalse("and it has to survive a restart", reloaded.settings.value.confirmToolCalls)

        reloaded.setConfirmToolCalls(true)
        assertTrue("and turning it back on works the same way", reloaded.settings.value.confirmToolCalls)
    }
}
