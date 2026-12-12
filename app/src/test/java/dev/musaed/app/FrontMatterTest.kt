package dev.musaed.app

import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.FrontMatter
import dev.musaed.app.data.extensions.PluginSkill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A plugin's front matter is YAML, and the description is what the model chooses a skill by.
 *
 * The reference plugins use `description: >` and `description: |` across several lines, quoted
 * values, and lists under a key. A one-line reader turns those into a truncated sentence or a bare
 * `>`, which is the worst thing to get wrong: it is the only thing the model picks by.
 *
 * The front matter below is copied from the reference repository.
 */
class FrontMatterTest {

    private val folded = """---
name: discover-brand
description: >
  This skill orchestrates autonomous discovery of brand materials across enterprise
  platforms (Notion, Confluence, Google Drive, Box, SharePoint, Figma, Gong, Granola, Slack).
  It should be used when the user asks to "discover brand materials",
  "find brand documents", "search for brand guidelines".
---

# Discover brand
"""

    private val literal = """---
name: zoom-mcp/whiteboard
description: |
  Guidance for the bundled Zoom Whiteboard MCP connector. Use for Whiteboard MCP auth,
  endpoints, ID mapping, and tool workflows such as list_whiteboards and get_a_whiteboard.
  Prefer this skill when the request is specifically about Whiteboard MCP rather than general Zoom MCP.
user-invocable: false
triggers:
  - "whiteboard mcp"
  - "zoom whiteboard mcp"
---

# Whiteboard
"""

    private val quoted = """---
name: prospect
description: "Full ICP-to-leads pipeline. Describe your ideal customer in plain English and get a ranked table."
user-invocable: true
argument-hint: "[describe your ideal customer]"
---

# Prospect
"""

    private val nested = """---
name: sample
description: A one-line description.
metadata:
  author: someone
  version: 2
---

# Sample
"""

    private val noDescription = """---
name: sample
---

# Reconciliation

Compare the GL balance to the subledger and list the reconciling items.
"""

    @Test
    fun `a folded description becomes one sentence, not a chevron`() {
        val meta = FrontMatter.parse(folded)
        val description = meta.getValue("description")
        assertFalse("no literal marker survives: $description", description.startsWith(">"))
        assertFalse("and it is not several lines", description.contains("\n"))
        assertTrue(
            "the whole sentence is there: $description",
            description.contains("It should be used when the user asks to \"discover brand materials\"")
        )
        assertEquals("discover-brand", meta["name"])
    }

    @Test
    fun `a literal description keeps its own line breaks`() {
        val meta = FrontMatter.parse(literal)
        val description = meta.getValue("description")
        assertEquals("three lines, as the file wrote them", 3, description.lines().size)
        assertTrue(description.startsWith("Guidance for the bundled Zoom Whiteboard MCP connector."))
        assertEquals(
            "a name with a slash in it is a name, not a path",
            "zoom-mcp/whiteboard",
            meta["name"]
        )
    }

    @Test
    fun `a list under a key stays under it`() {
        val meta = FrontMatter.parse(literal)
        assertEquals(
            "the two triggers are that key's value",
            "whiteboard mcp, zoom whiteboard mcp",
            meta["triggers"]
        )
        assertFalse(
            "and a list item never becomes a key of its own",
            meta.containsKey("whiteboard mcp")
        )
        assertEquals("false", meta["user-invocable"])
    }

    @Test
    fun `quoted values lose their quotes`() {
        val meta = FrontMatter.parse(quoted)
        assertFalse(meta.getValue("description").startsWith("\""))
        assertTrue(meta.getValue("description").endsWith("ranked table."))
        assertEquals("[describe your ideal customer]", meta["argument-hint"])
    }

    @Test
    fun `a nested key belongs to its parent`() {
        val meta = FrontMatter.parse(nested)
        assertEquals("A one-line description.", meta["description"])
        assertEquals("author: someone version: 2", meta["metadata"])
        assertFalse("the nested keys are not top-level", meta.containsKey("author"))
    }

    @Test
    fun `a skill with no description is described by its first real line`() {
        val meta = FrontMatter.parse(noDescription)
        assertFalse(meta.containsKey("description"))
        assertEquals(
            "the heading names it again; the sentence under it says what it does",
            "Compare the GL balance to the subledger and list the reconciling items.",
            FrontMatter.firstLine(noDescription)
        )

        val refined = ClaudePluginReader.refineSkills(
            listOf(
                PluginSkill(
                    name = "sample",
                    description = "",
                    folder = "skills/sample",
                    entryPath = "finance/skills/sample/SKILL.md"
                )
            ),
            mapOf("finance/skills/sample/SKILL.md" to noDescription)
        ).single()
        assertEquals(
            "and the importer uses that line rather than the plugin's own description",
            "Compare the GL balance to the subledger and list the reconciling items.",
            refined.description
        )
    }
}
