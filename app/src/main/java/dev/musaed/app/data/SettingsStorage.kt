package dev.musaed.app.data

import android.content.SharedPreferences

/**
 * The little bit of key-value storage [SettingsStore] needs, so the store can be tested with a
 * fake that fails the way a real Keystore or a full disk fails.
 */
interface SettingsStorage {
    fun getString(key: String): String?

    /** True only when the value is on disk, not merely queued. */
    fun putString(key: String, value: String): Boolean

    fun remove(key: String): Boolean

    fun contains(key: String): Boolean
}

class PrefsSettingsStorage(private val prefs: SharedPreferences) : SettingsStorage {

    override fun getString(key: String): String? = prefs.getString(key, null)

    // commit(), not apply(): the caller has to know whether the write landed before it is allowed
    // to drop any other copy of the data.
    override fun putString(key: String, value: String): Boolean =
        prefs.edit().putString(key, value).commit()

    override fun remove(key: String): Boolean = prefs.edit().remove(key).commit()

    override fun contains(key: String): Boolean = prefs.contains(key)
}
