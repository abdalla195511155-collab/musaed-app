package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Keystore failure paths, which a phone can hit after a restore or a key reset.
 * The rule under test: never write keys in clear text, never lose a key that is already saved.
 */
class SettingsStoreTest {

    private class MemoryStorage : SettingsStorage {
        val values = mutableMapOf<String, String>()
        var failWrites = false

        override fun getString(key: String): String? = values[key]

        override fun putString(key: String, value: String): Boolean {
            if (failWrites) return false
            values[key] = value
            return true
        }

        override fun remove(key: String): Boolean {
            values.remove(key)
            return true
        }

        override fun contains(key: String): Boolean = values.containsKey(key)
    }

    /** Base64-ish stand-in so the stored blob never contains the plaintext. */
    private class FakeCrypto(var canEncrypt: Boolean = true, var canDecrypt: Boolean = true) : SettingsCrypto {
        override fun encrypt(plain: String): String? =
            if (canEncrypt) "enc:" + plain.reversed() else null

        override fun decrypt(blob: String): String? =
            if (canDecrypt && blob.startsWith("enc:")) blob.removePrefix("enc:").reversed() else null
    }

    private val key = ApiKey(id = "k1", label = "OpenAI", apiKey = "sk-secret-value")

    @Test
    fun aWorkingDeviceEncryptsAndNeverWritesPlaintext() {
        val storage = MemoryStorage()
        val store = SettingsStore(storage, FakeCrypto())

        store.upsertKey(key)

        val stored = storage.values.values.joinToString(" ")
        assertFalse("plaintext key must never reach storage", stored.contains("sk-secret-value"))
        assertNull(store.storageError.value)
        assertEquals(listOf("k1"), store.settings.value.keys.map { it.id })
    }

    @Test
    fun whenEncryptionFailsNothingIsPersistedAndTheChangeIsRefused() {
        val storage = MemoryStorage()
        val crypto = FakeCrypto()
        val store = SettingsStore(storage, crypto)
        store.upsertKey(ApiKey(id = "keep", label = "old", apiKey = "sk-old"))

        crypto.canEncrypt = false
        store.upsertKey(key)

        // Fail closed: the new key is not in memory, the old one still is, and nothing is on disk.
        assertEquals(listOf("keep"), store.settings.value.keys.map { it.id })
        assertNotNull(store.storageError.value)
        val stored = storage.values.values.joinToString(" ")
        assertFalse(stored.contains("sk-secret-value"))
        assertFalse(stored.contains("sk-old"))
    }

    @Test
    fun aKeySavedEarlierSurvivesALaterFailedSave() {
        val storage = MemoryStorage()
        val crypto = FakeCrypto()
        val store = SettingsStore(storage, crypto)
        store.upsertKey(ApiKey(id = "keep", label = "old", apiKey = "sk-old"))

        val before = store.settings.value.themeMode
        crypto.canEncrypt = false
        store.setThemeMode("dark")

        // The refused change is not applied in memory either.
        assertEquals(before, store.settings.value.themeMode)
        assertNotNull(store.storageError.value)

        // A fresh store over the same storage still finds the earlier key.
        val reopened = SettingsStore(storage, FakeCrypto())
        assertEquals(listOf("keep"), reopened.settings.value.keys.map { it.id })
    }

    @Test
    fun aBlobThatWillNotOpenIsReportedAndLeftAlone() {
        val storage = MemoryStorage()
        SettingsStore(storage, FakeCrypto()).upsertKey(key)
        val blob = storage.values["settings_enc_v1"]
        assertNotNull(blob)

        val crypto = FakeCrypto(canDecrypt = false)
        val store = SettingsStore(storage, crypto)

        assertTrue(store.settings.value.keys.isEmpty())
        assertNotNull(store.storageError.value)
        assertEquals("the blob must not be touched", blob, storage.values["settings_enc_v1"])
    }

    @Test
    fun migrationKeepsThePlaintextSlotWhenEncryptionFails() {
        val storage = MemoryStorage()
        val legacy = """{"keys":[{"id":"k1","label":"OpenAI","baseUrl":"https://api.openai.com/v1",""" +
            """"apiKey":"sk-legacy","model":"gpt-4o-mini","provider":"OPENAI","enabled":true}],""" +
            """"onboardingDone":true}"""
        storage.values["settings_json"] = legacy

        val store = SettingsStore(storage, FakeCrypto(canEncrypt = false))

        // The settings are usable in this session, and the only copy of the keys still exists.
        assertEquals(listOf("k1"), store.settings.value.keys.map { it.id })
        assertEquals(legacy, storage.values["settings_json"])
        assertNotNull(store.storageError.value)
    }

    @Test
    fun migrationDropsThePlaintextSlotOnlyAfterAConfirmedEncryptedWrite() {
        val storage = MemoryStorage()
        val legacy = """{"keys":[{"id":"k1","label":"OpenAI","baseUrl":"https://api.openai.com/v1",""" +
            """"apiKey":"sk-legacy","model":"gpt-4o-mini","provider":"OPENAI","enabled":true}]}"""
        storage.values["settings_json"] = legacy

        val store = SettingsStore(storage, FakeCrypto())

        assertFalse(storage.values.containsKey("settings_json"))
        assertTrue(storage.values.containsKey("settings_enc_v1"))
        assertNull(store.storageError.value)
        assertEquals(listOf("k1"), store.settings.value.keys.map { it.id })
    }

    @Test
    fun aFailedWriteToStorageIsTreatedLikeAFailedEncryption() {
        val storage = MemoryStorage()
        val store = SettingsStore(storage, FakeCrypto())
        store.upsertKey(ApiKey(id = "keep", label = "old", apiKey = "sk-old"))

        storage.failWrites = true
        store.upsertKey(key)

        assertEquals(listOf("keep"), store.settings.value.keys.map { it.id })
        assertNotNull(store.storageError.value)
    }
}
