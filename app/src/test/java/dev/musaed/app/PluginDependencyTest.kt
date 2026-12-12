package dev.musaed.app

import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.ComponentRuntime
import dev.musaed.app.data.extensions.ExtensionSource
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.PluginDependency
import dev.musaed.app.data.extensions.dependencyLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `dependencies` is the list of plugins another plugin says it needs to work.
 *
 * A dependency the person does not have is the difference between a plugin that works and one
 * that half works, so the review has to name it before the install. All three shapes the manifest
 * allows are read: a bare name, `name@marketplace`, and an object.
 */
class PluginDependencyTest {

    private fun plan(vararg dependencies: PluginDependency) = InstallPlan(
        source = ExtensionSource(owner = "anthropics", repo = "knowledge-work-plugins", path = "reporter"),
        commit = "ac1fedc",
        kind = ComponentKind.PLUGIN,
        runtime = ComponentRuntime.PROMPT,
        name = "reporter",
        pluginDependencies = dependencies.toList()
    )

    @Test
    fun `all three shapes are read the same way`() {
        val manifest = """{
          "name": "reporter",
          "dependencies": ["secrets-vault", "audit@internal-tools", {"name": "charts", "marketplace": "acme", "version": "1.4.0"}]
        }"""
        val plugin = ClaudePluginReader.parsePlugin(manifest)!!
        assertEquals(
            listOf(
                PluginDependency(name = "secrets-vault"),
                PluginDependency(name = "audit", marketplace = "internal-tools"),
                PluginDependency(name = "charts", marketplace = "acme", version = "1.4.0")
            ),
            plugin.dependencies
        )
    }

    @Test
    fun `a dependency that is installed here is said to be there`() {
        val lines = plan(PluginDependency(name = "secrets-vault")).dependencyLines(setOf("secrets-vault", "charts"))
        assertEquals(1, lines.size)
        assertTrue("said to be installed: $lines", lines.first().contains("متسطّب عندك"))
    }

    @Test
    fun `a dependency that is not installed is said to break the plugin`() {
        val lines = plan(PluginDependency(name = "secrets-vault")).dependencyLines(setOf("charts"))
        assertEquals(1, lines.size)
        assertTrue("said to be missing: $lines", lines.first().contains("مش متسطّب"))
        assertTrue("and the consequence is stated: $lines", lines.first().contains("مش هتشتغل"))
    }

    @Test
    fun `a plugin with no dependencies says nothing about them`() {
        assertEquals(emptyList<String>(), plan().dependencyLines(setOf("anything")))
    }

    @Test
    fun `the marketplace is part of what is named, so two plugins of one name stay apart`() {
        val lines = plan(PluginDependency(name = "audit", marketplace = "internal-tools")).dependencyLines(emptySet())
        assertTrue("the source is named: $lines", lines.first().contains("audit@internal-tools"))
    }
}
