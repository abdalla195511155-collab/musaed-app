package dev.musaed.app

import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.InstallRecord
import dev.musaed.app.data.extensions.PluginSkill
import dev.musaed.app.data.extensions.UserConfigField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `${CLAUDE_PLUGIN_ROOT}` is the folder the plugin is installed in.
 *
 * A plugin's files use it to point at their own scripts and references, so a model handed the
 * literal placeholder builds a path that leads nowhere. The installed folder is what it means
 * here, and two different plugins prove it is not one name's special case.
 */
class PluginRootSubstitutionTest {

    private fun record(name: String, userConfig: List<UserConfigField> = emptyList()) = InstallRecord(
        id = "rec-$name",
        name = name,
        type = "plugin",
        runtime = "skills",
        source = "https://github.com/anthropics/knowledge-work-plugins",
        commit = "ac1fedc",
        userConfig = userConfig,
        skills = listOf(
            PluginSkill(
                name = name,
                description = "",
                folder = "skills/$name",
                entryPath = "$name/skills/$name/SKILL.md"
            )
        )
    )

    private fun read(record: InstallRecord, body: String): String {
        val skills = ExtensionSkills(records = { listOf(record) }, readFile = { _, _ -> body })
        return skills.body(record.id, "${record.name}/skills/${record.name}/SKILL.md")!!
    }

    @Test
    fun `the placeholder becomes the installed folder, for any plugin`() {
        for (name in listOf("finance", "brand-voice")) {
            val body = "Run ${'$'}{CLAUDE_PLUGIN_ROOT}/scripts/report.py from here."
            val text = read(record(name), body)
            assertTrue("$name: $text", text.contains("Run $name/scripts/report.py"))
            assertFalse("$name: no placeholder left: $text", text.contains("CLAUDE_PLUGIN_ROOT"))
        }
    }

    @Test
    fun `a file that names both placeholders gets both, and neither is left as text`() {
        val config = listOf(UserConfigField(key = "workspace", default = "finance"))
        val body = "Read ${'$'}{CLAUDE_PLUGIN_ROOT}/refs/table.md, then write into ${'$'}{user_config.workspace}."
        val text = read(record("reporter", config), body)

        assertEquals(
            "both are values the model can act on: $text",
            "Read reporter/refs/table.md, then write into finance.",
            text.trim()
        )
    }

    @Test
    fun `a skill with no placeholder is handed over as the plugin wrote it`() {
        val body = "# Reporter\n\nWrite the summary.\n"
        assertEquals(body, read(record("reporter"), body))
    }
}
