package dev.musaed.app.ui.addons

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.musaed.app.data.AddOn
import dev.musaed.app.data.DamageReport
import dev.musaed.app.data.AddOnInstaller
import dev.musaed.app.data.extensions.PluginChoice
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.GitHubException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/** What the install dialog shows: nothing yet, a preview to confirm, or why it failed. */
sealed interface InstallPreview {
    data object None : InstallPreview
    data object Loading : InstallPreview
    data class Ready(val addOn: AddOn) : InstallPreview
    data class Failed(val message: String) : InstallPreview

    /**
     * A repository that holds several plugins and nothing at its root. The dialog offers them by
     * name, so one link is enough to reach any of them instead of being refused.
     */
    data class Choices(val repo: String, val options: List<PluginChoice>) : InstallPreview
}

class AddOnsViewModel(
    private val store: AddOnStore,
    private val installer: AddOnInstaller
) : ViewModel() {

    data class UiState(
        val installing: Boolean = false,
        val error: String? = null,
        val installedName: String? = null
    )

    val addOns: StateFlow<List<AddOn>> = store.addOns

    /** Set when addons.json could not be read. */
    val damaged: StateFlow<DamageReport?> = store.damaged

    fun dismissDamage() = store.dismissDamage()

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _preview = MutableStateFlow<InstallPreview>(InstallPreview.None)
    val preview: StateFlow<InstallPreview> = _preview.asStateFlow()

    /** Reads the repo first: name, kind, version, commit and how many skills, before anything installs. */
    fun preview(source: String) {
        if (source.isBlank()) return
        _preview.value = InstallPreview.Loading
        viewModelScope.launch {
            _preview.value = try {
                InstallPreview.Ready(installer.inspect(source))
            } catch (choices: AddOnInstaller.ChoicesNeeded) {
                InstallPreview.Choices(choices.repo, choices.options)
            } catch (t: Throwable) {
                InstallPreview.Failed(arabicError(t))
            }
        }
    }


    fun confirmInstall() {
        val ready = _preview.value as? InstallPreview.Ready ?: return
        store.install(ready.addOn)
        _preview.value = InstallPreview.None
        _state.update { it.copy(installedName = ready.addOn.name, error = null) }
    }

    fun cancelPreview() {
        _preview.value = InstallPreview.None
    }

    fun setEnabled(id: String, enabled: Boolean) = store.setEnabled(id, enabled)

    fun remove(id: String) = store.remove(id)

    fun dismissResult() = _state.update { it.copy(error = null, installedName = null) }

    /** GitHub and network failures, said plainly in Arabic. */
    private fun arabicError(t: Throwable): String {
        val message = t.message.orEmpty()
        return when {
            t is IOException -> "مفيش اتصال بالنت. جرّب تاني."
            message.contains("No addon.json") ->
                "الريبو مفيهوش addon.json ولا SKILL.md، فمفيش حاجة تتثبت."

            message.contains("Enter a GitHub repo") || t !is GitHubException && message.isBlank() ->
                "اكتب owner/repo أو لينك GitHub."

            message.contains("404") -> "الريبو مش موجود أو خاص."
            message.contains("403") || message.contains("rate limit") ->
                "GitHub رفض الطلب. ضيف توكن من الإعدادات أو استنى شوية."

            message.contains("401") -> "التوكن مرفوض. شوفه في الإعدادات."
            else -> message.ifBlank { "مش قادر أقرا الريبو ده." }
        }
    }
}
