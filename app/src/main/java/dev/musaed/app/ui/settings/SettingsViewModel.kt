package dev.musaed.app.ui.settings

import androidx.lifecycle.ViewModel
import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.AppSettings
import dev.musaed.app.data.McpServer
import dev.musaed.app.data.SettingsStore
import kotlinx.coroutines.flow.StateFlow

class SettingsViewModel(private val store: SettingsStore) : ViewModel() {

    val settings: StateFlow<AppSettings> = store.settings

    /** Non-null when the device could not encrypt or could not open what it had stored. */
    val storageError: StateFlow<String?> = store.storageError

    fun saveKey(key: ApiKey) = store.upsertKey(key)

    fun deleteKey(id: String) = store.removeKey(id)

    fun moveKey(id: String, up: Boolean) = store.moveKey(id, up)

    fun setAutoFailover(enabled: Boolean) = store.setAutoFailover(enabled)

    /** The permission choice: on means every tool and skill runs without a question in the chat. */
    fun setAllowAllTools(enabled: Boolean) = store.setAllowAllTools(enabled)

    /** Which provider answers the web search tool, and its key. Empty key means keyless. */
    fun setSearchProvider(provider: String, key: String) = store.setSearchProvider(provider, key)

    fun setThemeMode(mode: String) = store.setThemeMode(mode)

    fun setSystemPrompt(prompt: String) = store.setSystemPrompt(prompt)

    fun setGithubToken(token: String) = store.setGithubToken(token)

    fun addMcpServer(name: String, url: String) {
        if (name.isBlank() || url.isBlank()) return
        store.addMcpServer(McpServer(name = name.trim(), url = url.trim()))
    }

    fun removeMcpServer(id: String) = store.removeMcpServer(id)
}
