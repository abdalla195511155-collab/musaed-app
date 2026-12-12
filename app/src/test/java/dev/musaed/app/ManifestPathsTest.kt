package dev.musaed.app

import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.TreeFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A manifest can say where its components live, and the scan has to believe it.
 *
 * Claude's manifest reference allows `skills`, `commands`, `agents`, `hooks` and `mcpServers` to be
 * paths rather than the default folders. Musaed scanned the default folders only, so a plugin that
 * declared its skills somewhere else installed with none - an install that looked complete and
 * brought nothing.
 *
 * A declared path is relative to the plugin, so `../shared/skills` is a real thing to say. It is
 * resolved inside the repository and refused the moment it would climb out of it.
 */
class ManifestPathsTest {

    private fun file(path: String) = TreeFile(path = path, bytes = 10, sha = "0")

    private val manifest = """{
      "name": "custom",
      "skills": "./components/skills",
      "commands": ["../shared/commands"],
      "mcpServers": "./config/servers.json"
    }"""

    private val tree = listOf(
        file("plugins/custom/.claude-plugin/plugin.json"),
        file("plugins/custom/components/skills/writing/SKILL.md"),
        file("plugins/custom/components/skills/writing/references/words.md"),
        file("plugins/custom/config/servers.json"),
        file("shared/commands/brief.md"),
        file("plugins/other/skills/unrelated/SKILL.md")
    )

    @Test
    fun `declared paths are read from the manifest, string or list`() {
        val plugin = ClaudePluginReader.parsePlugin(manifest)!!
        assertEquals(listOf("./components/skills"), plugin.declared["skills"])
        assertEquals(listOf("../shared/commands"), plugin.declared["commands"])
        assertEquals(listOf("./config/servers.json"), plugin.declared["mcpServers"])
    }

    @Test
    fun `a skill declared outside the default folder is found`() {
        val plugin = ClaudePluginReader.parsePlugin(manifest)!!
        val scan = ClaudePluginReader.scan(
            files = tree,
            root = "plugins/custom",
            plugin = plugin,
            connectors = emptyList()
        )
        assertEquals(
            "the declared folder is where its skills are: ${scan.skills.map { it.entryPath }}",
            listOf("plugins/custom/components/skills/writing/SKILL.md"),
            scan.skills.map { it.entryPath }
        )
        assertTrue(
            "and the file next to it comes with it",
            scan.skills.single().resources.contains("plugins/custom/components/skills/writing/references/words.md")
        )
    }

    @Test
    fun `a component written inside the manifest is counted, not ignored`() {
        val inline = """{
          "name": "inline",
          "commands": {"brief": {"description": "write a brief"}, "review": {"description": "review"}},
          "agents": [{"name": "researcher"}]
        }"""
        val plugin = ClaudePluginReader.parsePlugin(inline)!!
        assertEquals("two commands written in the manifest", 2, plugin.inline["commands"])
        assertEquals("one agent", 1, plugin.inline["agents"])
        assertTrue(
            "and they are not mistaken for paths",
            plugin.declared["commands"].orEmpty().isEmpty()
        )
    }

    @Test
    fun `a declared path that climbs out of the repository is refused`() {
        val escaping = """{"name":"custom","skills":"../../../../etc"}"""
        val plugin = ClaudePluginReader.parsePlugin(escaping)!!
        val resolved = ClaudePluginReader.declaredPaths(
            root = "plugins/custom",
            declared = plugin.declared["skills"].orEmpty(),
            allPaths = tree.map { it.path }
        )
        assertTrue("nothing outside the tree is followed: $resolved", resolved.isEmpty())
    }

    @Test
    fun `a declared mcpServers path is read instead of the default descriptor`() {
        val plugin = ClaudePluginReader.parsePlugin(manifest)!!
        val scan = ClaudePluginReader.scan(
            files = tree,
            root = "plugins/custom",
            plugin = plugin,
            connectors = emptyList()
        )
        assertTrue(
            "the manifest's own descriptor is the one the install will read",
            scan.files.any { it.path == "plugins/custom/config/servers.json" }
        )
    }
}
