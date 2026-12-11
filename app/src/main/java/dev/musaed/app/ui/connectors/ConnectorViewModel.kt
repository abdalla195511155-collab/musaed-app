package dev.musaed.app.ui.connectors

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.ToolCallEntry
import dev.musaed.app.data.McpServer
import dev.musaed.app.data.McpTool
import dev.musaed.app.data.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Result of a connection test, per draft or saved connector. */
sealed interface TestState {
    data object Idle : TestState
    data object Testing : TestState
    data class Ok(val tools: List<McpTool>) : TestState
    data class Failed(val message: String) : TestState
}

/**
 * Connector setup: a server is only saved after a successful test, and every tool it exposes
 * gets its own ask / allow / block decision that the user can change here later.
 */
class ConnectorViewModel(
    private val store: SettingsStore,
    private val mcp: McpRuntime,
    private val audit: AuditStore
) : ViewModel() {

    val settings = store.settings

    private val _tests = MutableStateFlow<Map<String, TestState>>(emptyMap())
    val tests: StateFlow<Map<String, TestState>> = _tests.asStateFlow()

    fun test(key: String, url: String, token: String) {
        if (url.isBlank()) {
            _tests.value = _tests.value + (key to TestState.Failed("اكتب رابط السيرفر"))
            return
        }
        _tests.value = _tests.value + (key to TestState.Testing)
        viewModelScope.launch {
            val result = try {
                TestState.Ok(mcp.test(url, token))
            } catch (e: Exception) {
                TestState.Failed(e.message ?: "مش قادر أوصل للكونكتور")
            }
            _tests.value = _tests.value + (key to result)
        }
    }

    fun save(id: String?, name: String, url: String, token: String) {
        if (url.isBlank()) return
        val server = McpServer(
            id = id ?: java.util.UUID.randomUUID().toString(),
            name = name.trim().ifBlank { url.substringAfter("//").substringBefore("/") },
            url = url.trim(),
            token = token.trim()
        )
        store.upsertMcpServer(server)
        mcp.invalidate()
    }

    fun remove(id: String) {
        store.removeMcpServer(id)
        _tests.value = _tests.value - id
        mcp.invalidate()
    }

    fun setPolicy(policyKey: String, policy: String) = store.setToolPolicy(policyKey, policy)

    fun policyFor(policyKey: String): String = settings.value.toolPolicies[policyKey] ?: "ask"

    fun auditFor(connectorName: String): List<ToolCallEntry> = audit.forConnector(connectorName)
}
