package dev.musaed.app

import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.ExtensionAgents
import dev.musaed.app.data.extensions.ExtensionCommands
import dev.musaed.app.data.extensions.InstallRecord
import dev.musaed.app.data.extensions.PluginAgent
import dev.musaed.app.data.extensions.PluginCommand
import dev.musaed.app.data.extensions.TreeFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A Claude plugin's commands and agents, from the tree to the two places they are used.
 *
 * The rules being held here are the ones the review screen and the model depend on: a command is a
 * file with front matter and a body, its arguments land where its body asks for them, an agent is
 * named with one line about what it does, and the install budget can never take a skill away to
 * make room for a command.
 */
class CommandsAndAgentsTest {

    private val manifest = """
        {"name":"demo","description":"a demo plugin","version":"1.0.0"}
    """.trimIndent()

    private val skill = """
        ---
        name: reconcile
        description: Reconcile two ledgers
        ---
        Do the reconciliation.
    """.trimIndent()

    private val command = """
        ---
        description: Summarise a channel
        argument-hint: "<channel>"
        allowed-tools: Read, Grep
        ---
        Summarise ${'$'}ARGUMENTS for ${'$'}1 and ${'$'}2.
    """.trimIndent()

    private val agent = """
        ---
        name: quality-assurance
        description: >
          Checks content against the brand standards before it is shown.
        tools: Read, Grep
        model: fast-model
        ---
        You check content. Reply with what is wrong.
    """.trimIndent()

    private fun files(vararg extra: Pair<String, String>): List<TreeFile> {
        val base = listOf(
            "demo/.claude-plugin/plugin.json" to manifest,
            "demo/skills/reconcile/SKILL.md" to skill,
            "demo/commands/summarise.md" to command,
            "demo/agents/qa.md" to agent
        )
        return (base + extra.toList()).map { (path, text) ->
            TreeFile(path, text.toByteArray(Charsets.UTF_8).size.toLong(), "sha-$path")
        }
    }

    private fun plugin() = ClaudePluginReader.parsePlugin(manifest)!!

    @Test
    fun `the scan finds the commands and the agents beside the skills`() {
        val scan = ClaudePluginReader.scan(files(), root = "demo", plugin = plugin(), connectors = emptyList())
        assertEquals(1, scan.skills.size)
        assertEquals(listOf("summarise"), scan.commands.map { it.name })
        assertEquals(listOf("qa"), scan.agents.map { it.name })
        assertEquals("demo/commands/summarise.md", scan.commands.single().entryPath)
        assertEquals("demo/agents/qa.md", scan.agents.single().entryPath)
    }

    @Test
    fun `a command's own front matter names it and says what to type`() {
        val scan = ClaudePluginReader.scan(files(), root = "demo", plugin = plugin(), connectors = emptyList())
        // The reader is handed the text it will install, so the refinement is fed the real files.
        val texts = mapOf(
            "demo/commands/summarise.md" to command,
            "demo/agents/qa.md" to agent
        )
        val commands = ClaudePluginReader.refineCommands(scan.commands, texts)
        assertEquals("Summarise a channel", commands.single().description)
        assertEquals("<channel>", commands.single().argumentHint)
        assertEquals(listOf("Read", "Grep"), commands.single().allowedTools)

        val agents = ClaudePluginReader.refineAgents(scan.agents, texts)
        val qa = agents.single()
        assertEquals("quality-assurance", qa.name)
        assertTrue("the folded description is kept: ${qa.description}", qa.description.contains("brand standards"))
        assertEquals(listOf("Read", "Grep"), qa.tools)
        assertEquals("fast-model", qa.model)
    }

    @Test
    fun `the install budget takes a command before it takes a skill`() {
        // Two slots: the skill and one of the two others. The skill has to be the one that stays.
        val scan = ClaudePluginReader.scan(
            files(), root = "demo", plugin = plugin(), connectors = emptyList(), maxFiles = 2
        )
        val kept = scan.files.map { it.path }
        assertTrue("the skill is in the install: $kept", "demo/skills/reconcile/SKILL.md" in kept)
        assertEquals(2, kept.size)
    }

    @Test
    fun `arguments land where the body asks for them`() {
        val body = "Summarise ${'$'}ARGUMENTS for ${'$'}1 and ${'$'}2."
        val filled = ExtensionCommands.substitute(body, "  alpha beta gamma ")
        assertEquals("Summarise alpha beta gamma for alpha and beta.", filled)
    }

    @Test
    fun `a missing argument keeps its placeholder instead of reading as a value`() {
        val filled = ExtensionCommands.substitute("do ${'$'}1 then ${'$'}2", "only")
        assertEquals("do only then ${'$'}2", filled)
    }

    @Test
    fun `the agent list names each agent in one line, and the tool carries the list`() {
        val record = InstallRecord(
            id = "demo",
            name = "demo",
            type = "plugin",
            runtime = "data",
            source = "anthropics/demo",
            commit = "abc",
            agents = listOf(
                PluginAgent(
                    name = "quality-assurance",
                    description = "Checks content against the brand standards before it is shown.\nSecond line.",
                    entryPath = "demo/agents/qa.md"
                ),
                PluginAgent(name = "document-analysis", description = "", entryPath = "demo/agents/da.md")
            )
        )
        val agents = ExtensionAgents(records = { listOf(record) })
        val catalog = agents.catalog()
        assertTrue(catalog, catalog.contains("- quality-assurance: Checks content against the brand standards before it is shown."))
        assertTrue(catalog, catalog.contains("- document-analysis"))
        assertFalse("the second line is not a second entry", catalog.contains("Second line."))

        val tool = ExtensionAgents.declaration(catalog)
        assertEquals("run_agent", tool.name)
        assertTrue("the model reads the list from the tool itself", tool.description.contains("quality-assurance"))
    }

    @Test
    fun `a command is found by its name and by its component's name`() {
        val record = InstallRecord(
            id = "demo",
            name = "demo",
            type = "plugin",
            runtime = "data",
            source = "anthropics/demo",
            commit = "abc",
            commands = listOf(
                PluginCommand(
                    name = "summarise",
                    description = "Summarise a channel",
                    entryPath = "demo/commands/summarise.md"
                )
            )
        )
        val commands = ExtensionCommands(records = { listOf(record) }, readFile = { _, _ -> command })
        assertNotNull(commands.find("summarise"))
        assertNotNull(commands.find("demo:summarise"))
        assertNull(commands.find("nothing"))
        assertEquals("Summarise a channel", commands.find("summarise")!!.second.description)
    }
}
