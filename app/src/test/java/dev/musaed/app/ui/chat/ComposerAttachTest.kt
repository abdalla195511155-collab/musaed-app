package dev.musaed.app.ui.chat

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.Attachment
import dev.musaed.app.data.AttachmentKind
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
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The wire from the composer's file picker to the record a tool can find.
 *
 * AttachmentIntakeTest proves the ingestor, and SkillOnlyTurnTest proves the repository's send;
 * neither starts where the user starts. This drives ChatViewModel.attach with a picker URI and
 * asserts the three things the row claims: the file is pending on the composer, its text is what
 * the model will read, and it is a record the tools can look up by name.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ComposerAttachTest {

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

    private fun awaitPending(viewModel: ChatViewModel): List<Attachment> {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (viewModel.pending.value.isNotEmpty()) return viewModel.pending.value
            Thread.sleep(10)
        }
        shadowOf(Looper.getMainLooper()).idle()
        return viewModel.pending.value
    }

    @Test
    fun `a file picked in the composer becomes a pending attachment and a record`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.cacheDir, "composer-attach").apply {
            deleteRecursively()
            mkdirs()
        }
        val records = FileRecordStore(File(dir, "files.json"))
        val ingestor = FileIngestor(records, ContentStore(File(dir, "store")))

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
        val viewModel = ChatViewModel(
            chat = chat,
            store = settings,
            skillsRepository = SkillsRepository(app),
            addOns = addOns,
            projectStore = ProjectStore(app),
            artifactStore = ArtifactStore(app),
            ingestor = ingestor
        )

        val csv = ("date,description,amount\n" +
            "2026-11-01,Opening balance,12500.00\n" +
            "2026-11-09,Supplier payment,-1450.75\n").toByteArray()
        val uri = Uri.parse("content://com.example.documents/bank-statement-nov.csv")
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(csv))

        viewModel.attach(app as Context, listOf(uri))
        val pending = awaitPending(viewModel)

        assertEquals("the picked file is pending on the composer", 1, pending.size)
        assertEquals("under the name the picker gave it", "bank-statement-nov.csv", pending[0].name)
        assertEquals("read as text, not as an unknown blob", AttachmentKind.TEXT, pending[0].kind)
        assertTrue(
            "with the rows the model will read: ${pending[0].text}",
            pending[0].text.contains("2026-11-09,Supplier payment,-1450.75")
        )
        assertTrue(
            "and a record a tool can look up by name",
            records.all().any { it.originalName == "bank-statement-nov.csv" }
        )
    }
}
