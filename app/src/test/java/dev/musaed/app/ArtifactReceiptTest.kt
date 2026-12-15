package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.ArtifactKind
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ToolCallRecord
import dev.musaed.app.ui.chat.ChatArtifacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The receipt is the store's own record of which call wrote which file.
 *
 * Two things have to hold for the chat to be honest about a saved file: the store keeps the id of
 * the call that wrote it, and the card is drawn from that id and nothing else. That is what makes
 * two files written by one turn, and two turns writing the same name, land in the right place.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ArtifactReceiptTest {

    private fun store(): ArtifactStore =
        ArtifactStore(ApplicationProvider.getApplicationContext<Application>())

    @Test
    fun `a file written by a call carries that call's id`() {
        val store = store()
        val artifact = store.saveBytes(
            name = "reconciliation-jan.xlsx",
            kind = ArtifactKind.DOCUMENT,
            mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            bytes = byteArrayOf(1, 2, 3),
            conversationId = "chat-1",
            callId = "call-1"
        ) ?: throw AssertionError("Expected reconciliation-jan.xlsx to be saved before checking its receipt")

        assertEquals("call-1", artifact.callId)
        assertEquals("chat-1", artifact.conversationId)
        assertTrue("the file is on disk", store.fileFor(artifact)?.isFile == true)
    }

    @Test
    fun `two calls writing the same name are two records, each with its own call`() {
        val store = store()
        val first = store.saveBytes("same.xlsx", ArtifactKind.DOCUMENT, "application/x-xlsx", byteArrayOf(1), "chat-1", "call-1")
            ?: throw AssertionError("Expected the first same.xlsx save to be persisted")
        val second = store.saveBytes("same.xlsx", ArtifactKind.DOCUMENT, "application/x-xlsx", byteArrayOf(2), "chat-1", "call-2")
            ?: throw AssertionError("Expected the second same.xlsx save to be persisted")

        assertNotEquals("different records", first.id, second.id)
        assertEquals("call-1", store.artifacts.value.first { it.id == first.id }.callId)
        assertEquals("call-2", store.artifacts.value.first { it.id == second.id }.callId)
        assertEquals("both are still on disk", 2,
            store.artifacts.value.count { it.name == "same.xlsx" && store.fileFor(it)?.isFile == true })
    }

    @Test
    fun `a file saved with no call is not bound to any turn`() {
        val store = store()
        val artifact = store.save("note.csv", ArtifactKind.DOCUMENT, "a,b\n1,2\n")
            ?: throw AssertionError("Expected note.csv to be saved without a tool call")
        assertNull(artifact.callId)
    }

    @Test
    fun `one turn that writes two files shows both, each against its own call`() {
        val store = store()
        val statement = store.saveBytes("statement.xlsx", ArtifactKind.DOCUMENT, "application/x-xlsx", byteArrayOf(1), "chat-1", "call-1")
            ?: throw AssertionError("Expected statement.xlsx to be persisted")
        val summary = store.saveBytes("summary.xlsx", ArtifactKind.DOCUMENT, "application/x-xlsx", byteArrayOf(2), "chat-1", "call-2")
            ?: throw AssertionError("Expected summary.xlsx to be persisted")

        val turn = ChatMessage(
            id = "m-1",
            role = ChatMessage.Role.ASSISTANT,
            content = "الملفان جاهزان.",
            toolCalls = listOf(
                ToolCallRecord(id = "call-1", name = "reconcile_files"),
                ToolCallRecord(id = "call-2", name = "write_file")
            )
        )
        val cards = ChatArtifacts.forTurn(turn, store.artifacts.value)
        assertEquals(2, cards.size)
        assertEquals(setOf(statement.id, summary.id), cards.map { it.id }.toSet())
    }

    @Test
    fun `two turns writing the same name each show only their own file`() {
        val store = store()
        val earlier = store.saveBytes("reconciliation.xlsx", ArtifactKind.DOCUMENT, "application/x-xlsx", byteArrayOf(1), "chat-1", "call-old")
            ?: throw AssertionError("Expected the earlier reconciliation.xlsx to be persisted")
        val later = store.saveBytes("reconciliation.xlsx", ArtifactKind.DOCUMENT, "application/x-xlsx", byteArrayOf(2), "chat-1", "call-new")
            ?: throw AssertionError("Expected the later reconciliation.xlsx to be persisted")

        val laterTurn = ChatMessage(
            id = "m-2",
            role = ChatMessage.Role.ASSISTANT,
            content = "الملف الجديد.",
            toolCalls = listOf(ToolCallRecord(id = "call-new", name = "reconcile_files"))
        )
        val cards = ChatArtifacts.forTurn(laterTurn, store.artifacts.value)
        assertEquals(listOf(later.id), cards.map { it.id })
        assertTrue("the earlier file is not claimed by this turn", cards.none { it.id == earlier.id })
    }

    @Test
    fun `a failed call leaves nothing to show`() {
        val store = store()
        store.saveBytes("half.xlsx", ArtifactKind.DOCUMENT, "application/x-xlsx", byteArrayOf(1), "chat-1", null)
            ?: throw AssertionError("Expected the unrelated, unbound file to be present before checking that the failed call has no card")
        val turn = ChatMessage(
            id = "m-3",
            role = ChatMessage.Role.ASSISTANT,
            content = "فشل.",
            toolCalls = listOf(ToolCallRecord(id = "call-1", name = "reconcile_files"))
        )
        assertEquals(emptyList<String>(), ChatArtifacts.forTurn(turn, store.artifacts.value).map { it.id })
    }

    @Test
    fun `a file that cannot be written gives no receipt`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        // The store keeps its files in files/artifacts. Put a plain file where that folder goes,
        // so every write inside it fails the way a full disk or a bad volume would.
        val folder = java.io.File(context.filesDir, "artifacts")
        folder.deleteRecursively()
        folder.parentFile?.mkdirs()
        folder.writeText("not a folder")

        val store = ArtifactStore(context)
        val saved = store.saveBytes("x.xlsx", ArtifactKind.DOCUMENT, "application/x-xlsx", byteArrayOf(1), "chat-1", "call-1")

        assertNull("no receipt when the file did not land", saved)
        assertTrue("and nothing is listed", store.artifacts.value.isEmpty())
    }

    @Test
    fun `a file whose index cannot be written gives no receipt and leaves nothing behind`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val index = java.io.File(context.filesDir, "artifacts.json")
        index.deleteRecursively()
        // A directory where the index file goes makes the atomic write fail.
        index.mkdirs()

        val store = ArtifactStore(context)
        val saved = store.saveBytes("y.xlsx", ArtifactKind.DOCUMENT, "application/x-xlsx", byteArrayOf(1), "chat-1", "call-1")

        assertNull("no receipt when the index did not land", saved)
        assertTrue("and nothing is listed", store.artifacts.value.isEmpty())
        val leftovers = java.io.File(context.filesDir, "artifacts").listFiles()?.size ?: 0
        assertEquals("the written file is not left behind", 0, leftovers)
        index.deleteRecursively()
    }
}
