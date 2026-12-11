package dev.musaed.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.SettingsCrypto
import dev.musaed.app.data.SettingsStorage
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.ui.settings.SettingsScreen
import dev.musaed.app.ui.settings.SettingsViewModel
import dev.musaed.app.ui.theme.MusaedTheme
import org.junit.Rule
import org.junit.Test

/**
 * The two storage failures the user must be told about, drawn on a real device: a save the
 * device refuses to encrypt, and a stored blob that will not open.
 */
class StorageErrorTest {

    @get:Rule
    val compose = createComposeRule()

    private class MemoryStorage : SettingsStorage {
        val values = mutableMapOf<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String): Boolean { values[key] = value; return true }
        override fun remove(key: String): Boolean { values.remove(key); return true }
        override fun contains(key: String): Boolean = values.containsKey(key)
    }

    private class FailingCrypto(
        var canEncrypt: Boolean = true,
        var canDecrypt: Boolean = true
    ) : SettingsCrypto {
        override fun encrypt(plain: String): String? = if (canEncrypt) "enc:" + plain.reversed() else null
        override fun decrypt(blob: String): String? =
            if (canDecrypt && blob.startsWith("enc:")) blob.removePrefix("enc:").reversed() else null
    }

    private fun show(store: SettingsStore) {
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                SettingsScreen(SettingsViewModel(store), onBack = {}, onOpenConnectors = {})
            }
        }
        compose.waitForIdle()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("مشكلة في تخزين الإعدادات").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun aRefusedSaveIsShownInArabic() {
        val crypto = FailingCrypto()
        val store = SettingsStore(MemoryStorage(), crypto)
        store.upsertKey(ApiKey(label = "قديم", apiKey = "sk-old"))
        crypto.canEncrypt = false
        store.upsertKey(ApiKey(label = "جديد", apiKey = "sk-new"))

        show(store)

        compose.onNodeWithText("قديم", substring = true).assertExists()
        compose.onNodeWithText("مش قادر أخزّن", substring = true).assertExists()
    }

    @Test
    fun anUnreadableBlobIsShownInArabic() {
        val storage = MemoryStorage()
        SettingsStore(storage, FailingCrypto()).upsertKey(ApiKey(label = "قديم", apiKey = "sk-old"))
        val store = SettingsStore(storage, FailingCrypto(canDecrypt = false))

        show(store)

        compose.onNodeWithText("مش بتتفتح", substring = true).assertExists()
    }
}
