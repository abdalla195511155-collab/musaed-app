package dev.musaed.app

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.ComponentRuntime
import dev.musaed.app.data.extensions.ExtensionPermission
import dev.musaed.app.data.extensions.ExtensionSource
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.PlannedFile
import dev.musaed.app.data.extensions.Refusal
import dev.musaed.app.ui.extensions.ReviewContent
import dev.musaed.app.ui.theme.MusaedTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The review screen on a device: what it shows before an install, and that it cannot install by
 * itself. The network side is covered by the JVM tests against recorded GitHub responses.
 */
class ExtensionReviewTest {

    @get:Rule
    val compose = createComposeRule()

    private fun plan(
        permissions: List<ExtensionPermission> = emptyList(),
        refusal: Refusal? = null
    ) = InstallPlan(
        source = ExtensionSource("acme", "skills"),
        commit = "8c1f0d2b4a6e9f3c5d7b1a2e4f6c8d0b2a4c6e8f",
        kind = ComponentKind.SKILL,
        runtime = ComponentRuntime.PROMPT,
        name = "المطابقة البنكية",
        description = "يطابق كشف البنك مع دفتر الأستاذ",
        version = "1.2.0",
        componentId = "acme/skills",
        files = listOf(
            PlannedFile("SKILL.md", 2048, "a".repeat(64), "body", "entry")
        ),
        permissions = permissions,
        refusal = refusal
    )

    @Test
    fun reviewShowsWhatWouldBeInstalledAndInstallsOnlyWhenTapped() {
        var installed = false
        val shown = plan()

        compose.setContent {
            MusaedTheme(darkTheme = false) {
                ReviewContent(
                    plan = shown,
                    diff = null,
                    declined = emptySet(),
                    onTogglePermission = {},
                    onInstall = { installed = true },
                    onCancel = {}
                )
            }
        }

        compose.onNodeWithText("المطابقة البنكية").assertExists()
        compose.onNodeWithText("SKILL.md").assertExists()
        compose.onNodeWithText("8c1f0d2").assertExists()
        assertEquals(false, installed)

        compose.onNodeWithText("تثبيت").performClick()
        assertTrue(installed)
    }

    @Test
    fun theReviewNamesTheCommandsAndAgentsItWillInstall() {
        // Built directly rather than copied from the plain plan: if a field does not survive the
        // copy, the test would be measuring the copy and not the screen.
        val shown = InstallPlan(
            source = ExtensionSource("acme", "skills"),
            commit = "8c1f0d2b4a6e9f3c5d7b1a2e4f6c8d0b2a4c6e8f",
            kind = ComponentKind.SKILL,
            runtime = ComponentRuntime.PROMPT,
            name = "المطابقة البنكية",
            description = "يطابق كشف البنك مع دفتر الأستاذ",
            version = "1.2.0",
            componentId = "acme/skills",
            files = listOf(
                PlannedFile("SKILL.md", 2048, "a".repeat(64), "body", "entry")
            ),
            commands = listOf(
                dev.musaed.app.data.extensions.PluginCommand(
                    name = "brainstorm",
                    description = "Brainstorm a product idea",
                    argumentHint = "<topic>",
                    entryPath = "commands/brainstorm.md"
                )
            ),
            agents = listOf(
                dev.musaed.app.data.extensions.PluginAgent(
                    name = "quality-assurance",
                    description = "Checks content against the brand standards",
                    entryPath = "agents/qa.md",
                    tools = listOf("Read", "Grep")
                )
            )
        )

        assertEquals("the plan has to carry the command before the screen can show it", 1, shown.commands.size)
        assertEquals("and the agent", 1, shown.agents.size)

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

        compose.onNodeWithText("الأوامر اللي هتتثبت").assertExists()
        // The command is drawn with its name isolated so the slash stays in front of it, so the
        // line is matched by what it says rather than by its exact characters.
        compose.onNodeWithText("/brainstorm <topic>", substring = true).assertExists()
        compose.onNodeWithText("الوكلاء اللي هيتثبتوا").assertExists()
        // The tools an agent asks for are named, because the app cannot give it any of them.
        compose.onNodeWithText("quality-assurance (بيسأل على: Read، Grep)").assertExists()
    }

    @Test
    fun aRefusedRepositoryHasNoInstallButton() {
        val refused = plan(
            refusal = Refusal(
                title = "ده كود برنامج، مش مكوّن قابل للاستيراد",
                reason = "الريبو فيه شيفرة (main.py) ومفيش SKILL.md.",
                alternative = "لو ده سيرفر MCP، استورد عنوانه ككونكتور."
            )
        )

        compose.setContent {
            MusaedTheme(darkTheme = false) {
                ReviewContent(
                    plan = refused,
                    diff = null,
                    declined = emptySet(),
                    onTogglePermission = {},
                    onInstall = {},
                    onCancel = {}
                )
            }
        }

        compose.onNodeWithText("ده كود برنامج، مش مكوّن قابل للاستيراد").assertExists()
        compose.onNodeWithText("لو ده سيرفر MCP، استورد عنوانه ككونكتور.").assertExists()
        compose.onNodeWithText("تثبيت").assertDoesNotExist()
    }

    @Test
    fun aSensitivePermissionCanBeRefusedBeforeInstalling() {
        var declinedCap = ""
        val shown = plan(
            permissions = listOf(
                ExtensionPermission("net.host:api.acme.example", "نداء واجهة الأسعار")
            )
        )

        compose.setContent {
            MusaedTheme(darkTheme = false) {
                ReviewContent(
                    plan = shown,
                    diff = null,
                    declined = emptySet(),
                    onTogglePermission = { declinedCap = it },
                    onInstall = {},
                    onCancel = {}
                )
            }
        }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("net.host:api.acme.example"))
        compose.onNodeWithText("net.host:api.acme.example").assertExists()
        // The app's own meaning, not only the author's claim.
        compose.onNodeWithText("يتصل بسيرفر api.acme.example على النت").assertExists()

        compose.onAllNodes(isToggleable())[0].performClick()
        assertEquals("net.host:api.acme.example", declinedCap)
    }
}
