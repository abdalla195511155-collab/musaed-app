package dev.musaed.app.data.search

import android.content.Context
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.extract.TextExtraction
import dev.musaed.app.data.ocr.ScanReader
import dev.musaed.app.data.ocr.ScanReading
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reading the files, in the background, once, and answering questions about their text.
 *
 * Three pieces make one job. The bytes arrive in the content store, a [ExtractionQueue] on disk
 * remembers which of them still have to be read, and a [FileIndex] keeps what was read. The queue
 * is written down because a phone closes apps: a file that arrived before the app was killed is
 * read on the next launch instead of never, and one file that cannot be read never stops the rest.
 *
 * What this deliberately is not: a system job. The reading runs while the app is alive and picks
 * up where it stopped when it is opened again; it does not run while the app is closed, because
 * that needs Android's own scheduler and a permission the app has not asked for. The screen says
 * what is still waiting, so nobody has to guess.
 */
class FileWorkspace(
    private val records: FileRecordStore,
    private val artifacts: ArtifactStore,
    private val index: FileIndex,
    private val queue: ExtractionQueue,
    /**
     * Reads the files that carry no text of their own: a picture, or a PDF of scanned pages.
     * Absent in tests that only care about documents, which is why it has a default.
     */
    private val scanner: ScanReader? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {

    /** What the Files screen says above the list. */
    data class Status(
        /** Files with text a search can find. */
        val indexed: Int = 0,
        /** Files read and found to hold no text at all: a picture, a scan, a format we do not read. */
        val noText: Int = 0,
        /** Files that could not be read, and why is on the row. */
        val failed: Int = 0,
        /** Files still waiting to be read. */
        val waiting: Int = 0,
        /** The name of the file being read right now, or empty. */
        val working: String = "",
        /** The index itself could not be opened: search is not working, and that is said aloud. */
        val broken: Boolean = false
    ) {
        val total: Int get() = indexed + noText + failed
        val busy: Boolean get() = waiting > 0
    }

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    /**
     * Per file, where it is: waiting, being read, indexed, no text in it, or failed with the
     * reason. The screen draws this under each row, so "why is this file not searchable?" is
     * answered on the row itself.
     */
    private val _fileStates = MutableStateFlow<Map<String, String>>(emptyMap())
    val fileStates: StateFlow<Map<String, String>> = _fileStates.asStateFlow()

    private val running = AtomicBoolean(false)

    /**
     * One file arrived. Called for every file the app stores, from the screen, from a chat, or
     * from a tool, so the index does not depend on the user opening a screen.
     */
    fun onStored(record: FileRecord) {
        if (!record.isReady) return
        queue.enqueue(record.id, FileIndex.SOURCE_FILE)
        start()
    }

    /** The app started: pick up whatever was still waiting when it was last closed. */
    fun resume() = start()

    /** A screen asked for the index: queue anything that arrived while nothing was watching. */
    fun refresh() = start()

    /** The file is gone from the app: its text and its row go with it. */
    fun forget(fileId: String) {
        runCatching { index.forget(fileId) }
        queue.forget(fileId)
        refreshCounts()
    }

    /** The words of a query, answered from the index. Empty when nothing holds them. */
    suspend fun search(query: String): List<FileIndex.Hit> = withContext(Dispatchers.IO) {
        if (ArabicSearchText.tokens(query).isEmpty()) return@withContext emptyList()
        runCatching { index.search(query) }.getOrElse {
            // A search that cannot run is said aloud, not answered with "no results": the two
            // mean different things and only one of them is about the user's files.
            _status.update { it.copy(broken = true) }
            emptyList()
        }
    }

    /** The stored text of one file, so the viewer draws it without reading the bytes again. */
    fun content(fileId: String): StoredContent? = runCatching { index.content(fileId) }.getOrNull()

    // ---- reading -----------------------------------------------------------------------------

    private fun start() {
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            try {
                seedStates()
                runCatching { enqueueUnknown() }
                runCatching { drain() }
            } finally {
                running.set(false)
                refreshCounts()
            }
        }
    }

    /**
     * Files and outputs the index has never seen: the ones that arrived before this existed, and
     * the ones a tool wrote. Without this pass, everything the user already had would stay
     * unsearchable for ever.
     */
    private fun enqueueUnknown() {
        val known = runCatching { index.knownIds() }.getOrElse { emptySet() }
        val queued = queue.all().map { it.fileId }.toSet()
        records.all().forEach { record ->
            if (record.isReady && record.id !in known && record.id !in queued) {
                queue.enqueue(record.id, FileIndex.SOURCE_FILE)
            }
        }
        artifacts.artifacts.value.forEach { artifact ->
            if (artifact.id !in known && artifact.id !in queued) {
                queue.enqueue(artifact.id, FileIndex.SOURCE_ARTIFACT)
            }
        }
    }

    private suspend fun drain() {
        val deferred = HashSet<String>()
        while (true) {
            val job = queue.claimNext(deferred) ?: break
            markState(job.fileId, STATE_READING)
            _status.update { it.copy(working = nameOf(job)) }
            val outcome = runCatching { read(job) }.getOrElse {
                Outcome(false, "حصل خطأ وأنا بقرا الملف: ${it.message ?: it.javaClass.simpleName}")
            }
            when {
                outcome.ok -> {
                    queue.finish(job.fileId)
                    markState(job.fileId, runCatching { index.stateOf(job.fileId) }.getOrNull() ?: STATE_INDEXED)
                }
                outcome.permanent -> {
                    queue.failNow(job.fileId, outcome.reason)
                    markState(job.fileId, STATE_FAILED_PREFIX + outcome.reason)
                }
                else -> {
                    // One attempt per pass: a file that failed is tried again the next time the
                    // app starts or the screen opens, not in a tight loop right now.
                    queue.retryOrFail(job.fileId, outcome.reason)
                    deferred.add(job.fileId)
                    markState(job.fileId, STATE_FAILED_PREFIX + outcome.reason)
                }
            }
            refreshCounts()
        }
        _status.update { it.copy(working = "") }
        refreshCounts()
    }

    /** The index's own record of what was read, before anything new is queued. */
    private fun seedStates() {
        val known = runCatching { index.states() }.getOrElse { return }
        _fileStates.update { current -> known + current }
        queue.all().forEach { job ->
            if (job.state == JobState.PENDING || job.state == JobState.RUNNING) {
                markState(job.fileId, STATE_WAITING)
            }
        }
    }

    private fun markState(fileId: String, state: String) {
        _fileStates.update { it + (fileId to state) }
    }

    /** What one file has to be read from. */
    private data class Target(val name: String, val mime: String, val sizeBytes: Long, val path: String)

    private data class Outcome(val ok: Boolean, val reason: String, val permanent: Boolean = false)

    private suspend fun read(job: ExtractionJob): Outcome {
        val target = targetOf(job) ?: return Outcome(false, missingReason(job), permanent = true)
        if (target.sizeBytes > TextExtraction.MAX_BYTES) {
            return store(job, target, StoredContent.tooLarge())
        }
        val bytes = runCatching { File(target.path).readBytes() }.getOrElse {
            return Outcome(false, "مقدرتش أقرا الملف من المخزن: ${it.message ?: "سبب غير معروف"}")
        }
        val content = StoredContent.of(target.name, target.mime, bytes)
        // A document that read its own text is done. A picture, or a PDF of scanned pages, has
        // nothing yet, and that is where the on-device recognizer comes in. It runs on this same
        // background pass, so the index is filled the same way whether the text came from the
        // file or from its pixels.
        // No runCatching here on purpose: a recognizer that throws is a failure the user is told
        // about on the row (the queue retries it and then says so), not a file that quietly looks
        // like it had nothing in it.
        val read = scanner?.let { engine ->
            ScanReading.content(content, engine, File(target.path), target.mime, target.name)
        } ?: content
        return store(job, target, read)
    }

    private fun store(job: ExtractionJob, target: Target, content: StoredContent): Outcome {
        val state = if (content.hasText) FileIndex.STATE_INDEXED else FileIndex.STATE_NO_TEXT
        val reason = if (content.hasText) "" else content.why.ifBlank { "مفيش نص في الملف ده." }
        index.put(
            FileIndex.Entry(
                fileId = job.fileId,
                source = job.source,
                name = target.name,
                mime = target.mime,
                state = state,
                reason = reason,
                content = content
            )
        )
        return Outcome(true, "")
    }

    private fun targetOf(job: ExtractionJob): Target? = when (job.source) {
        FileIndex.SOURCE_ARTIFACT -> artifacts.artifacts.value
            .firstOrNull { it.id == job.fileId }
            ?.let { artifact ->
                Target(artifact.name, artifact.mime, artifact.sizeBytes, artifacts.pathOf(artifact))
            }
        else -> records.find(job.fileId)?.let { record ->
            // A record whose bytes were never stored has nothing to read, and never will.
            if (!record.isReady || record.storagePath.isBlank()) null
            else Target(record.displayName, record.mime, record.sizeBytes, record.storagePath)
        }
    }

    private fun missingReason(job: ExtractionJob): String =
        if (job.source == FileIndex.SOURCE_ARTIFACT) {
            "المخرج ده اتشال من التطبيق، فمفيش حاجة تتفهرس."
        } else {
            val record = records.find(job.fileId)
            if (record == null) "الملف ده اتشال من التطبيق، فمفيش حاجة تتفهرس."
            else record.failureReason.ifBlank { "الملف مش متخزن، فمفيش نص يتقرا منه." }
        }

    private fun nameOf(job: ExtractionJob): String =
        if (job.source == FileIndex.SOURCE_ARTIFACT) {
            artifacts.artifacts.value.firstOrNull { it.id == job.fileId }?.name ?: ""
        } else {
            records.find(job.fileId)?.displayName ?: ""
        }

    private fun refreshCounts() {
        val stats = runCatching { index.stats() }.getOrElse {
            _status.update { it.copy(broken = true) }
            return
        }
        val waiting = queue.pendingCount()
        _status.update {
            it.copy(
                indexed = stats.indexed,
                noText = stats.noText,
                // A file whose bytes could not be read never gets a row in the index, so the
                // count of failures has to come from the queue as well, or a file that gave up
                // is a file nobody is told about.
                failed = stats.failed + queue.failedCount(),
                waiting = waiting
            )
        }
    }

    companion object {
        /** A file the index has not been asked about yet. */
        const val STATE_WAITING = "waiting"
        const val STATE_READING = "reading"
        const val STATE_INDEXED = "indexed"
        const val STATE_NO_TEXT = "no-text"
        /** Followed by the reason, in the user's words. */
        const val STATE_FAILED_PREFIX = "failed:"

        /** For tests and for a caller that has its own scope. */
        fun withDefaults(
            context: Context,
            records: FileRecordStore,
            artifacts: ArtifactStore
        ): FileWorkspace = FileWorkspace(
            records = records,
            artifacts = artifacts,
            index = FileIndex(context),
            queue = ExtractionQueue(context)
        )
    }
}
