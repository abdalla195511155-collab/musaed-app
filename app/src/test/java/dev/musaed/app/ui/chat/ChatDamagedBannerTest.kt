package dev.musaed.app.ui.chat

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.ContentStore
import dev.musaed.app.data.FileIngestor
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.OpenAiClient
import dev.musaed.app.data.ProjectStore
import dev.musaed.app.data.SettingsCrypto
import dev.musaed.app.data.SettingsStorage
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.SkillsRepository
import dev.musaed.app.ui.theme.MusaedTheme
import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A conversations file that cannot be read, on the screen the user opens.
 *
 * The store-level cases live in DamagedDataTest, and they were the only thing proving this path:
 * nothing opened the chat over a damaged transcript, so "the banner is drawn where the chats are"
 * was a claim with no test behind it. A damaged index that opens on an empty chat with nothing on
 * screen is the failure this banner exists to stop.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-rSA-ldrtl-w411dp-h891dp-xxhdpi", application = Application::class)
class ChatDamagedBannerTest {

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

    @Test
    fun `a transcript that cannot be read says so on the chat screen, and keeps a copy`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "conversations.json").apply {
            deleteRecursively()
            parentFile?.mkdirs()
            writeText("""[{"id":"c1","title":"محادثة","messages":""")
        }

        val settings = SettingsStore(MemoryStorage(), FakeCrypto())
        val addOns = AddOnStore(app)
        val chat = ChatRepository(
            context = app,
            client = OpenAiClient(),
            settings = settings,
            skills = SkillsRepository(app),
            addOns = addOns,
            mcp = McpRuntime(addOns, settings),
            projects = ProjectStore(app),
            audit = AuditStore(app)
        )
        val records = FileRecordStore(app)
        val viewModel = ChatViewModel(
            chat = chat,
            store = settings,
            skillsRepository = SkillsRepository(app),
            addOns = addOns,
            projectStore = ProjectStore(app),
            artifactStore = ArtifactStore(app),
            ingestor = FileIngestor(records, ContentStore(File(app.filesDir, "store")))
        )

        assertNotNull("the repository has to know its transcript was damaged", chat.damaged.value)
        assertTrue(
            "and the damaged bytes have to be kept before the chat starts empty",
            chat.damaged.value!!.kept?.isFile == true
        )

        compose.setContent {
            MusaedTheme {
                Surface(Modifier.fillMaxSize()) {
                    ChatHomeScreen(
                        viewModel = viewModel,
                        userName = "عبدالله",
                        onOpenDrawer = {},
                        onOpenSettings = {}
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("بيانات المحادثات على الجهاز مش مقروءة").assertExists()
        // "With a copy to save" is the other half of the row: the button that puts the kept bytes
        // somewhere the user can keep them is drawn, because there is a copy to hand over.
        compose.onNodeWithText("احفظ نسخة من الملف التالف").assertExists()
    }
}
