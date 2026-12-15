package dev.musaed.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the transcript on disk while it is being written, not only when a turn ends.
 *
 * The whole list used to be encoded and written after every settled message: measured at 17 ms and
 * 177 KB for a twenty-conversation history, growing with every chat the user ever had. Worse than
 * the cost was the gap: between two writes the conversation lived only in memory, so a kill in the
 * middle of a turn - the phone closing the app, the system reclaiming it - lost the turn the user
 * was watching.
 *
 * Now every change is appended to a journal as it happens, debounced so a streaming answer costs a
 * handful of small writes instead of one per token, and the whole snapshot is written only when the
 * journal has grown past [compactBytes] or the app closes cleanly. A journal line holds the whole
 * conversation it changed, so replaying the journal over the snapshot always lands on the last
 * state of each conversation and never on a half-applied one.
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
    },
    /** How long a change waits for the next one before it is written. */
    private val debounceMs: Long = 400,
    /** When the journal passes this, the snapshot is rewritten and the journal emptied. */
    private val compactBytes: Long = 2L * 1024L * 1024L
) {
    private val serializer = ListSerializer(Conversation.serializer())
    private val line = JournalLine.serializer()
    private val journalFile = File(storeFile.parentFile, storeFile.nameWithoutExtension + ".journal")

    /** True once a failure has been reported, so a full disk does not say so once per message. */
    @Volatile
    private var reported = false

    /** The conversations that changed since the last write, newest state per id. */
    private val pending = LinkedHashMap<String, Conversation>()
    private val scheduled = AtomicBoolean(false)
    private val lock = Any()

    /**
     * The order the caller last handed the list in.
     *
     * The snapshot has to open on the list the app was showing. Sorting it by `updatedAt` puts
     * conversations written in the same millisecond in an order nobody chose, and the screen and
     * the file would disagree from one launch to the next.
     */
    private var order: List<String> = emptyList()

    /** What was last seen, so a save that changes nothing writes nothing. */
    private val lastSeen = HashMap<String, Long>()

    /**
     * The newest state of every conversation the writer has been shown.
     *
     * Insertion-ordered: conversations written in the same millisecond tie on `updatedAt`, and a
     * hash map would then hand them back in a different order on every run.
     */
    private val latest = LinkedHashMap<String, Conversation>()

    /** Takes the snapshot now, and hands the encode and the write to the writer thread. */
    fun save(conversations: List<Conversation>) {
        val changed = synchronized(lock) {
            var any = false
            order = conversations.map { it.id }
            conversations.forEach { conversation ->
                latest[conversation.id] = conversation
                // A streaming message changes its conversation on every frame and its updatedAt
                // moves with it, so the pair is what says "this one is different".
                if (lastSeen[conversation.id] != conversation.updatedAt) {
                    pending[conversation.id] = conversation
                    lastSeen[conversation.id] = conversation.updatedAt
                    any = true
                }
            }
            // A conversation that is gone from the list is gone from the snapshot too.
            val live = conversations.mapTo(HashSet()) { it.id }
            lastSeen.keys.retainAll(live)
            latest.keys.retainAll(live)
            any
        }
        if (changed) schedule()
    }

    /** Queues one drain, no matter how many saves arrive while it waits. */
    private fun schedule() {
        if (!scheduled.compareAndSet(false, true)) return
        try {
            executor.execute {
                runCatching { Thread.sleep(debounceMs) }
                scheduled.set(false)
                drain()
            }
        } catch (refused: Exception) {
            scheduled.set(false)
            failed()
        }
    }

    private fun drain() {
        val batch = synchronized(lock) {
            if (pending.isEmpty()) return
            val copy = pending.values.toList()
            pending.clear()
            copy
        }
        val text = batch.joinToString("") { conversation ->
            runCatching { json.encodeToString(line, JournalLine(conversation)) + "\n" }.getOrDefault("")
        }
        if (text.isEmpty()) return
        val ok = runCatching {
            if (!journalFile.parentFile.exists()) journalFile.parentFile.mkdirs()
            journalFile.appendText(text)
        }.isSuccess
        if (!ok) {
            failed()
            return
        }
        // The journal went in, but the file it is a delta over is not a file any more: the
        // snapshot can never be written, so the transcript is living on borrowed time and the
        // user is told now rather than after the app closes.
        if (storeFile.exists() && !storeFile.isFile) {
            failed()
            return
        }
        reported = false
        if (journalFile.length() > compactBytes) compact()
    }

    /** Rewrites the snapshot and empties the journal: the journal is a delta, not the record. */
    private fun compact() {
        val snapshot = synchronized(lock) {
            val listed = order.mapNotNull { latest[it] }
            // A conversation the last list did not mention still has a place, after the ones it did.
            listed + latest.values.filterNot { it.id in order }
        }
        if (snapshot.isEmpty()) return
        val text = runCatching { json.encodeToString(serializer, snapshot) }.getOrNull()
        if (text == null || !JsonFile.writeAtomic(storeFile, text)) {
            failed()
            return
        }
        runCatching { journalFile.delete() }
    }

    /** Blocks until everything queued has been written. For tests, and for a clean close. */
    fun flush(timeoutMs: Long = 10_000): Boolean {
        val done = CountDownLatch(1)
        return try {
            executor.execute {
                drain()
                done.countDown()
            }
            done.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (refused: Exception) {
            false
        }
    }

    /** Writes the whole snapshot and empties the journal. For a clean close. */
    fun close(timeoutMs: Long = 10_000): Boolean {
        val done = CountDownLatch(1)
        return try {
            executor.execute {
                drain()
                compact()
                done.countDown()
            }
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

    /** One journal line: the whole conversation, so replay never sees half a change. */
    @Serializable
    data class JournalLine(val conversation: Conversation)

    companion object {

        /**
         * The transcript after the journal is applied over the snapshot it was written against.
         *
         * A kill mid-turn leaves the last state of the open conversation in the journal and an
         * older copy in the snapshot; replay is what makes the app open on what the user was
         * looking at. A line that cannot be read is skipped rather than taken as the end: one bad
         * line is not a reason to lose the ones after it.
         */
        fun replay(storeFile: File, json: Json, base: List<Conversation>): List<Conversation> {
            val journalFile = File(storeFile.parentFile, storeFile.nameWithoutExtension + ".journal")
            if (!journalFile.isFile) return base
            val newest = LinkedHashMap<String, Conversation>()
            base.forEach { newest[it.id] = it }
            runCatching {
                journalFile.forEachLine { text ->
                    if (text.isBlank()) return@forEachLine
                    runCatching {
                        json.decodeFromString(JournalLine.serializer(), text).conversation
                    }.getOrNull()?.let { conversation ->
                        val seen = newest[conversation.id]
                        if (seen == null || conversation.updatedAt >= seen.updatedAt) {
                            newest[conversation.id] = conversation
                        }
                    }
                }
            }
            return newest.values.sortedByDescending { it.updatedAt }
        }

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
