package dev.musaed.app.data.extensions

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * The Anthropic finance plugin, captured from the real repository
 * (anthropics/knowledge-work-plugins, commit ac1fedc). Nothing here is invented: the tree, the
 * sizes and the file contents are what GitHub returned.
 */
class ClaudePluginTest {

    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/fixtures/github/$name")!!
            .bufferedReader()
            .use { it.readText() }

    private fun contents(): Map<String, String> =
        Json.parseToJsonElement(fixture("finance-contents.json")).jsonObject
            .mapValues { (_, value) ->
                val obj = value as JsonObject
                String(
                    Base64.getMimeDecoder().decode(obj["content"]!!.jsonPrimitive.content),
                    Charsets.UTF_8
                )
            }

    private fun tree(): List<TreeFile> =
        Json.parseToJsonElement(fixture("tree-finance.json")).jsonObject["tree"]!!
            .let { it as kotlinx.serialization.json.JsonArray }
            .mapNotNull { it as? JsonObject }
            .map {
                TreeFile(
                    path = it["path"]!!.jsonPrimitive.content,
                    bytes = it["size"]!!.jsonPrimitive.content.toLong(),
                    sha = it["sha"]!!.jsonPrimitive.content
                )
            }

    private fun plugin() = ClaudePluginReader.parsePlugin(contents()["finance/.claude-plugin/plugin.json"]!!)!!

    private fun connectors() = ClaudePluginReader.parseMcpServers(contents()["finance/.mcp.json"]!!)

    @Test
    fun `plugin json is read with its claims`() {
        val plugin = plugin()
        assertEquals("finance", plugin.name)
        assertEquals("1.3.0", plugin.version)
        assertEquals("Anthropic", plugin.author)
        assertTrue(plugin.description.contains("finance"))
    }

    @Test
    fun `mcp json names every server and marks the unconfigured ones`() {
        val connectors = connectors()
        assertEquals(6, connectors.size)
        val configured = connectors.filter { it.configured }.map { it.name }.sorted()
        assertEquals(listOf("bigquery", "slack"), configured)
        assertEquals("bigquery.googleapis.com", connectors.first { it.name == "bigquery" }.host)
        assertEquals("mcp.slack.com", connectors.first { it.name == "slack" }.host)
        // Declared but with an empty url: shown, never installed as a working connector.
        assertEquals(4, connectors.count { !it.configured })
    }

    @Test
    fun `the scan counts come from the tree, not from the manifest`() {
        val scan = ClaudePluginReader.scan(tree(), "finance", plugin(), connectors())

        assertEquals(8, scan.skills.size)
        assertEquals(13, scan.files.size)
        assertEquals(3, scan.documentation.size)
        assertEquals(2, scan.configuredConnectors.size)
        assertEquals(4, scan.unconfiguredConnectors.size)
        assertTrue(scan.codeFiles.isEmpty())
        assertEquals(0, scan.skippedForSize)
        assertTrue(scan.totalBytes > 90_000)
    }

    @Test
    fun `every skill keeps its own folder and its own files`() {
        val scan = ClaudePluginReader.scan(tree(), "finance", plugin(), connectors())
        val audit = scan.skills.first { it.folder == "finance/skills/audit-support" }
        assertEquals("finance/skills/audit-support/SKILL.md", audit.entryPath)
        // Nothing else lives in that folder here, so nothing else is attached to it.
        assertTrue(audit.resources.isEmpty())

        val folders = scan.skills.map { it.folder }.toSet()
        assertEquals(8, folders.size)
        assertTrue(folders.all { it.startsWith("finance/skills/") })
    }

    @Test
    fun `a plugin root is found in the tree`() {
        val roots = ClaudePluginReader.pluginRoots(tree())
        assertEquals(listOf("finance"), roots)
        assertTrue(ClaudePluginReader.hasPlugin(tree(), "finance"))
        assertFalse(ClaudePluginReader.hasPlugin(tree(), "legal"))
    }

    @Test
    fun `the classifier recognises a claude plugin and says why`() {
        val detection = ComponentClassifier.classify(tree(), "finance")
        assertEquals(ComponentKind.PLUGIN, detection.kind)
        assertEquals(ComponentRuntime.PROMPT, detection.runtime)
        assertEquals("finance/.claude-plugin/plugin.json", detection.manifestPath)
        assertTrue(detection.reason.contains("Claude plugin"))
        assertTrue(detection.supported)
    }

    @Test
    fun `a plugin that ships scripts keeps them, and names them`() {
        val withScript = tree() + TreeFile("finance/skills/audit-support/scripts/run.py", 120, "abc")
        val scan = ClaudePluginReader.scan(withScript, "finance", plugin(), connectors())
        assertEquals(1, scan.codeFiles.size)
        assertTrue(scan.codeFiles.first().endsWith("run.py"))
        assertTrue(
            "the script is part of the skill it sits in, not dropped",
            scan.skills.first { it.folder.endsWith("audit-support") }
                .resources.any { it.endsWith("scripts/run.py") }
        )

        val detection = ComponentClassifier.classify(withScript, "finance")
        assertNotNull(detection)
        assertEquals(ComponentKind.PLUGIN, detection.kind)
        assertTrue("a plugin with scripts is supported", detection.supported)
    }

    @Test
    fun `the repository root offers its plugins instead of refusing the whole repo`() {
        val repoTree = tree() + listOf(
            TreeFile("legal/.claude-plugin/plugin.json", 300, "b"),
            TreeFile("legal/skills/review/SKILL.md", 900, "c"),
            TreeFile("README.md", 100, "d")
        )
        val roots = ClaudePluginReader.pluginRoots(repoTree)
        assertTrue(roots.contains("finance"))
        assertTrue(roots.contains("legal"))

        val found = ComponentClassifier.discover(repoTree).filter { it.supported }.map { it.root }
        assertTrue(found.contains("finance"))
        assertTrue(found.contains("legal"))
    }

    @Test
    fun `a skill front matter gives its name and description`() {
        val body = contents()["finance/skills/reconciliation/SKILL.md"]!!
        val meta = ClaudePluginReader.frontMatter(body)
        assertEquals("reconciliation", meta["name"])
        assertTrue(meta["description"]!!.isNotBlank())
    }
}
