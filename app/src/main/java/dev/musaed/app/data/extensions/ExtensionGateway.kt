package dev.musaed.app.data.extensions

import dev.musaed.app.data.McpTool
import dev.musaed.app.data.McpToolResult
import dev.musaed.app.data.ToolBridge

/**
 * The one place an installed component's tools enter the conversation.
 *
 * The model sees them with the same namespaced shape as a connector's tools
 * (`<component>__<tool>`), so the approval sheet, the per-tool policy and the audit log work
 * unchanged: there is no second path into a tool call.
 *
 * Disabling a component removes its tools from this list, which is the whole of what "disabled"
 * means for the model.
 */
class ExtensionGateway(
    private val records: () -> List<InstallRecord> = { emptyList() },
    private val runner: HttpToolRunner = HttpToolRunner()
) {

    /** Stable, ascii, unique per component: the install id is already unique. */
    fun serverKey(record: InstallRecord): String = ToolBridge.normalize(record.id)

    /** Tools the model may call right now, keyed the way a connector's server is. */
    fun tools(): Map<String, List<McpTool>> {
        val out = LinkedHashMap<String, List<McpTool>>()
        for (record in runnable()) {
            val key = serverKey(record)
            if (key.isEmpty()) continue
            out[key] = record.tools.map { tool ->
                McpTool(
                    name = tool.name,
                    description = tool.description.ifBlank { tool.name },
                    inputSchema = ToolSchema.forTool(tool),
                    // The declared sensitivity is a claim, exactly like a server's readOnlyHint:
                    // ToolBridge.needsApproval still forces a question for write-looking names.
                    readOnly = tool.isReadOnly
                )
            }
        }
        return out
    }

    fun canRun(server: String): Boolean = runnable().any { serverKey(it) == server }

    suspend fun execute(call: ToolBridge.ToolCall): McpToolResult {
        val record = runnable().firstOrNull { serverKey(it) == call.server }
            ?: return McpToolResult("المكوّن ${call.server} مش متثبت أو مش مفعّل.", true)
        val tool = record.tools.firstOrNull { it.name == call.tool }
            ?: return McpToolResult("مفيش أداة اسمها ${call.tool} في ${record.name}.", true)
        return runner.run(record, tool, call.arguments)
    }

    /** Enabled, installed and actually declaring tools the app can send. */
    fun runnable(): List<InstallRecord> = records().filter {
        it.enabled && it.tools.isNotEmpty() && it.endpoint.isNotBlank() &&
            it.runtime.equals(ComponentRuntime.HTTP.name, ignoreCase = true)
    }
}
