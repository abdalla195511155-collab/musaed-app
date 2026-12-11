package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.OpenAiClient
import dev.musaed.app.data.ProjectStore
import dev.musaed.app.data.SettingsCrypto
import dev.musaed.app.data.SettingsStorage
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.SkillsRepository
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A conversation that never reached the disk says so, in the conversation.
 *
 * The save used to fail silently: the transcript on screen looked complete until the app closed,
 * and then the chats were gone with nothing having been said. This points the real repository at a
 * file it cannot write and asserts the user is told, in the place they are reading.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TranscriptSaveFailureTest {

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
    fun `a conversation that could not be saved says so instead of looking saved`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        // A directory where conversations.json belongs: every write to it fails.
        File(app.filesDir, "conversations.json").apply {
            deleteRecursively()
            mkdirs()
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

        // The failure is reported by the writer thread, so wait for it the way the screen would.
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline &&
            chat.messages.value.none { it.content.contains("مش قادر أحفظ") }
        ) {
            Thread.sleep(25)
        }

        val said = chat.messages.value.filter { it.role == ChatMessage.Role.SYSTEM }
        assertTrue(
            "the user has to be told the conversation did not reach the disk: " +
                chat.messages.value.map { it.content },
            said.any { it.content.contains("مش قادر أحفظ") }
        )
        assertTrue(
            "and told what is still there and what is at risk",
            said.any { it.content.contains("على الشاشة") && it.content.contains("يتقفل") }
        )
    }
}
