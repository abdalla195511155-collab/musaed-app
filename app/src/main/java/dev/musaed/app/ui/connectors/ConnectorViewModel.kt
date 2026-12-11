package dev.musaed.app.ui.connectors

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.DamageReport
import dev.musaed.app.data.ConnectorHeaders
import dev.musaed.app.data.ConnectorProbe
import dev.musaed.app.data.ConnectorState
import dev.musaed.app.data.ConnectorStateText
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.McpServer
import dev.musaed.app.data.McpTool
import dev.musaed.app.data.PluginConnectors
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.ToolCallEntry
import dev.musaed.app.data.extensions.InstallRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Result of a connection test that is running right now, per draft or saved connector. */
sealed interface TestState {
    data object Idle : TestState
    data object Testing : TestState
    data class Ok(val tools: List<McpTool>) : TestState
    data class Failed(val message: String) : TestState
}

/**
 * Connector setup: a server is only saved after a successful test, and every tool it exposes
 * gets its own ask / allow / block decision that the user can change here later.
 *
 * Two things are deliberately not in this class: the saved credential is never read back into
 * the screen, and a state line only ever comes from a real `tools/list` result.
 */
class ConnectorViewModel(
    private val store: SettingsStore,
    private val mcp: McpRuntime,
    private val audit: AuditStore,
    /** Installed components, so a plugin's `.mcp.json` servers can be switched on here. */
    private val records: () -> List<InstallRecord> = { emptyList() }
) : ViewModel() {

    val settings = store.settings

    /** Set when the tool audit file could not be read, so the log does not just look empty. */
    val damaged: StateFlow<DamageReport?> = audit.damaged

    fun dismissDamage() = audit.dismissDamage()

    private val _tests = MutableStateFlow<Map<String, TestState>>(emptyMap())
    val tests: StateFlow<Map<String, TestState>> = _tests.asStateFlow()

    fun pluginConnectors(): List<PluginConnectors.Row> =
        PluginConnectors.rows(records(), settings.value.mcpServers)

    /**
     * Switching a plugin's server on writes it into the same list a hand-added server lives in,
     * so from here on nothing can tell the two apart: same tools, same policy, same gate, same audit.
     */
    fun enablePluginConnector(row: PluginConnectors.Row) {
        PluginConnectors.enable(store, row)
        mcp.invalidate()
    }

    fun disablePluginConnector(row: PluginConnectors.Row) {
        PluginConnectors.disable(store, row)
        mcp.invalidate()
    }

    fun testDraft(key: String, url: String, token: String, headersText: String) {
        if (url.isBlank()) {
            _tests.value = _tests.value + (key to TestState.Failed("اكتب رابط السيرفر"))
            return
        }
        val parsed = ConnectorHeaders.parse(headersText)
        if (!parsed.ok) {
            _tests.value = _tests.value + (key to TestState.Failed(parsed.problems.joinToString(" ")))
            return
        }
        _tests.value = _tests.value + (key to TestState.Testing)
        viewModelScope.launch {
            val state = when (val probe = mcp.testDraft(url, token, parsed.headers)) {
                is ConnectorProbe.Connected -> TestState.Ok(probe.tools)
                is ConnectorProbe.Failed -> TestState.Failed(probe.message)
            }
            _tests.value = _tests.value + (key to state)
        }
    }

    /**
     * Saves a tested draft. The tools the test just listed are kept with it, so the card shows
     * what the server actually offers without another call.
     */
    fun saveDraft(name: String, url: String, token: String, headersText: String): McpServer? {
        if (url.isBlank()) return null
        val parsed = ConnectorHeaders.parse(headersText)
        if (!parsed.ok) {
            _tests.value = _tests.value + ("new" to TestState.Failed(parsed.problems.joinToString(" ")))
            return null
        }
        val server = McpServer(
            name = name.trim().ifBlank { url.substringAfter("//").substringBefore("/") },
            url = url.trim(),
            token = token.trim(),
            headers = parsed.headers
        )
        store.upsertMcpServer(server)
        (_tests.value["new"] as? TestState.Ok)?.tools?.let { tools ->
            store.setConnectorTools(server.id, tools)
            store.setConnectorState(server.id, ConnectorStateText.connected(tools.size))
        }
        _tests.value = _tests.value - "new"
        mcp.invalidate()
        return server
    }

    /** Tests a saved connector and records the result, so the state line is the server's answer. */
    fun probeSaved(id: String) {
        _tests.value = _tests.value + (id to TestState.Testing)
        viewModelScope.launch {
            val state = when (val probe = mcp.probe(id)) {
                is ConnectorProbe.Connected -> TestState.Ok(probe.tools)
                is ConnectorProbe.Failed -> TestState.Failed(probe.message)
            }
            _tests.value = _tests.value + (id to state)
        }
    }

    fun remove(id: String) {
        store.removeMcpServer(id)
        _tests.value = _tests.value - id
        mcp.invalidate()
    }

    fun setEnabled(id: String, enabled: Boolean) {
        store.setMcpServerEnabled(id, enabled)
        mcp.invalidate()
    }

    /**
     * Replaces the saved credential. The saved value is never shown again, so an empty token
     * field means "keep what is there", not "delete it".
     */
    fun setCredential(id: String, token: String, headersText: String) {
        val parsed = ConnectorHeaders.parse(headersText)
        if (!parsed.ok) {
            _tests.value = _tests.value + (id to TestState.Failed(parsed.problems.joinToString(" ")))
            return
        }
        store.setMcpCredential(id, token, parsed.headers)
        mcp.invalidate()
    }

    fun setPolicy(policyKey: String, policy: String) = store.setToolPolicy(policyKey, policy)

    fun policyFor(policyKey: String): String = settings.value.toolPolicies[policyKey] ?: "ask"

    fun stateFor(id: String): ConnectorState? = settings.value.connectorStates[id]

    fun toolsFor(id: String): List<McpTool> = settings.value.connectorTools[id].orEmpty()

    fun auditFor(connectorName: String): List<ToolCallEntry> = audit.forConnector(connectorName)
}
