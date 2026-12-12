package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.ComponentRuntime
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.ExtensionSource
import dev.musaed.app.data.extensions.ExtensionStore
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.PluginSkill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `defaultEnabled` is the plugin's own answer to "should I start switched on".
 *
 * Claude installs a plugin enabled or disabled as its manifest declares. Musaed installed
 * everything enabled, which is wrong twice: a plugin that asked to start off was switched on, and
 * the half that matters - its skills reached the model's catalog - meant "disabled" would have been
 * a label rather than a state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DefaultEnabledTest {

    private val offByDefault = """{"name":"quiet","displayName":"Quiet","defaultEnabled":false}"""
    private val onByDefault = """{"name":"loud","displayName":"Loud"}"""

    private lateinit var store: ExtensionStore

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        store = ExtensionStore(app.filesDir)
    }

    private fun plan(manifest: String, name: String): InstallPlan {
        val plugin = ClaudePluginReader.parsePlugin(manifest)!!
        return InstallPlan(
            source = ExtensionSource(owner = "anthropics", repo = "knowledge-work-plugins", path = name),
            commit = "ac1fedc",
            kind = ComponentKind.PLUGIN,
            runtime = ComponentRuntime.PROMPT,
            name = plugin.name,
            displayName = plugin.displayName,
            defaultEnabled = plugin.defaultEnabled,
            files = listOf(
                dev.musaed.app.data.extensions.PlannedFile(
                    path = "${plugin.name}/.claude-plugin/plugin.json",
                    bytes = manifest.toByteArray().size.toLong(),
                    sha256 = "0".repeat(64),
                    text = manifest,
                    role = "manifest"
                )
            ),
            skills = listOf(
                PluginSkill(
                    name = "$name-skill",
                    description = "a skill",
                    folder = "skills/$name-skill",
                    entryPath = "${plugin.name}/skills/$name-skill/SKILL.md"
                )
            )
        )
    }

    @Test
    fun `a plugin that asks to start off is installed off, and its skills are not in the catalog`() {
        val record = store.install(plan(offByDefault, "quiet"))
        assertFalse("the manifest's default is followed, not overridden", record.enabled)

        val skills = ExtensionSkills(
            records = { store.records.value },
            readFile = { _, _ -> "# a skill\n" }
        )
        assertFalse(
            "a disabled plugin's skills must not reach the model: ${skills.catalog()}",
            skills.catalog().contains("quiet-skill")
        )
        assertTrue("and nothing of it is offered at all", skills.enabled().isEmpty())

        store.setEnabled(record.id, true)
        assertTrue(
            "turning it on is what puts its skills in front of the model",
            skills.catalog().contains("quiet-skill")
        )
    }

    @Test
    fun `a plugin that says nothing starts on`() {
        val record = store.install(plan(onByDefault, "loud"))
        assertTrue("absent means enabled, which is Claude's default", record.enabled)
        val skills = ExtensionSkills(
            records = { store.records.value },
            readFile = { _, _ -> "# a skill\n" }
        )
        assertTrue(skills.catalog().contains("loud-skill"))
    }

    @Test
    fun `a reinstall does not switch a plugin the user turned off back on`() {
        val first = store.install(plan(offByDefault, "quiet"))
        store.setEnabled(first.id, true)
        val again = store.install(plan(offByDefault, "quiet"))
        assertTrue(
            "the user's choice outranks the manifest on a reinstall",
            again.enabled
        )
        assertEquals("and it is still the same component", first.id, again.id)
    }
}
