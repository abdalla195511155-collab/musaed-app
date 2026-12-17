package dev.musaed.app.data.search

import android.content.Context
import dev.musaed.app.data.JsonFile
import dev.musaed.app.data.StoredText
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** Where one file is in the reading queue. */
object JobState {
    const val PENDING = "pending"
    const val RUNNING = "running"
    const val DONE = "done"
    const val FAILED = "failed"
}

/**
 * One file waiting to be read.
 *
 * [attempts] is what makes a file that kills the app while it is being read stop being tried: the
 * job is written as RUNNING before the work starts, so the next launch finds it still RUNNING and
 * knows the last attempt did not come back.
 */
@Serializable
data class ExtractionJob(
    val fileId: String,
    val source: String,
    val attempts: Int = 0,
    val state: String = JobState.PENDING,
    val reason: String = "",
    val queuedAt: Long = System.currentTimeMillis()
)

/**
 * The list of files waiting to be read, on disk.
 *
 * The point of writing it down is the app being killed: reading a hundred files takes a while, and
 * a list that only lived in memory would mean the files added before the kill are never read and
 * never searchable, with nothing on screen saying so. It is a JSON file written atomically, like
 * every other small store here, and it survives a crash in the middle of a file.
 */
class ExtractionQueue(private val file: File) {

    constructor(context: Context) : this(File(context.applicationContext.filesDir, FILE_NAME))

    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Every job, newest last. */
    fun all(): List<ExtractionJob> = synchronized(lock) { load() }

    fun jobFor(fileId: String): ExtractionJob? = synchronized(lock) {
        load().firstOrNull { it.fileId == fileId }
    }

    /** How many files gave up: read, failed, and out of attempts. */
    fun failedCount(): Int = synchronized(lock) {
        load().count { it.state == JobState.FAILED }
    }

    /** How many files are still waiting, counting the one being read right now. */
    fun pendingCount(): Int = synchronized(lock) {
        load().count { it.state == JobState.PENDING || it.state == JobState.RUNNING }
    }

    /**
     * Adds a file to the queue. Returns false when it is already there and not finished: the same
     * file arriving twice must not be read twice.
     */
    fun enqueue(fileId: String, source: String): Boolean = synchronized(lock) {
        val jobs = load()
        val existing = jobs.firstOrNull { it.fileId == fileId }
        if (existing != null) {
            if (existing.state != JobState.FAILED) return false
            // A file that gave up is worth one more try when something asks for it again.
            write(jobs.map { if (it.fileId == fileId) it.copy(state = JobState.PENDING, attempts = 0, reason = "") else it })
            return true
        }
        write(jobs + ExtractionJob(fileId = fileId, source = source))
        return true
    }

    /**
     * Takes the next file to read, and writes it down as being read before returning it.
     *
     * A job that has already used all of its attempts is failed here rather than taken: that is
     * the file that took the app down with it last time. [excluding] is the files that already
     * failed in this pass, so one unreadable file does not starve the ones behind it and does not
     * burn all of its attempts in one go either.
     */
    fun claimNext(excluding: Set<String> = emptySet()): ExtractionJob? = synchronized(lock) {
        var jobs = load()
        var index = jobs.indexOfFirst {
            (it.state == JobState.PENDING || it.state == JobState.RUNNING) && it.fileId !in excluding
        }
        while (index >= 0) {
            val job = jobs[index]
            if (job.attempts >= MAX_ATTEMPTS) {
                // Out of attempts: this is the file that took the app down last time.
                jobs = jobs.toMutableList().also {
                    it[index] = job.copy(state = JobState.FAILED, reason = GAVE_UP)
                }
                write(jobs)
                index = jobs.indexOfFirst {
                    (it.state == JobState.PENDING || it.state == JobState.RUNNING) && it.fileId !in excluding
                }
                continue
            }
            val claimed = job.copy(state = JobState.RUNNING, attempts = job.attempts + 1, reason = "")
            write(jobs.toMutableList().also { it[index] = claimed })
            return claimed
        }
        return null
    }

    /** The file was read: done, whatever came out of it. */
    fun finish(fileId: String) = synchronized(lock) {
        write(load().map { if (it.fileId == fileId) it.copy(state = JobState.DONE, reason = "") else it })
    }

    /** The read failed. It is tried again until it runs out of attempts, then it is failed aloud. */
    fun retryOrFail(fileId: String, reason: String) = synchronized(lock) {
        write(
            load().map { job ->
                if (job.fileId != fileId) job
                else if (job.attempts >= MAX_ATTEMPTS) job.copy(state = JobState.FAILED, reason = reason)
                else job.copy(state = JobState.PENDING, reason = reason)
            }
        )
    }

    /** A failure trying again cannot fix: the bytes are not there, or the file is not readable. */
    fun failNow(fileId: String, reason: String) = synchronized(lock) {
        write(load().map { if (it.fileId == fileId) it.copy(state = JobState.FAILED, reason = reason) else it })
    }

    fun forget(fileId: String) = synchronized(lock) {
        write(load().filterNot { it.fileId == fileId })
    }

    private fun load(): List<ExtractionJob> = when (val stored = JsonFile.load(file)) {
        is StoredText.Ok -> runCatching {
            json.decodeFromString(ListSerializer(ExtractionJob.serializer()), stored.text)
        }.getOrElse { emptyList() }
        // A queue that cannot be read is not the user's data: every file it named is still on
        // disk, and the pass that looks for unread files queues them again.
        is StoredText.Damaged, StoredText.Missing -> emptyList()
    }

    private fun write(jobs: List<ExtractionJob>) {
        JsonFile.writeAtomic(file, json.encodeToString(ListSerializer(ExtractionJob.serializer()), jobs))
    }

    companion object {
        const val FILE_NAME = "extraction-queue.json"

        /** Three tries, then the file is reported as failed instead of taking the app down again. */
        const val MAX_ATTEMPTS = 3

        private const val GAVE_UP = "جرّبت أقرا الملف 3 مرات وكل مرة التطبيق كان بيقفل، فبطلت أحاول."
    }
}
