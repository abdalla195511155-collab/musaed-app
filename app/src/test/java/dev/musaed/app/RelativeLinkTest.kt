package dev.musaed.app

import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.InstallRecord
import dev.musaed.app.data.extensions.PluginSkill
import dev.musaed.app.data.extensions.RelativeLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A link inside a skill points at a file the same way a link in a folder does.
 *
 * Every SKILL.md in the reference plugins opens with `[CONNECTORS.md](../../CONNECTORS.md)`, and
 * the file tool refuses `..` - correctly, because a path that can climb can climb out. The link is
 * resolved where the file sits and written into the body as the path the tool takes, and a link
 * that would leave the component stays unreadable instead of being followed.
 */
class RelativeLinkTest {

    private val journalEntry = """# Journal entry

> If you see unfamiliar placeholders or need to check which tools are connected, see [CONNECTORS.md](../../CONNECTORS.md).

1. Read the [chart of accounts](references/chart.md).
"""

    private val escaping = """# Something

See [the whole disk](../../../etc/passwd) and [the web](https://example.com/x).
"""

    private fun record(name: String, vararg paths: String): InstallRecord = InstallRecord(
        id = "rec-$name",
        name = name,
        description = name,
        type = "plugin",
        runtime = "skills",
        source = "https://github.com/anthropics/knowledge-work-plugins",
        commit = "ac1fedc",
        skills = paths.map { path ->
            PluginSkill(
                name = path.substringBeforeLast('/').substringAfterLast('/'),
                description = "",
                folder = path.substringBeforeLast('/'),
                entryPath = "$name/$path"
            )
        }
    )

    @Test
    fun `a link is resolved where the file sits`() {
        assertEquals(
            "../../CONNECTORS.md from a skill's own folder is the component's root",
            "CONNECTORS.md",
            RelativeLinks.resolve("../../CONNECTORS.md", "skills/journal-entry/SKILL.md")
        )
        assertEquals(
            "a sibling file stays a sibling",
            "skills/journal-entry/references/chart.md",
            RelativeLinks.resolve("references/chart.md", "skills/journal-entry/SKILL.md")
        )
        assertNull(
            "one level too far is not resolved, it is refused",
            RelativeLinks.resolve("../../../etc/passwd", "skills/journal-entry/SKILL.md")
        )
        assertNull(
            "an absolute path is not the plugin's to name",
            RelativeLinks.resolve("/etc/passwd", "skills/journal-entry/SKILL.md")
        )
        assertNull("nor is a web address", RelativeLinks.resolve("https://example.com/x", "a/SKILL.md"))
    }

    @Test
    fun `the body carries the path the file tool takes`() {
        val finance = record("finance", "skills/journal-entry/SKILL.md")
        val skills = ExtensionSkills(
            records = { listOf(finance) },
            readFile = { _, path -> if (path.endsWith("journal-entry/SKILL.md")) journalEntry else null }
        )
        val body = skills.body(finance.id, "finance/skills/journal-entry/SKILL.md")!!

        assertTrue(
            "the two levels up are gone and the component is in front: $body",
            body.contains("](finance/CONNECTORS.md)")
        )
        assertTrue(
            "and a sibling keeps its place",
            body.contains("](finance/skills/journal-entry/references/chart.md)")
        )
        assertFalse("nothing is left for the tool to refuse", body.contains("](../../"))
    }

    @Test
    fun `a link that leaves the component is marked, not followed`() {
        val product = record("product-management", "skills/write-spec/SKILL.md")
        val skills = ExtensionSkills(
            records = { listOf(product) },
            readFile = { _, _ -> escaping }
        )
        val body = skills.body(product.id, "product-management/skills/write-spec/SKILL.md")!!

        assertTrue(
            "the escape is said in words next to the link: $body",
            body.contains("](../../../etc/passwd (outside this component, so it cannot be read)")
        )
        assertTrue("a web address is left alone", body.contains("](https://example.com/x)"))
    }

    @Test
    fun `the file tool moves inside a component but never out of it`() {
        val files = mapOf(
            "product-management/skills/write-spec/SKILL.md" to "# Write spec\n",
            "product-management/CONNECTORS.md" to "# Connectors\n"
        )
        val product = record("product-management", "skills/write-spec/SKILL.md")
        val skills = ExtensionSkills(
            records = { listOf(product) },
            readFile = { _, path -> files[path] }
        )

        assertEquals(
            "a path that steps sideways inside the component still finds the file",
            "# Write spec\n",
            skills.readNamedFile("product-management/skills/write-spec/../write-spec/SKILL.md")
        )
        assertEquals(
            "and the component's own file is reachable",
            "# Connectors\n",
            skills.readNamedFile("product-management/CONNECTORS.md")
        )
        assertNull(
            "a path that climbs out of the component is not",
            skills.readNamedFile("product-management/../../etc/passwd")
        )
        assertNull(
            "nor is one that climbs and comes back",
            skills.readNamedFile("product-management/../product-management/CONNECTORS.md")
        )
    }
}
