package dev.musaed.app.data.extensions

import dev.musaed.app.data.McpTool
import dev.musaed.app.data.SkillFiles
import dev.musaed.app.data.ToolBridge

/**
 * A skill that asks to run in its own context, offered to the model as a tool.
 *
 * Claude's `context: fork` runs a skill away from the conversation: its own instructions, its own
 * request, and only the result comes back. Musaed has one conversation, so the boundary has to be
 * built rather than assumed. It is built here as a tool call - the model asks for the skill with a
 * request, a nested completion runs with nothing but the skill's own body and that request, and one
 * result returns to the conversation.
 *
 * The limits are part of the design, not accidents: the nested run is offered no tools, so it cannot
 * call this tool and nest again (depth is one), and it cannot see the conversation unless the caller
 * puts what it needs into the request.
 */
object ForkedSkill {

    const val SERVER = SkillFiles.SERVER
    const val TOOL = "run_skill"

    val declaration = McpTool(
        name = TOOL,
        description = "Run an installed skill that works in its own context. Give the skill's name " +
            "and the request it should work on; only its answer comes back. It cannot see this " +
            "conversation, so put anything it needs into the request. Use this when a skill is " +
            "built to be handed one whole job - a document to review, a report to write - and the " +
            "answer is what you need; when you only need to know what the skill says, read_addon_skill " +
            "or read_skill_file is the cheaper call, and a skill that is not forked is read, not run.",
        inputSchema = """{"type":"object","properties":{""" +
            """"skill":{"type":"string","description":"the skill's name, as the skill list gives it"},""" +
            """"request":{"type":"string","description":"what to do, complete enough to stand alone"}},""" +
            """"required":["skill","request"]}""",
        readOnly = true
    )

    fun qualifiedName(): String = ToolBridge.qualified(SERVER, TOOL)
}
