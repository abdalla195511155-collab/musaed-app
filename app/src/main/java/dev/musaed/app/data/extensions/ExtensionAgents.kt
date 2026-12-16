package dev.musaed.app.data.extensions

import dev.musaed.app.data.McpTool
import dev.musaed.app.data.SkillFiles
import dev.musaed.app.data.ToolBridge

/**
 * The agents an installed Claude plugin brought, offered to the model through one tool.
 *
 * Claude runs an agent as a subagent: its own instructions, its own tools, its own model, and one
 * answer back. Musaed has one conversation, so the boundary is built here the same way a forked
 * skill's is: the model asks for an agent by name with a request, a nested completion runs with
 * nothing but that agent's own file and the request, and one result comes back.
 *
 * One tool, not one per agent. The tool list is re-sent on every request, and a plugin like
 * brand-voice ships five agents: a tool each would cost more tokens than the answers are worth.
 * The names and one line each go in the tool's own description instead.
 */
class ExtensionAgents(
    private val records: () -> List<InstallRecord> = { emptyList() },
    private val readFile: (InstallRecord, String) -> String? = { _, _ -> null }
) {

    fun enabled(): List<InstallRecord> = records().filter { it.enabled && it.agents.isNotEmpty() }

    /** Every agent an enabled component offers, with the component it came from. */
    fun names(): List<Pair<String, String>> = enabled().flatMap { record ->
        record.agents.map { it.name to record.name }
    }

    fun find(name: String?): Pair<InstallRecord, PluginAgent>? {
        val needle = name?.trim()?.lowercase().orEmpty()
        if (needle.isEmpty()) return null
        val all = enabled().flatMap { record -> record.agents.map { record to it } }
        val qualified = all.filter { (record, agent) ->
            needle == "${record.name.lowercase()}:${agent.name.lowercase()}"
        }
        if (qualified.size == 1) return qualified.first()
        return all.filter { (_, agent) -> agent.name.trim().lowercase() == needle }.singleOrNull()
    }

    /** The agent's own file, read from the installed copy. Null when it is gone or switched off. */
    fun body(recordId: String, entryPath: String): String? {
        val record = records().firstOrNull { it.id == recordId } ?: return null
        if (!record.enabled) return null
        if (record.agents.none { it.entryPath == entryPath }) return null
        return readFile(record, entryPath)
    }

    /**
     * One line per agent: its name and the first sentence of what it is for.
     *
     * The budget shortens the sentences, never the list, for the same reason the skill catalog
     * does: an agent the model was never told about is an agent that never runs.
     */
    fun catalog(maxChars: Int = 2_000): String {
        val entries = enabled().flatMap { record ->
            record.agents.map { agent ->
                val description = agent.description.ifBlank { record.description }
                agent.name to description
            }
        }
        if (entries.isEmpty()) return ""
        fun oneLine(text: String): String =
            text.replace(Regex("\\s+"), " ").trim().let { line ->
                val cut = line.indexOf(". ")
                if (cut > 0) line.take(cut + 1) else line
            }
        // One line per agent, always. A real agent's description is a folded block with example
        // dialogues in it, and this text is re-sent on every request: the model needs enough to
        // choose between agents, not the whole file, which it gets when it runs one.
        val lines = entries.joinToString("\n") { (name, description) ->
            val line = oneLine(description)
            if (line.isEmpty()) "- $name" else "- $name: $line"
        }
        if (lines.length <= maxChars) return lines
        return entries.joinToString("\n") { "- ${it.first}" }
    }

    /** What an agent asks to run with. Empty model means the conversation's own. */
    fun policy(name: String?): AgentPolicy? {
        val (_, agent) = find(name) ?: return null
        return AgentPolicy(model = agent.model, tools = agent.tools)
    }

    companion object {
        const val SERVER = SkillFiles.SERVER
        const val TOOL = "run_agent"

        fun qualifiedName(): String = ToolBridge.qualified(SERVER, TOOL)

        /**
         * The one tool, with the installed agents named in it.
         *
         * The description carries the list because the model picks by name; the schema makes the
         * request a required second half, so an agent is never asked to work on nothing.
         */
        fun declaration(catalog: String): McpTool = McpTool(
            name = TOOL,
            description = "Run one of the installed agents: it works in its own context, on the " +
                "request you give it, and only its answer comes back. It cannot see this " +
                "conversation, so put everything it needs into the request. The agents are:\n" +
                catalog.ifBlank { "(none installed)" },
            inputSchema = """{"type":"object","properties":{""" +
                """"agent":{"type":"string","description":"the agent's name, as the list gives it"},""" +
                """"request":{"type":"string","description":"the whole job, complete enough to stand alone"}},""" +
                """"required":["agent","request"]}""",
            readOnly = true
        )
    }
}

/** An agent's own instructions about the model and the tools it asks for. */
data class AgentPolicy(
    val model: String = "",
    val tools: List<String> = emptyList()
)
