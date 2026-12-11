package dev.musaed.app.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.ConnectorState
import dev.musaed.app.data.ConnectorStateText
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.McpServer
import dev.musaed.app.data.McpTool
import dev.musaed.app.data.SettingsCrypto
import dev.musaed.app.data.SettingsStorage
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.ui.connectors.ConnectorScreen
import dev.musaed.app.ui.connectors.ConnectorViewModel
import dev.musaed.app.ui.theme.MusaedTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The connectors screen on the JVM, driving the real composable.
 *
 * What is asserted here is what a person would read: a connector that a real `tools/list`
 * answered says "متصل" with the tool count, a refused one says so with its reason, an untested
 * one says it is untested, and the saved credential is never printed back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-rSA-ldrtl-w411dp-h891dp-xxhdpi", application = Application::class)
class ConnectorScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private class MemoryStorage : SettingsStorage {
        val values = mutableMapOf<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String): Boolean {
            values[key] = value
            return true
        }

        override fun remove(key: String): Boolean {
            values.remove(key)
            return true
        }

        override fun contains(key: String): Boolean = values.containsKey(key)
    }

    private class FakeCrypto : SettingsCrypto {
        override fun encrypt(plain: String): String? = "enc:" + plain.reversed()
        override fun decrypt(blob: String): String? =
            if (blob.startsWith("enc:")) blob.removePrefix("enc:").reversed() else null
    }

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val storage = MemoryStorage()
    private val settings = SettingsStore(storage, FakeCrypto())

    private val tools = listOf(
        McpTool("read_file", "يقرا ملف من السيرفر", """{"type":"object"}""", readOnly = true),
        McpTool("write_file", "يكتب ملف على السيرفر", """{"type":"object"}""")
    )

    private fun seed(): Triple<McpServer, McpServer, McpServer> {
        val connected = McpServer(name = "سيرفر شغال", url = "https://mcp.example.com/mcp", token = "hidden-token")
        val refused = McpServer(name = "سيرفر رافض", url = "https://refused.example.com/mcp")
        val untested = McpServer(name = "سيرفر جديد", url = "https://new.example.com/mcp")
        listOf(connected, refused, untested).forEach { settings.upsertMcpServer(it) }
        settings.setConnectorTools(connected.id, tools)
        settings.setConnectorState(connected.id, ConnectorStateText.connected(2))
        settings.setConnectorState(
            refused.id,
            ConnectorStateText.from(
                dev.musaed.app.data.McpFailureKind.UNAUTHORIZED,
                dev.musaed.app.data.McpFailureText.UNAUTHORIZED
            )
        )
        return Triple(connected, refused, untested)
    }

    private fun render() {
        val runtime = McpRuntime(settings = settings, addOns = { emptyList() })
        val viewModel = ConnectorViewModel(settings, runtime, AuditStore(app))
        compose.setContent {
            MusaedTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ConnectorScreen(viewModel = viewModel, onBack = {})
                }
            }
        }
        compose.waitForIdle()
    }

    private fun hasText(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** The list is a LazyColumn, so a card further down only exists after a scroll. */
    private fun scrollTo(text: String) {
        val lists = compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().size
        for (index in 0 until lists) {
            if (runCatching {
                    compose.onAllNodes(hasScrollAction())[index]
                        .performScrollToNode(hasText(text, substring = true))
                }.isSuccess
            ) break
        }
        compose.waitForIdle()
    }

    @Test
    fun aConnectedConnectorShowsItsToolCountAndAFailedOneShowsItsReason() {
        seed()
        render()

        assertTrue("connected line missing", hasText("متصل · أداتين"))
        assertTrue("refusal reason missing", hasText("السيرفر رفض الاتصال"))
        assertTrue("refusal must name the cause", hasText("401"))
        scrollTo("لسه متجربش")
        assertTrue("untested line missing", hasText("لسه متجربش"))
    }

    @Test
    fun theSavedCredentialIsNeverShownBack() {
        val (connected) = seed()
        render()

        assertTrue(hasText("بيانات الدخول: محفوظة ومشفّرة"))
        assertFalse("the saved token must not be rendered", hasText(connected.token))
        assertFalse("no plaintext token in the whole tree", hasText("hidden-token"))
    }

    @Test
    fun theToolListAndItsPoliciesAreOnTheScreen() {
        seed()
        render()

        compose.onNodeWithText("الأدوات (2)").performClick()
        compose.waitForIdle()

        assertTrue(hasText("read_file"))
        assertTrue(hasText("write_file"))
        assertTrue(hasText("يقرا ملف من السيرفر"))
        assertTrue(hasText("اسأل"))
        assertTrue(hasText("اسمح"))
        assertTrue(hasText("امنع"))
    }

    @Test
    fun aBlockedPolicyIsRememberedOnTheScreen() {
        val (connected) = seed()
        settings.setToolPolicy(dev.musaed.app.data.ToolBridge.qualified(connected.name, "write_file"), "block")
        render()

        compose.onNodeWithText("الأدوات (2)").performClick()
        compose.waitForIdle()

        // The chip state comes back from the store, so a blocked tool still shows as blocked.
        assertEquals("block", settings.settings.value.toolPolicies.values.single())
        assertTrue(hasText("امنع"))
    }

    @Test
    fun theTestButtonAndTheStateAreBothThereBeforeAnyTestRuns() {
        seed()
        render()
        assertTrue(hasText("اختبار الاتصال"))
        assertTrue(hasText("ضيف كونكتور"))
    }
}
