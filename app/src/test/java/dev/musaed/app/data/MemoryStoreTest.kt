package dev.musaed.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Memory across turns and across chats.
 *
 * The three things that must hold: a line survives the process (it is on disk), a line kept for
 * one chat does not appear in another, and saying the same thing twice does not grow the memory.
 */
@RunWith(RobolectricTestRunner::class)
class MemoryStoreTest {

    private val dir: File = Files.createTempDirectory("memory").toFile()
    private fun store() = MemoryStore(
        context = ApplicationProvider.getApplicationContext<Application>(),
        file = File(dir, "memory.json")
    )

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun `a line survives a restart`() {
        store().remember("بيفضّل الأرقام بالعربي", source = "user")

        val again = store()
        assertEquals(1, again.notes.value.size)
        assertEquals("بيفضّل الأرقام بالعربي", again.notes.value.single().text)
        assertTrue(again.promptBlock(MemoryStore.EVERYWHERE).contains("بيفضّل الأرقام بالعربي"))
    }

    @Test
    fun `a chat's own line stays out of another chat`() {
        val memory = store()
        memory.remember("دفتر الأستاذ بتاع شركة النور", scope = "chat-a")
        memory.remember("بيسلّم بصيغة PDF", scope = MemoryStore.EVERYWHERE)

        val a = memory.promptBlock("chat-a")
        val b = memory.promptBlock("chat-b")
        assertTrue("its own note is there", a.contains("شركة النور"))
        assertTrue("the everywhere one is in both", a.contains("PDF") && b.contains("PDF"))
        assertFalse("and the other chat's note is not", b.contains("شركة النور"))
    }

    @Test
    fun `the same line twice is one line`() {
        val memory = store()
        val first = memory.remember("بيراجع الكشف كل خميس")
        val second = memory.remember("  بيراجع   الكشف كل خميس ")
        assertEquals(first?.id, second?.id)
        assertEquals(1, memory.notes.value.size)
    }

    @Test
    fun `forgetting by text and by id both work`() {
        val memory = store()
        val note = memory.remember("اسم المدير سامي")!!
        assertTrue(memory.forget(note.id))
        assertTrue(memory.notes.value.isEmpty())

        memory.remember("اسم المدير سامي")
        assertTrue(memory.forget("اسم المدير سامي"))
        assertTrue(memory.notes.value.isEmpty())
        assertFalse("nothing left to forget", memory.forget("اسم المدير سامي"))
    }

    @Test
    fun `an empty line is not a memory`() {
        val memory = store()
        assertNull(memory.remember("   \n  "))
        assertTrue(memory.notes.value.isEmpty())
        assertTrue(memory.promptBlock(MemoryStore.EVERYWHERE).isEmpty())
    }

    @Test
    fun `the block is capped so memory cannot crowd out the message`() {
        val memory = store()
        repeat(40) { memory.remember("note $it " + "x".repeat(200)) }
        val block = memory.promptBlock(MemoryStore.EVERYWHERE)
        assertTrue(block.length < MemoryStore.PROMPT_CHARS + 1_200)
        assertTrue("the newest line is the one kept", block.contains("note 39"))
    }
}
