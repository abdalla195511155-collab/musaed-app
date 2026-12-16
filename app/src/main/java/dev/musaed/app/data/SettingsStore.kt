package dev.musaed.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/**
 * Local, on-device settings. v1 keeps everything in a private SharedPreferences file
 * (no cloud sync, no analytics). API keys never leave the device except as the
 * Authorization header sent to the base URL the user configured.
 *
 * Encryption fails closed: when the device cannot encrypt, nothing is written at all and the
 * user is told, because the alternative is writing API keys to disk in clear text. A save is
 * only believed once the encrypted blob has been read back and decrypted.
 */
class SettingsStore(
    private val storage: SettingsStorage,
    private val crypto: SettingsCrypto = KeystoreCrypto
) {

    constructor(context: Context) : this(
        PrefsSettingsStorage(
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        )
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Something the user has to see, so a failure never looks like an empty settings screen. */
    private val _storageError = MutableStateFlow<String?>(null)
    val storageError: StateFlow<String?> = _storageError.asStateFlow()

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    init {
        load()
    }

    /**
     * Reads the encrypted blob first. On the first run after the upgrade, an old plaintext
     * blob is read once and re-encrypted; the plaintext copy is only removed after the
     * encrypted one has been written and read back.
     */
    private fun load() {
        val encrypted = storage.getString(KEY_ENCRYPTED)
        if (encrypted != null) {
            val plain = crypto.decrypt(encrypted)
            if (plain != null) {
                _settings.value = decode(plain)
                return
            }
            // Keystore invalidated (restore, reinstall, key reset). The blob is left exactly
            // where it is, and the user is told rather than shown an empty settings screen.
            _storageError.value = UNREADABLE
            return
        }

        val legacy = storage.getString(KEY_LEGACY_PLAINTEXT) ?: return
        val migrated = decode(legacy)
        // Usable in this session either way; only persistence depends on encryption working.
        _settings.value = migrated
        if (!write(migrated)) {
            _storageError.value = STILL_PLAINTEXT
        }
    }

    private fun decode(raw: String): AppSettings =
        runCatching { json.decodeFromString(AppSettings.serializer(), raw) }.map { settings ->
            // A prompt saved by an earlier build keeps that build's wording forever otherwise.
            settings.copy(systemPrompt = repairSystemPrompt(settings.systemPrompt))
        }.getOrElse {
            // The blob decrypted but is not the settings we wrote: say so instead of quietly
            // presenting a fresh install with no keys and no tool policies.
            _storageError.value = CORRUPT
            AppSettings()
        }

    /**
     * Writes the settings only if the encrypted blob lands and decrypts back to what we wrote.
     * On any failure the in-memory state is left alone, nothing is persisted, and the user is
     * told; the old plaintext slot is never deleted until an encrypted write is confirmed.
     */
    private fun write(next: AppSettings): Boolean {
        val plain = json.encodeToString(AppSettings.serializer(), next)
        val encrypted = crypto.encrypt(plain) ?: run {
            _storageError.value = SAVE_FAILED
            return false
        }
        if (!storage.putString(KEY_ENCRYPTED, encrypted)) {
            _storageError.value = SAVE_FAILED
            return false
        }
        val readBack = storage.getString(KEY_ENCRYPTED)
        if (readBack != encrypted || crypto.decrypt(readBack) != plain) {
            _storageError.value = SAVE_FAILED
            return false
        }
        if (storage.contains(KEY_LEGACY_PLAINTEXT)) {
            storage.remove(KEY_LEGACY_PLAINTEXT)
        }
        _settings.value = next
        _storageError.value = null
        return true
    }

    fun update(transform: (AppSettings) -> AppSettings) = write(transform(_settings.value))

    fun upsertKey(key: ApiKey) = update { s ->
        val keys = s.keys.toMutableList()
        val index = keys.indexOfFirst { it.id == key.id }
        if (index >= 0) keys[index] = key else keys.add(key)
        s.copy(keys = keys)
    }

    fun removeKey(id: String) = update { s -> s.copy(keys = s.keys.filterNot { it.id == id }) }

    /** Moves a key up or down the failover order. */
    fun moveKey(id: String, up: Boolean) = update { s ->
        val keys = s.keys.toMutableList()
        val index = keys.indexOfFirst { it.id == id }
        if (index < 0) return@update s
        val target = if (up) index - 1 else index + 1
        if (target !in keys.indices) return@update s
        val item = keys.removeAt(index)
        keys.add(target, item)
        s.copy(keys = keys)
    }

    /** The key the composer shows; it is tried first, the rest stay as failover. */
    fun setActiveKey(id: String?) = update { it.copy(activeKeyId = id) }

    fun setAutoFailover(enabled: Boolean) = update { it.copy(autoFailover = enabled) }

    fun setSystemPrompt(prompt: String) = update { it.copy(systemPrompt = prompt) }

    fun setGithubToken(token: String) = update { it.copy(githubToken = token) }

    /** A secret a component's tool declared. Never shown again after it is saved. */
    fun setExtensionSecret(name: String, value: String) = update { s ->
        if (value.isBlank()) s.copy(extensionSecrets = s.extensionSecrets - name)
        else s.copy(extensionSecrets = s.extensionSecrets + (name to value))
    }

    fun extensionSecret(name: String): String? =
        _settings.value.extensionSecrets[name]?.takeIf { it.isNotBlank() }

    fun setAllowAllTools(enabled: Boolean) = update { it.copy(allowAllTools = enabled) }

    /** The search provider and its key. An empty key leaves the keyless provider in charge. */
    fun setSearchProvider(provider: String, key: String) =
        update { it.copy(searchProvider = provider, searchKey = key) }

    fun setThemeMode(mode: String) = update { it.copy(themeMode = mode) }

    /** Adds an estimated cost to today's running total, resetting when the date changes. */
    fun recordSpend(usd: Double) {
        if (usd <= 0.0) return
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date())
        update { s ->
            val base = if (s.spendDate == today) s.spendTodayUsd else 0.0
            s.copy(spendDate = today, spendTodayUsd = base + usd)
        }
    }

    fun markKeyHealth(
        keyId: String,
        status: String,
        note: String = "",
        cooldownUntil: Long = 0L
    ) = update { s ->
        s.copy(
            keyHealth = s.keyHealth + (
                keyId to KeyHealth(
                    status = status,
                    note = note.take(120),
                    at = System.currentTimeMillis(),
                    cooldownUntil = cooldownUntil
                )
                )
        )
    }

    fun finishOnboarding() = update { it.copy(onboardingDone = true) }

    /** "always allow" or "block" for one connector tool, keyed server__tool. */
    fun setToolPolicy(key: String, policy: String) = update { s ->
        s.copy(toolPolicies = s.toolPolicies + (key to policy))
    }

    fun addMcpServer(server: McpServer) = update { it.copy(mcpServers = it.mcpServers + server) }

    fun upsertMcpServer(server: McpServer) = update { s ->
        val list = s.mcpServers.toMutableList()
        val index = list.indexOfFirst { it.id == server.id }
        if (index >= 0) list[index] = server else list.add(server)
        s.copy(mcpServers = list)
    }

    fun removeMcpServer(id: String) = update { s -> s.copy(mcpServers = s.mcpServers.filterNot { it.id == id }) }

    fun setMcpServerEnabled(id: String, enabled: Boolean) = update { s ->
        s.copy(mcpServers = s.mcpServers.map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    /** Used to switch a plugin's server off again: the row it created goes away with it. */
    fun removeMcpServerByOrigin(origin: String) = update { s ->
        s.copy(mcpServers = s.mcpServers.filterNot { it.origin == origin })
    }

    /**
     * Replaces a saved connector credential. A blank token keeps the one already stored, because
     * the screen never shows the saved value back and so cannot resend it.
     */
    fun setMcpCredential(id: String, token: String, headers: Map<String, String>) = update { s ->
        s.copy(
            mcpServers = s.mcpServers.map {
                if (it.id != id) it
                else it.copy(token = token.ifBlank { it.token }, headers = headers)
            }
        )
    }

    fun setConnectorState(id: String, state: ConnectorState) = update { s ->
        s.copy(connectorStates = s.connectorStates + (id to state))
    }

    fun setConnectorTools(id: String, tools: List<McpTool>) = update { s ->
        s.copy(connectorTools = s.connectorTools + (id to tools))
    }

    fun connectorState(id: String): ConnectorState? = _settings.value.connectorStates[id]

    fun connectorTools(id: String): List<McpTool> = _settings.value.connectorTools[id].orEmpty()

    private companion object {
        const val PREFS = "musaed_settings"
        const val KEY_ENCRYPTED = "settings_enc_v1"
        const val KEY_LEGACY_PLAINTEXT = "settings_json"

        const val SAVE_FAILED =
            "مش قادر أخزّن الإعدادات مشفّرة على الجهاز، فالتغيير ده ما اتحفظش. " +
                "المفاتيح اللي اتسجلت قبل كده لسه شغالة في الجلسة دي."
        const val UNREADABLE =
            "الإعدادات المشفّرة على الجهاز مش بتتفتح على الجهاز ده، فمفيش مفاتيح ظاهرة. " +
                "الملف المشفّر متساب زي ما هو ومفيش حاجة اتمسحت."
        const val CORRUPT =
            "الإعدادات اللي على الجهاز مش مقروءة، فبدأت بإعدادات جديدة. المفاتيح والسياسات " +
                "اللي كانت متسجلة محتاجة تتضاف تاني."
        const val STILL_PLAINTEXT =
            "التشفير مش شغال على الجهاز ده، فالمفاتيح لسه متخزنة من غير تشفير. " +
                "اقفل التطبيق وافتحه تاني."
    }
}
