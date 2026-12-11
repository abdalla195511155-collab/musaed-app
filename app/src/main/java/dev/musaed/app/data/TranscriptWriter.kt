package dev.musaed.app.data

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Writes conversations.json on its own thread, so the thread that made the change does not pay to
 * encode the whole transcript.
 *
 * Every settled message used to encode the entire conversation list to JSON on the caller's
 * thread: on a long history that is real work on the thread drawing the screen, once per message,
 * and none of it is needed before the message is on screen. Here the caller takes the snapshot -
 * cheap, and it has to be taken now so the writer sees the list as it was when the change was
 * made - and one writer thread does the encode and the write, in the order the changes came.
 *
 * A failure is not swallowed. A transcript that never reached the disk looks exactly like one that
 * did until the app is closed, so the writer says so through [onFailure], once, and the caller
 * turns that into a line the user reads.
 */
class TranscriptWriter(
    private val storeFile: File,
    private val json: Json,
    private val onFailure: (String) -> Unit = {},
    private val executor: Executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "musaed-transcripts").apply { isDaemon = true }
    }
) {
    private val serializer = ListSerializer(Conversation.serializer())

    /** True once a failure has been reported, so a full disk does not say so once per message. */
    private var reported = false

    /** Takes the snapshot now, and hands the encode and the write to the writer thread. */
    fun save(conversations: List<Conversation>) {
        val snapshot = forDisk(conversations)
        try {
            executor.execute {
                val text = runCatching { json.encodeToString(serializer, snapshot) }.getOrElse {
                    failed()
                    return@execute
                }
                if (JsonFile.writeAtomic(storeFile, text)) reported = false else failed()
            }
        } catch (refused: Exception) {
            // The writer is gone (shut down, or out of threads). The transcript did not land.
            failed()
        }
    }

    /** Blocks until everything queued has been written. For tests, and for a clean close. */
    fun flush(timeoutMs: Long = 10_000): Boolean {
        val done = CountDownLatch(1)
        return try {
            executor.execute { done.countDown() }
            done.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (refused: Exception) {
            false
        }
    }

    private fun failed() {
        if (reported) return
        reported = true
        onFailure(NOT_SAVED)
    }

    companion object {
        /**
         * What the user is told when the transcript did not reach the disk.
         *
         * It says what happened, what is still there, and what is at risk, because the one thing
         * worse than a failed save is a failed save the user finds out about after closing the app.
         */
        const val NOT_SAVED =
            "مش قادر أحفظ المحادثة على الجهاز. الكلام اللي على الشاشة موجود، بس مش مضمون بعد ما " +
                "التطبيق يتقفل. هجرّب تاني مع كل رسالة جديدة."
    }
}
