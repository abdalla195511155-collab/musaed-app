package dev.musaed.app

import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.InstallRecord
import dev.musaed.app.data.extensions.PluginSkill
import dev.musaed.app.data.extensions.userConfigLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `userConfig` is what a plugin expects a person to tell it, and it has to reach the model as a
 * value or as a plain gap - never as a placeholder that reads like content.
 *
 * Claude prompts for these at install and substitutes `${user_config.KEY}` wherever it appears.
 * Musaed parsed the manifest and dropped them, so a skill that said "write to
 * ${user_config.workspace}" asked the model to write to a string that means nothing.
 *
 * The app does not collect them yet. What it can do honestly is name them on the review before the
 * install, use a declared default, and say plainly when a value is missing.
 */
class UserConfigTest {

    private val manifest = """{
      "name": "reporter",
      "userConfig": {
        "workspace": {"description": "which workspace to write into", "type": "string", "default": "finance"},
        "endpoint": {"description": "the reporting endpoint", "type": "string", "required": true},
        "note": {"description": "a line to print", "type": "string"}
      }
    }"""

    private val body = """# Reporter

Write the summary into ${'$'}{user_config.workspace}.
Send it to ${'$'}{user_config.endpoint}.
"""

    @Test
    fun `the manifest's fields are read in the order it declares them`() {
        val plugin = ClaudePluginReader.parsePlugin(manifest)!!
        assertEquals(listOf("workspace", "endpoint", "note"), plugin.userConfig.map { it.key })
        assertTrue("a declared default is known", plugin.userConfig.first { it.key == "workspace" }.hasDefault)
        assertTrue("and a required one is known", plugin.userConfig.first { it.key == "endpoint" }.required)
        assertEquals(
            "the description is what the person will be told",
            "the reporting endpoint",
            plugin.userConfig.first { it.key == "endpoint" }.description
        )
    }

    @Test
    fun `the review names them before the install, and says which are not collected`() {
        val plan = InstallPlan(
            source = dev.musaed.app.data.extensions.ExtensionSource(
                owner = "anthropics",
                repo = "knowledge-work-plugins",
                path = "reporter"
            ),
            commit = "ac1fedc",
            kind = dev.musaed.app.data.extensions.ComponentKind.PLUGIN,
            runtime = dev.musaed.app.data.extensions.ComponentRuntime.PROMPT,
            name = "reporter",
            userConfig = ClaudePluginReader.parsePlugin(manifest)!!.userConfig
        )
        val lines = plan.userConfigLines()
        assertTrue("the default is named: $lines", lines.any { it.contains("workspace") && it.contains("finance") })
        assertTrue(
            "and a required value with no default is said plainly: $lines",
            lines.any { it.contains("endpoint") && it.contains("مش بيتسأل لسه") }
        )
    }

    @Test
    fun `a value with a default reaches the model, and a missing one says so`() {
        val plugin = ClaudePluginReader.parsePlugin(manifest)!!
        val record = InstallRecord(
            id = "rec-1",
            name = "reporter",
            type = "plugin",
            runtime = "skills",
            source = "https://github.com/anthropics/knowledge-work-plugins",
            commit = "ac1fedc",
            userConfig = plugin.userConfig,
            skills = listOf(
                PluginSkill(
                    name = "reporter",
                    description = "",
                    folder = "skills/reporter",
                    entryPath = "reporter/skills/reporter/SKILL.md"
                )
            )
        )
        val skills = ExtensionSkills(
            records = { listOf(record) },
            readFile = { _, _ -> body }
        )
        val read = skills.body(record.id, "reporter/skills/reporter/SKILL.md")!!

        assertTrue("the declared default is used: $read", read.contains("into finance."))
        assertTrue(
            "and the missing one is named as missing rather than left as a placeholder: $read",
            read.contains("غير مضبوط (endpoint)")
        )
        assertFalse("nothing of the placeholder survives", read.contains("user_config"))
    }

    @Test
    fun `a key the manifest never declared is still said to be missing`() {
        val plugin = ClaudePluginReader.parsePlugin(manifest)!!
        val record = InstallRecord(
            id = "rec-2",
            name = "reporter",
            type = "plugin",
            runtime = "skills",
            source = "https://github.com/anthropics/knowledge-work-plugins",
            commit = "ac1fedc",
            userConfig = plugin.userConfig,
            skills = listOf(
                PluginSkill(
                    name = "reporter",
                    description = "",
                    folder = "skills/reporter",
                    entryPath = "reporter/skills/reporter/SKILL.md"
                )
            )
        )
        val skills = ExtensionSkills(
            records = { listOf(record) },
            readFile = { _, _ -> "Read from ${'$'}{user_config.archive_folder}." }
        )
        val read = skills.body(record.id, "reporter/skills/reporter/SKILL.md")!!

        assertTrue("the undeclared key is named: $read", read.contains("غير مضبوط (archive_folder)"))
        assertFalse("and no placeholder is left: $read", read.contains("user_config"))
    }
}
