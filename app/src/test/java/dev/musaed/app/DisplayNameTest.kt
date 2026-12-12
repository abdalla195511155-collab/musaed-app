package dev.musaed.app

import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.ComponentRuntime
import dev.musaed.app.data.extensions.ExtensionSource
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.InstallRecord
import dev.musaed.app.data.extensions.shownName
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `displayName` is what a plugin calls itself in a menu, and it is not the folder it lives in.
 *
 * Claude shows `displayName` when the manifest has one. Musaed parsed the manifest and dropped it,
 * so a plugin named "Knowledge Work Plugins: Finance" in its own manifest appeared as `finance` -
 * the folder - in the library and on the review screen.
 *
 * The folder name stays the identity: it is what the model writes in a path, and changing it would
 * break every installed file. Only what a person reads changes.
 */
class DisplayNameTest {

    private val manifest = """{
      "name": "finance",
      "displayName": "Finance",
      "version": "1.2.0",
      "description": "Finance workflows for the knowledge-work plugins."
    }"""

    private fun plan(name: String, displayName: String) = InstallPlan(
        source = ExtensionSource(owner = "anthropics", repo = "knowledge-work-plugins", path = "finance"),
        commit = "ac1fedc",
        kind = ComponentKind.PLUGIN,
        runtime = ComponentRuntime.PROMPT,
        name = name,
        displayName = displayName
    )

    @Test
    fun `homepage and keywords are kept, not parsed and dropped`() {
        val plugin = ClaudePluginReader.parsePlugin(
            """{"name":"finance","homepage":"https://example.invalid/finance",
               "keywords":["finance","accounting","closing"]}"""
        )!!
        assertEquals("https://example.invalid/finance", plugin.homepage)
        assertEquals(listOf("finance", "accounting", "closing"), plugin.keywords)

        val carried = plan(name = "finance", displayName = "Finance").copy(
            homepage = plugin.homepage,
            keywords = plugin.keywords
        )
        assertEquals("the plan carries them to the review", plugin.homepage, carried.homepage)
        assertEquals(plugin.keywords, carried.keywords)

        val record = InstallRecord(
            id = "rec-1",
            name = "finance",
            homepage = carried.homepage,
            keywords = carried.keywords,
            type = "plugin",
            runtime = "skills",
            source = "https://github.com/anthropics/knowledge-work-plugins",
            commit = "ac1fedc"
        )
        assertEquals("and the record keeps them after the install", plugin.homepage, record.homepage)
        assertEquals(plugin.keywords, record.keywords)
    }

    @Test
    fun `the manifest's own name is read`() {
        val plugin = ClaudePluginReader.parsePlugin(manifest)!!
        assertEquals("finance", plugin.name)
        assertEquals("Finance", plugin.displayName)
    }

    @Test
    fun `a plugin with no display name keeps its folder name`() {
        val plugin = ClaudePluginReader.parsePlugin("""{"name":"finance","version":"1.0.0"}""")!!
        assertEquals("", plugin.displayName)
        assertEquals(
            "nothing is invented for a manifest that does not say",
            "finance",
            plugin.name
        )
    }

    @Test
    fun `what a person reads is the display name, and the identity does not change`() {
        val shown = plan(name = "finance", displayName = "Finance")
        assertEquals("Finance", shown.shownName())
        assertEquals(
            "the folder is still the identity, because every installed path starts with it",
            "finance",
            shown.name
        )

        val quiet = plan(name = "finance", displayName = "")
        assertEquals("finance", quiet.shownName())

        val record = InstallRecord(
            id = "rec-1",
            name = "finance",
            displayName = "Finance",
            type = "plugin",
            runtime = "skills",
            source = "https://github.com/anthropics/knowledge-work-plugins",
            commit = "ac1fedc"
        )
        assertEquals("Finance", record.shownName())
        assertEquals("finance", record.name)
    }
}
