package dev.musaed.app

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.ComponentRuntime
import dev.musaed.app.data.extensions.ExtensionSource
import dev.musaed.app.data.extensions.Hashing
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.PlannedFile
import dev.musaed.app.data.extensions.TreeFile
import dev.musaed.app.data.extensions.commandLines
import dev.musaed.app.ui.extensions.ReviewContent
import dev.musaed.app.ui.theme.MusaedTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The review of a real plugin, on the device, with the commands and agents it brings.
 *
 * The files are brand-voice's own, checked into the test assets from
 * `anthropics/knowledge-work-plugins/partner-built/brand-voice` and read by the app's own parser, so
 * the plan is built the way an install builds one rather than written by hand for the picture.
 * Nothing here reaches the network.
 */
class CommandsAndAgentsReviewShotTest {

    @get:Rule
    val compose = createComposeRule()

    // The bundle is checked in under `assets/brandvoice`, without the dot-directory the plugin
    // itself uses: Android's asset packaging drops hidden paths, so `.claude-plugin/plugin.json`
    // never reaches the device. The tree the parser sees still has the plugin's own layout.
    private val manifestAsset = "brand-voice/plugin.json"
    private val manifestPath = "brand-voice/.claude-plugin/plugin.json"

    private val paths = listOf(
        "brand-voice/commands/discover-brand.md",
        "brand-voice/commands/enforce-voice.md",
        "brand-voice/commands/generate-guidelines.md",
        "brand-voice/agents/discover-brand.md",
        "brand-voice/agents/content-generation.md",
        "brand-voice/agents/conversation-analysis.md",
        "brand-voice/agents/document-analysis.md",
        "brand-voice/agents/quality-assurance.md",
        "brand-voice/skills/brand-voice-enforcement/SKILL.md",
        "brand-voice/skills/discover-brand/SKILL.md",
        "brand-voice/skills/guideline-generation/SKILL.md"
    )

    // The bundle lives in the instrumented test's own assets, which the test class loader does not
    // see: the instrumentation's context is what opens them, the same way the device opens any
    // asset it ships.
    private fun read(treePath: String): String {
        // The parser is given the plugin's own layout; the asset folder is the dot-free copy of it.
        val asset = treePath.replaceFirst("brand-voice/", "brandvoice/")
        return androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            .context.assets.open(asset).bufferedReader().use { it.readText() }
    }

    private fun plan(): InstallPlan {
        val texts = paths.associateWith { read(it) }.toMutableMap()
        texts[manifestPath] = read(manifestAsset)
        val tree = texts.map { (path, text) ->
            TreeFile(path, text.toByteArray(Charsets.UTF_8).size.toLong(), Hashing.sha256(text))
        }
        val plugin = ClaudePluginReader.parsePlugin(texts.getValue(manifestPath))!!
        val scan = ClaudePluginReader.scan(tree, root = "brand-voice", plugin = plugin, connectors = emptyList())
        val commands = ClaudePluginReader.refineCommands(scan.commands, texts)
        val agents = ClaudePluginReader.refineAgents(scan.agents, texts)
        val skills = ClaudePluginReader.refineSkills(scan.skills, texts)
        assertEquals("the real bundle ships three commands", 3, commands.size)
        assertEquals("and five agents", 5, agents.size)
        return InstallPlan(
            source = ExtensionSource("anthropics", "knowledge-work-plugins", "main", "partner-built/brand-voice"),
            commit = "ac1fedc80c3113d3e2dee55b7c5a17ff887d0c25",
            kind = ComponentKind.PLUGIN,
            runtime = ComponentRuntime.PROMPT,
            name = plugin.name,
            displayName = plugin.displayName,
            description = plugin.description,
            version = plugin.version,
            componentId = "anthropics/knowledge-work-plugins/brand-voice",
            files = texts.map { (path, text) ->
                PlannedFile(
                    path = path,
                    bytes = text.toByteArray(Charsets.UTF_8).size.toLong(),
                    sha256 = Hashing.sha256(text),
                    text = text,
                    role = when {
                        path.endsWith("SKILL.md", true) -> "skill"
                        path.contains("/commands/") -> "command"
                        path.contains("/agents/") -> "agent"
                        else -> "manifest"
                    }
                )
            },
            skills = skills,
            commands = commands,
            agents = agents
        )
    }

    @Test
    fun theRealPluginsReviewNamesItsCommandsAndAgentsAsThingsThatWillBeInstalled() {
        val shown = plan()
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                ReviewContent(
                    plan = shown,
                    diff = null,
                    declined = emptySet(),
                    onTogglePermission = {},
                    onInstall = {},
                    onCancel = {}
                )
            }
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("الأوامر اللي هتتثبت"))

        // Each command reads `/name`, not `name/`: the name is Latin inside an Arabic list, and
        // without an isolate the slash is placed at the far end of the run. The picture showed it;
        // this reads where the characters were actually laid out.
        for (line in shown.commandLines()) {
            val node = compose.onAllNodesWithText(line.take(12), substring = true).onFirst()
            val results = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val layout = results.first()
            val drawn = layout.layoutInput.text.text
            val slash = drawn.indexOf('/')
            assertTrue("the command is drawn with its slash: $drawn", slash >= 0)
            assertEquals("and the command is the first thing on the line: $drawn", 0, drawn.indexOf('\u2066'))
            val name = drawn.substring(slash + 1).takeWhile { it.isLetterOrDigit() || it == '-' || it == '_' }
            assertTrue(
                "the slash sits in front of the name, not behind it: $drawn",
                layout.getBoundingBox(slash).right <= layout.getBoundingBox(slash + 1).left + 1f
            )
            for (i in slash + 2..slash + name.length) {
                assertTrue(
                    "the name reads left to right: $drawn",
                    layout.getBoundingBox(i).left > layout.getBoundingBox(i - 1).left
                )
            }
        }

        // The same place the UI harness writes, so the emulator workflow collects this picture with
        // the rest: the review of a real plugin, its commands and agents named as things that will
        // be installed.
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "review-commands-agents.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
