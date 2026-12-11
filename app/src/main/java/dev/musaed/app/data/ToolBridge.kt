package dev.musaed.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Translates MCP tools into the tool declarations each provider expects, and back again.
 *
 * Tool names are namespaced `<server>__<tool>` so two connectors can expose `search` without
 * colliding; [split] recovers the pair when the model calls one.
 */
object ToolBridge {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * A provider-safe key for a server name. Providers only accept `[a-zA-Z0-9_-]` in a tool
     * name, so a name the user typed in Arabic cannot pass through as-is: it becomes a stable
     * `srv<hex>` key instead of an empty string, which would make every tool on that server
     * uncallable.
     */
    fun normalize(server: String): String {
        val cleaned = server.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
        if (cleaned.isNotEmpty()) return cleaned
        return "srv" + Integer.toHexString(server.hashCode()).replace("-", "n")
    }

    fun qualified(server: String, tool: String): String = normalize(server) + "__" + tool

    /**
     * Names that look like they change something. A server's `readOnlyHint` is only a claim, so
     * a tool called `delete_page` asks even when the server says it is read-only.
     */
    private val WRITE_WORDS = listOf(
        "write", "create", "update", "delete", "remove", "send", "post", "pay", "purchase",
        "upload", "move", "rename", "execute", "run", "set", "add", "insert", "edit", "put",
        "patch", "cancel", "book", "order", "share", "invite", "archive", "trash", "revoke"
    )

    fun looksLikeWrite(toolName: String): Boolean {
        val tokens = toolName.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }
        return tokens.any { it in WRITE_WORDS }
    }

    /** The app's decision: run without asking only when the server claims read-only and the name agrees. */
    fun needsApproval(tool: McpTool, policy: String?): Boolean = when (policy) {
        "allow" -> false
        "block" -> true
        else -> !(tool.readOnly && !looksLikeWrite(tool.name))
    }

    fun split(qualifiedName: String): Pair<String, String>? {
        val index = qualifiedName.indexOf("__")
        if (index <= 0 || index >= qualifiedName.length - 2) return null
        return qualifiedName.substring(0, index) to qualifiedName.substring(index + 2)
    }

    /**
     * What the model is allowed to see. A tool the user blocked is not offered at all, so the
     * model cannot call it, cannot see it and cannot talk about calling it: the block is applied
     * where the list is built, not only where the call is made.
     */
    fun offered(
        tools: Map<String, List<McpTool>>,
        policies: Map<String, String>
    ): Map<String, List<McpTool>> {
        val out = LinkedHashMap<String, List<McpTool>>()
        for ((server, list) in tools) {
            val kept = list.filter { policies[qualified(server, it.name)] != "block" }
            if (kept.isNotEmpty()) out[server] = kept
        }
        return out
    }

    /**
     * One honest line for the approval card about what the call may change. The app cannot know
     * what a server does with a request, so this says what is known (the name, the annotation)
     * and never claims a dry run.
     */
    fun changeNote(tool: McpTool?): String = when {
        tool == null -> "الأداة دي مش في قايمة السيرفر دلوقتي، فمش بنقدر نقول هتغيّر إيه."
        looksLikeWrite(tool.name) ->
            "اسم الأداة بيقول إنها بتغيّر حاجة عند السيرفر. راجع المدخلات قبل الموافقة."

        tool.readOnly -> "السيرفر بيقول إن الأداة دي للقراية بس، ومفيش في اسمها كلمة تغيير."
        else -> "السيرفر مش قال إن الأداة دي للقراية، فاعتبرها بتغيّر حاجة لحد ما تتأكد."
    }

    /** OpenAI `tools` array. */
    fun openAiTools(tools: Map<String, List<McpTool>>): String = buildString {
        append("[")
        append(
            tools.entries.flatMap { (server, list) ->
                list.map { tool -> tool to server }
            }.joinToString(",") { (tool, server) ->
                buildString {
                    append("""{"type":"function","function":{""")
                    append(""""name":""").append(quote(qualified(server, tool.name)))
                    append(""","description":""").append(quote(tool.description.ifBlank { tool.name }))
                    append(""","parameters":""").append(tool.inputSchema)
                    append("}}")
                }
            }
        )
        append("]")
    }

    /** Anthropic `tools` array. */
    fun anthropicTools(tools: Map<String, List<McpTool>>): String = buildString {
        append("[")
        append(
            tools.entries.flatMap { (server, list) -> list.map { it to server } }
                .joinToString(",") { (tool, server) ->
                    buildString {
                        append("""{"name":""").append(quote(qualified(server, tool.name)))
                        append(""","description":""").append(quote(tool.description.ifBlank { tool.name }))
                        append(""","input_schema":""").append(tool.inputSchema)
                        append("}")
                    }
                }
        )
        append("]")
    }

    /** Parses a provider tool-call name and arguments into something [McpClient] can execute. */
    fun parseCall(name: String, argumentsJson: String): ToolCall? {
        val (server, tool) = split(name) ?: return null
        val args = runCatching { json.parseToJsonElement(argumentsJson).jsonObject as JsonObject }
            .getOrNull() ?: return null
        return ToolCall(server = server, tool = tool, arguments = args)
    }

    private fun quote(value: String): String = buildString {
        append('"')
        value.forEach { ch ->
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') append(" ") else append(ch)
            }
        }
        append('"')
    }

    data class ToolCall(val server: String, val tool: String, val arguments: JsonObject)
}
