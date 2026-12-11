package dev.musaed.app.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The honest result of one connection test. Nothing here is optimistic. */
sealed interface ConnectorProbe {
    /** A real `tools/list` came back: these are the tools the server offers right now. */
    data class Connected(val tools: List<McpTool>) : ConnectorProbe

    /** It failed, with the kind so the screen can be specific and the sentence to show. */
    data class Failed(val kind: McpFailureKind, val message: String) : ConnectorProbe
}

/**
 * The connectors this device can actually reach right now.
 *
 * Three sources, all local: installed connector add-ons (their manifest `endpoint`), the servers
 * the user typed into the connectors screen, and the servers an imported plugin declared once the
 * user enables them. An enabled plugin server is written into the same list as a hand-added one,
 * so it takes the same path through tools, policy, approval and audit.
 *
 * Nothing is stored remotely and nothing is called until a chat needs tools.
 */
class McpRuntime(
    private val settings: SettingsStore,
    /** Installed add-ons. A lambda so the runtime stays plain JVM and can be tested without Android. */
    private val addOns: () -> List<AddOn> = { emptyList() },
    private val client: McpClient = McpClient(),
    /** Connectors imported from GitHub: same JSON-RPC client, same gate, same audit. */
    private val imported: () -> List<dev.musaed.app.data.extensions.InstallRecord> = { emptyList() }
) {

    /**
     * The shape the app used before connectors could come from a plugin: an [AddOnStore] read
     * directly. Kept so existing call sites (and tests) keep compiling; it is the same runtime.
     */
    constructor(
        addOns: AddOnStore,
        settings: SettingsStore,
        imported: () -> List<dev.musaed.app.data.extensions.InstallRecord> = { emptyList() }
    ) : this(settings = settings, addOns = { addOns.addOns.value }, imported = imported)

    data class Server(
        val id: String,
        val name: String,
        val url: String,
        val token: String = "",
        val headers: Map<String, String> = emptyMap(),
        val origin: String = McpServer.MANUAL_ORIGIN
    ) {
        val fromPlugin: Boolean get() = origin.startsWith("plugin:")
    }

    private val lock = Mutex()
    private var cached: Map<String, List<McpTool>> = emptyMap()
    private var cachedAt = 0L

    @Volatile
    var lastError: String? = null
        private set

    fun servers(): List<Server> {
        val fromAddOns = addOns()
            .filter { it.enabled && it.kind == AddOnKind.CONNECTOR && it.endpoint.isNotBlank() }
            .map { Server(id = "addon:${it.id}", name = it.name.ifBlank { it.source }, url = it.endpoint.trim()) }

        val fromImported = imported()
            .filter {
                it.enabled && it.endpoint.isNotBlank() &&
                    it.type.equals("connector", ignoreCase = true)
            }
            .map { Server(id = "imported:${it.id}", name = it.name.ifBlank { it.id }, url = it.endpoint.trim()) }

        val fromSettings = settings.settings.value.mcpServers
            .filter { it.url.isNotBlank() && it.enabled }
            .map {
                Server(
                    id = it.id,
                    name = it.name.ifBlank { it.url.substringAfter("//").substringBefore("/") },
                    url = it.url.trim(),
                    token = it.token,
                    headers = it.headers,
                    origin = it.origin
                )
            }
        return (fromAddOns + fromImported + fromSettings).distinctBy { it.url }
    }

    fun hasServers(): Boolean = servers().isNotEmpty()

    fun server(id: String): Server? = servers().firstOrNull { it.id == id }

    /** Tools per connector, cached for a few minutes so a chat does not re-list on every turn. */
    suspend fun tools(force: Boolean = false): Map<String, List<McpTool>> = lock.withLock {
        val fresh = System.currentTimeMillis() - cachedAt < CACHE_MS
        if (!force && cached.isNotEmpty() && fresh) return@withLock cached

        val found = LinkedHashMap<String, List<McpTool>>()
        var firstError: String? = null
        for (server in servers()) {
            when (val probe = fetch(server)) {
                is ConnectorProbe.Connected -> {
                    found[server.name] = probe.tools
                    remember(server, probe)
                }

                is ConnectorProbe.Failed -> {
                    if (firstError == null) firstError = "${server.name}: ${probe.message}"
                    remember(server, probe)
                }
            }
        }
        lastError = firstError
        cached = found
        cachedAt = System.currentTimeMillis()
        found
    }

    /**
     * Tests one saved connector and records what actually happened, so the screen shows a state
     * that came from the server rather than from the fact that we pressed a button.
     */
    suspend fun probe(serverId: String): ConnectorProbe {
        val server = server(serverId)
            ?: return ConnectorProbe.Failed(
                McpFailureKind.UNKNOWN,
                "الكونكتور ده مش موجود في الإعدادات."
            )
        client.forget(server.url)
        val probe = fetch(server)
        remember(server, probe)
        return probe
    }

    /** Tests a draft before it is saved: same client, nothing written. */
    suspend fun testDraft(url: String, token: String, headers: Map<String, String>): ConnectorProbe {
        val server = Server(id = "draft", name = "draft", url = url.trim(), token = token, headers = headers)
        if (server.url.isBlank()) {
            return ConnectorProbe.Failed(McpFailureKind.UNKNOWN, "اكتب رابط السيرفر الأول.")
        }
        client.forget(server.url)
        return fetch(server)
    }

    suspend fun execute(call: ToolBridge.ToolCall): McpToolResult {
        val server = servers().firstOrNull { ToolBridge.normalize(it.name) == call.server }
            ?: throw McpException("الكونكتور ${call.server} مش متثبت.")
        return client.callTool(server.url, call.tool, call.arguments.toString(), headers(server))
    }

    private suspend fun fetch(server: Server): ConnectorProbe = try {
        ConnectorProbe.Connected(client.listTools(server.url, headers(server)))
    } catch (e: McpException) {
        ConnectorProbe.Failed(e.kind, e.message ?: McpFailureText.UNREACHABLE)
    } catch (e: Exception) {
        ConnectorProbe.Failed(McpFailureKind.UNKNOWN, e.message ?: "فشل غير معروف")
    }

    /** Writes the tool list and the state for one connector. The credential is never in either. */
    private fun remember(server: Server, probe: ConnectorProbe) {
        val now = System.currentTimeMillis()
        when (probe) {
            is ConnectorProbe.Connected -> {
                settings.setConnectorTools(server.id, probe.tools)
                settings.setConnectorState(server.id, ConnectorStateText.connected(probe.tools.size, now))
            }

            is ConnectorProbe.Failed ->
                settings.setConnectorState(
                    server.id,
                    ConnectorStateText.from(probe.kind, probe.message, now)
                )
        }
    }

    /** Bearer token plus any headers the server asked for. Never logged, never rendered. */
    fun headers(server: Server): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        server.headers.forEach { (key, value) -> if (value.isNotBlank()) out[key] = value }
        if (server.token.isNotBlank()) out["Authorization"] = "Bearer ${server.token.trim()}"
        return out
    }

    fun invalidate() {
        cached = emptyMap()
        cachedAt = 0L
        servers().forEach { client.forget(it.url) }
    }

    private companion object {
        const val CACHE_MS = 5 * 60 * 1000L
    }
}
