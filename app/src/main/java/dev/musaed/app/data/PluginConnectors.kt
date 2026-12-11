package dev.musaed.app.data

import dev.musaed.app.data.extensions.InstallRecord

/**
 * The MCP servers an imported plugin declared in its `.mcp.json`, and the switch that turns one
 * into a real connector.
 *
 * A plugin cannot wire itself into the chat: enabling a row here writes an ordinary
 * [McpServer] into the user's own list, which is the same list a hand-added server lives in. From
 * that moment nothing downstream can tell the two apart, because there is nothing to tell apart:
 * one row shape, one tool path, one policy map, one approval gate, one audit.
 */
object PluginConnectors {

    data class Row(
        val recordId: String,
        val recordName: String,
        val serverName: String,
        val url: String,
        val origin: String,
        val enabled: Boolean
    )

    /** Every configured server the installed plugins declare, with whether it is switched on. */
    fun rows(records: List<InstallRecord>, servers: List<McpServer>): List<Row> = records.flatMap { record ->
        record.connectors.filter { it.configured }.map { declared ->
            val origin = McpServer.pluginOrigin(record.id, declared.name)
            Row(
                recordId = record.id,
                recordName = record.name,
                serverName = declared.name,
                url = declared.url,
                origin = origin,
                enabled = servers.any { it.origin == origin }
            )
        }
    }

    /** Writes the plugin's server as a normal connector. Idempotent: enabling twice adds one row. */
    fun enable(store: SettingsStore, row: Row): McpServer {
        store.settings.value.mcpServers.firstOrNull { it.origin == row.origin }?.let { return it }
        val server = McpServer(
            name = uniqueName(store.settings.value.mcpServers, row.serverName, row.origin),
            url = row.url,
            origin = row.origin
        )
        store.upsertMcpServer(server)
        return server
    }

    fun disable(store: SettingsStore, row: Row) = store.removeMcpServerByOrigin(row.origin)

    /** Two plugins can declare a server with the same name; the second one gets a suffix. */
    fun uniqueName(existing: List<McpServer>, base: String, origin: String): String {
        val taken = existing.filter { it.origin != origin }.map { ToolBridge.normalize(it.name) }
        if (ToolBridge.normalize(base) !in taken) return base
        var index = 2
        while (ToolBridge.normalize("$base $index") in taken) index += 1
        return "$base $index"
    }
}
