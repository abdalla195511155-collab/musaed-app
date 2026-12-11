package dev.musaed.app.data

/** The encryption [SettingsStore] depends on, so tests can hand it a Keystore that refuses. */
interface SettingsCrypto {
    /** null when the device cannot encrypt: the caller must not fall back to plaintext. */
    fun encrypt(plain: String): String?

    /** null when the blob cannot be opened, for instance after a restore or a key reset. */
    fun decrypt(blob: String): String?
}

object KeystoreCrypto : SettingsCrypto {
    override fun encrypt(plain: String): String? = SecretBox.encrypt(plain)
    override fun decrypt(blob: String): String? = SecretBox.decrypt(blob)
}
