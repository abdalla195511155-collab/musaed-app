package dev.musaed.app.ui.github

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.musaed.app.data.FileBlob
import dev.musaed.app.data.GitHubClient
import dev.musaed.app.data.RepoEntry
import dev.musaed.app.data.RepoInfo
import dev.musaed.app.data.RepoRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class GitHubViewModel(private val github: GitHubClient) : ViewModel() {

    data class UiState(
        val input: String = "",
        val ref: RepoRef? = null,
        val repo: RepoInfo? = null,
        val branch: String = "",
        val path: String = "",
        val entries: List<RepoEntry> = emptyList(),
        val file: FileBlob? = null,
        val loading: Boolean = false,
        val error: String? = null
    ) {
        val segments: List<String> get() = path.split('/').filter { it.isNotBlank() }
        val canGoUp: Boolean get() = path.isNotBlank() || file != null
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun onInputChange(value: String) {
        _state.update { it.copy(input = value) }
    }

    fun openRepo() {
        val ref = github.parseRepoInput(_state.value.input)
        if (ref == null) {
            _state.update { it.copy(error = dev.musaed.app.data.GitHubText.arabic("Enter owner/repo or a github.com link")) }
            return
        }
        viewModelScope.launch {
            _state.update {
                it.copy(loading = true, error = null, file = null, ref = ref, path = "", entries = emptyList())
            }
            runCatching {
                val info = github.repo(ref)
                info to github.entries(ref, "", info.defaultBranch)
            }.onSuccess { (info, entries) ->
                _state.update {
                    it.copy(
                        loading = false,
                        repo = info,
                        branch = info.defaultBranch,
                        entries = entries,
                        path = ""
                    )
                }
            }.onFailure { throwable ->
                _state.update {
                    it.copy(
                        loading = false,
                        repo = null,
                        error = dev.musaed.app.data.GitHubText.arabic(throwable.message ?: "Could not open this repository")
                    )
                }
            }
        }
    }

    fun openEntry(entry: RepoEntry) {
        if (entry.isDir) openDir(entry.path) else openFile(entry.path)
    }

    fun openDir(path: String) {
        val state = _state.value
        val ref = state.ref ?: return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, file = null, path = path) }
            runCatching { github.entries(ref, path, state.branch) }
                .onSuccess { entries -> _state.update { it.copy(loading = false, entries = entries) } }
                .onFailure { t ->
                    _state.update { it.copy(loading = false, error = dev.musaed.app.data.GitHubText.arabic(t.message ?: "Could not open folder")) }
                }
        }
    }

    fun openFile(path: String) {
        val state = _state.value
        val ref = state.ref ?: return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            runCatching { github.file(ref, path, state.branch) }
                .onSuccess { blob -> _state.update { it.copy(loading = false, file = blob) } }
                .onFailure { t ->
                    _state.update { it.copy(loading = false, error = dev.musaed.app.data.GitHubText.arabic(t.message ?: "Could not open file")) }
                }
        }
    }

    fun goUp() {
        val state = _state.value
        if (state.file != null) {
            _state.update { it.copy(file = null) }
            return
        }
        val segments = state.segments
        if (segments.isEmpty()) return
        openDir(segments.dropLast(1).joinToString("/"))
    }

    fun closeFile() {
        _state.update { it.copy(file = null) }
    }

    fun refresh() {
        val state = _state.value
        if (state.ref == null) return
        if (state.file != null) openFile(state.file!!.path) else openDir(state.path)
    }

    fun clear() {
        _state.value = UiState()
    }
}
