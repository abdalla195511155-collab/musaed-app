package dev.musaed.app.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The connectors this device can actually reach right now.
 *
 * Two sources, both local: installed connector add-ons (their manifest `endpoint`) and the
 * servers the user typed into Settings. Nothing is stored remotely and nothing is called
 * until a chat needs tools.
 */
class McpRuntime(
    private val addOns: AddOnStore,
    private val settings: SettingsStore,
    private val client: McpClient = McpClient(),
    /** Connectors imported from GitHub: same JSON-RPC client, same gate, same audit. */
    private val imported: () -> List<dev.musaed.app.data.extensions.InstallRecord> = { emptyList() }
) {

    data class Server(val name: String, val url: String, val token: String = "")

    private val lock = Mutex()
    private var cached: Map<String, List<McpTool>> = emptyMap()
    private var cachedAt = 0L

    @Volatile
    var lastError: String? = null
        private set

    fun servers(): List<Server> {
        val fromAddOns = addOns.addOns.value
            .filter { it.enabled && it.kind == AddOnKind.CONNECTOR && it.endpoint.isNotBlank() }
            .map { Server(it.name.ifBlank { it.source }, it.endpoint.trim()) }

        val fromImported = imported()
            .filter {
                it.enabled && it.endpoint.isNotBlank() &&
                    it.type.equals("connector", ignoreCase = true)
            }
            .map { Server(it.name.ifBlank { it.id }, it.endpoint.trim()) }

        val fromSettings = settings.settings.value.mcpServers
            .filter { it.url.isNotBlank() && it.enabled }
            .map {
                Server(
                    name = it.name.ifBlank { it.url.substringAfter("//").substringBefore("/") },
                    url = it.url.trim(),
                    token = it.token
                )
            }
        return (fromAddOns + fromImported + fromSettings).distinctBy { it.url }
    }

    fun hasServers(): Boolean = servers().isNotEmpty()

    /** Tools per connector, cached for a few minutes so a chat does not re-list on every turn. */
    suspend fun tools(force: Boolean = false): Map<String, List<McpTool>> = lock.withLock {
        val fresh = System.currentTimeMillis() - cachedAt < CACHE_MS
        if (!force && cached.isNotEmpty() && fresh) return@withLock cached

        val found = LinkedHashMap<String, List<McpTool>>()
        var firstError: String? = null
        for (server in servers()) {
            try {
                found[server.name] = client.listTools(server.url, headers(server))
            } catch (e: Exception) {
                if (firstError == null) firstError = "${server.name}: ${e.message ?: "unreachable"}"
            }
        }
        lastError = firstError
        cached = found
        cachedAt = System.currentTimeMillis()
        found
    }

    suspend fun execute(call: ToolBridge.ToolCall): McpToolResult {
        val server = servers().firstOrNull { ToolBridge.normalize(it.name) == call.server }
            ?: throw McpException("Connector ${call.server} is not installed")
        return client.callTool(server.url, call.tool, call.arguments.toString(), headers(server))
    }

    /** Tests one endpoint before it is saved: initialize + tools/list, and nothing stored. */
    suspend fun test(url: String, token: String): List<McpTool> =
        client.listTools(url.trim(), headers(Server(name = "", url = url, token = token)))

    private fun headers(server: Server): Map<String, String> =
        if (server.token.isBlank()) emptyMap()
        else mapOf("Authorization" to "Bearer ${server.token.trim()}")

    fun invalidate() {
        cached = emptyMap()
        cachedAt = 0L
        servers().forEach { client.forget(it.url) }
    }

    private companion object {
        const val CACHE_MS = 5 * 60 * 1000L
    }
}
