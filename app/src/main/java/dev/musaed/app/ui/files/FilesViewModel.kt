package dev.musaed.app.ui.files

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.musaed.app.data.DamageReport
import dev.musaed.app.data.FileIngestor
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileRecordStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The Files screen: the records as they are on disk, and one way to add more. */
class FilesViewModel(
    private val records: FileRecordStore,
    private val ingestor: FileIngestor,
    private val context: Context
) : ViewModel() {

    val files: StateFlow<List<FileRecord>> = records.records

    /** Set when files.json could not be read: the screen says so instead of looking like day one. */
    val damaged: StateFlow<DamageReport?> = records.damaged

    fun dismissDamage() = records.dismissDamage()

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
}
