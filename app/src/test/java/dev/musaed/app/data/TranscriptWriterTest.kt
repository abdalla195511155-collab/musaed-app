package dev.musaed.app.data

import java.io.File
import java.nio.file.Files
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The conversation file, written off the thread that made the change.
 *
 * Every settled message encoded the whole transcript on the caller's thread. These cases hold the
 * three things that has to be true after the move: the file still ends up with the whole list on
 * it, the caller's thread is measurably not paying for the encode any more, and a write that did
 * not land tells the user instead of looking like a save.
 */
class TranscriptWriterTest {

    private lateinit var dir: File
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("transcript").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    /** A history the size of a used app: 40 chats, 150 messages each, a paragraph per message. */
    private fun history(conversations: Int = 40, messages: Int = 150): List<Conversation> =
        List(conversations) { c ->
            Conversation(
                id = "c$c",
                title = "محادثة $c",
                messages = List(messages) { m ->
                    ChatMessage(
                        id = "c$c-m$m",
                        role = if (m % 2 == 0) ChatMessage.Role.USER else ChatMessage.Role.ASSISTANT,
                        content = "رسالة $m في المحادثة $c: " + "كلام في المحادثة ".repeat(8)
                    )
                }
            )
        }

    private fun encode(conversations: List<Conversation>): String =
        json.encodeToString(ListSerializer(Conversation.serializer()), forDisk(conversations))

    private fun nanosPerRun(runs: Int, block: () -> Unit): Long {
        val started = System.nanoTime()
        repeat(runs) { block() }
        return (System.nanoTime() - started) / runs
    }

    private fun ms(nanos: Long): String = String.format("%.2f", nanos / 1_000_000.0)

    @Test
    fun `the whole transcript still reaches the disk, written off the caller's thread`() {
        val file = File(dir, "conversations.json")
        val writer = TranscriptWriter(file, json)

        writer.save(history())
        assertTrue("the writer has to finish what it was handed", writer.flush())

        val back = json.decodeFromString(ListSerializer(Conversation.serializer()), file.readText())
        assertEquals("every conversation is on the file", 40, back.size)
        assertEquals("and every message of each", 150, back[0].messages.size)
        assertEquals("with its text intact", "c7-m9", back[7].messages[9].id)
    }

    @Test
    fun `the caller's thread no longer pays for the encode`() {
        val conversations = history()
        val bytes = encode(conversations).toByteArray().size

        // Warm both paths, so what is compared is the work and not the first-call overhead.
        repeat(3) {
            encode(conversations)
            TranscriptWriter(File(dir, "warm$it.json"), json).save(conversations)
        }

        val before = nanosPerRun(5) { encode(conversations) }
        val writer = TranscriptWriter(File(dir, "conversations.json"), json)
        val after = nanosPerRun(5) { writer.save(conversations) }

        println(
            "transcript persist: ${bytes / 1024} KiB, caller thread ${ms(before)} ms before " +
                "(encode + submit), ${ms(after)} ms after (snapshot + submit), " +
                "${before / after.coerceAtLeast(1)}x less"
        )

        assertTrue(
            "taking the snapshot has to be much cheaper than encoding the list: " +
                "${ms(before)} ms before, ${ms(after)} ms after",
            after * 3 < before
        )
    }

    @Test
    fun `a write that cannot land tells the user, once`() {
        // A directory where the file should be: the write has nowhere to go.
        val blocked = File(dir, "conversations.json").apply { mkdirs() }
        val said = mutableListOf<String>()
        val writer = TranscriptWriter(blocked, json, onFailure = { said += it })

        writer.save(history(conversations = 2, messages = 2))
        writer.save(history(conversations = 2, messages = 2))
        writer.flush()

        assertEquals("said once, not once per message", 1, said.size)
        assertTrue(
            "it has to say the conversation did not reach the disk: ${said.firstOrNull()}",
            said[0].contains("مش قادر أحفظ")
        )
        assertTrue("and that what is on screen is still there", said[0].contains("على الشاشة"))
    }
}
