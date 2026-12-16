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
import dev.musaed.app.data.Project
import dev.musaed.app.data.ProjectStore
import dev.musaed.app.data.StoragePressure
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
 */
class FilesViewModel(
    private val records: FileRecordStore,
    private val ingestor: FileIngestor,
    private val context: Context,
    private val artifacts: ArtifactStore,
    /** The projects a file can be filed in, so the screen can name one and the move sheet can list them. */
    private val projects: ProjectStore
) : ViewModel() {

    val files: StateFlow<List<FileRecord>> = records.records

    /** The projects, in the order the projects screen shows them. */
    val projectList: StateFlow<List<Project>> = projects.projects

    /** Set when files.json could not be read: the screen says so instead of looking like day one. */
    val damaged: StateFlow<DamageReport?> = records.damaged

    fun dismissDamage() = records.dismissDamage()

    /** What tools wrote: write_file, run_python, and anything a skill produced. */
    val outputs: StateFlow<List<Artifact>> = artifacts.artifacts

    fun deleteArtifact(id: String) = artifacts.delete(id)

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

    fun ingest(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _busy.value = true
            try {
                // Every file gets its own record either way; a bad one never cancels the batch.
                ingestor.ingestAll(context, uris)
            } finally {
                _busy.value = false
            }
        }
    }

    /**
     * Files the user picked straight into a project, so adding to a project from its own screen
     * files them there in one step instead of adding them and then moving them.
     */
    fun ingestInto(projectId: String, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _busy.value = true
            try {
                ingestor.ingestAll(context, uris, projectId = projectId)
            } finally {
                _busy.value = false
            }
        }
    }

    /**
     * The files ticked for a set, and whether the screen is in the mode that ticks them.
     *
     * Picking a set is its own mode because a tap on a row already means "open this file". The
     * set is held here, not in the screen, so a configuration change does not lose the ticks.
     */
    private val _selected = MutableStateFlow<Set<String>>(emptySet())
    val selected: StateFlow<Set<String>> = _selected.asStateFlow()

    private val _picking = MutableStateFlow(false)
    val picking: StateFlow<Boolean> = _picking.asStateFlow()

    fun startPicking() {
        _picking.value = true
    }

    fun stopPicking() {
        _picking.value = false
        _selected.value = emptySet()
    }

    /**
     * Ticks or unticks one file. A file that failed to store has no bytes to send, so it cannot be
     * ticked: the set is only ever files the chat can actually use.
     */
    fun toggle(id: String) {
        val record = records.find(id) ?: return
        if (!record.isReady) return
        _selected.value =
            if (id in _selected.value) _selected.value - id else _selected.value + id
    }

    /** The ticked files, in the order the screen lists them. */
    fun selectedFiles(): List<FileRecord> = records.all().filter { it.id in _selected.value }

    /** Hands the ticked files over and leaves the mode, so the screen never keeps a stale set. */
    fun takeSelection(): List<FileRecord> {
        val picked = selectedFiles()
        stopPicking()
        return picked
    }

    /** Files the ticked files into a project, or out of one when [projectId] is null. */
    fun moveSelectionTo(projectId: String?) {
        _selected.value.forEach { records.setProject(it, projectId) }
        stopPicking()
    }

    /** The name of the project a file is filed in, or null when it is not in one. */
    fun projectName(projectId: String?): String? =
        projectId?.let { id -> projects.projects.value.firstOrNull { it.id == id }?.name }
}
