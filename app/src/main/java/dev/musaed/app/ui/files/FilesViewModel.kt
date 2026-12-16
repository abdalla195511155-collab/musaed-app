package dev.musaed.app.ui.files

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.musaed.app.data.DamageReport
import dev.musaed.app.data.Artifact
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.FileIngestor
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.StoragePressure
import dev.musaed.app.data.search.FileIndex
import dev.musaed.app.data.search.FileWorkspace
import dev.musaed.app.data.search.StoredContent
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The Files screen: the files the user brought in, and the files the assistant produced, in one
 * place. They are two stores on disk (a record of what arrived, an artifact of what was written),
 * but a person thinks of both as "the files", so the screen shows both and a tool's own message
 * about where its output went is true.
 *
 * The search box is the other half of that sentence. One query goes over both lists, because the
 * user does not remember which side a file came from; the index behind it is [FileWorkspace],
 * which reads every file once in the background and keeps the text.
 */
class FilesViewModel(
    private val records: FileRecordStore,
    private val ingestor: FileIngestor,
    private val context: Context,
    private val artifacts: ArtifactStore,
    private val workspace: FileWorkspace? = null
) : ViewModel() {

    val files: StateFlow<List<FileRecord>> = records.records

    /** Set when files.json could not be read: the screen says so instead of looking like day one. */
    val damaged: StateFlow<DamageReport?> = records.damaged

    fun dismissDamage() = records.dismissDamage()

    /** What tools wrote: write_file, run_python, and anything a skill produced. */
    val outputs: StateFlow<List<Artifact>> = artifacts.artifacts

    fun deleteArtifact(id: String) {
        artifacts.delete(id)
        // The output is gone, so its text has no business staying in the index and coming back as
        // a search result for a file that no longer exists.
        workspace?.forget(id)
    }

    /**
     * Set when the files and the outputs together are taking a lot of room. Nothing is deleted by
     * this: it is a number and an instruction, and the delete buttons on the rows are the action.
     */
    val pressure: StateFlow<StoragePressure.Report?> =
        kotlinx.coroutines.flow.combine(records.records, artifacts.artifacts) { files, outputs ->
            StoragePressure.of(
                outputsBytes = outputs.sumOf { it.sizeBytes },
                filesBytes = files.sumOf { it.sizeBytes }
            )
        }.stateIn(
            viewModelScope,
            kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000),
            StoragePressure.of(
                outputsBytes = artifacts.artifacts.value.sumOf { it.sizeBytes },
                filesBytes = records.records.value.sumOf { it.sizeBytes }
            )
        )

    private val _busy = MutableStateFlow(false)

    /** True while files are being copied in, so the screen can say something is happening. */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    // ---- search ------------------------------------------------------------------------------

    private val _query = MutableStateFlow("")

    /** What is in the search box. Empty means the screen shows the two lists as usual. */
    val query: StateFlow<String> = _query.asStateFlow()

    private val _hits = MutableStateFlow<List<FileIndex.Hit>>(emptyList())

    /** The files whose text holds the query, newest first. */
    val hits: StateFlow<List<FileIndex.Hit>> = _hits.asStateFlow()

    /** What the index has read, what is left, and whether it is working at all. */
    val indexStatus: StateFlow<FileWorkspace.Status?> =
        if (workspace != null) workspace.status else MutableStateFlow(null)

    /** Per file: reading, waiting, indexed, no text, or failed with its reason. */
    val fileStates: StateFlow<Map<String, String>> =
        if (workspace != null) workspace.fileStates else MutableStateFlow(emptyMap())

    private var searchJob: Job? = null

    init {
        // The screen opening is the moment to read anything that arrived while nothing watched:
        // a file added from a chat, or one from before this feature existed.
        workspace?.refresh()
    }

    fun search(text: String) {
        _query.value = text
        searchJob?.cancel()
        val current = workspace
        if (current == null) {
            _hits.value = emptyList()
            return
        }
        if (text.isBlank()) {
            _hits.value = emptyList()
            return
        }
        searchJob = viewModelScope.launch {
            _hits.value = current.search(text)
        }
    }

    fun clearSearch() = search("")

    /** The text already read out of a file, so the viewer does not read the file again. */
    fun contentFor(fileId: String): StoredContent? = workspace?.content(fileId)

    fun ingest(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _busy.value = true
            try {
                // Every file gets its own record either way; a bad one never cancels the batch.
                ingestor.ingestAll(context, uris)
            } finally {
                _busy.value = false
                // Reading the new files happens off this screen; this only asks for it.
                workspace?.refresh()
            }
        }
    }
}
