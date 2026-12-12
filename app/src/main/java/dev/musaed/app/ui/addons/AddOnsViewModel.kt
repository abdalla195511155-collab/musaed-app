package dev.musaed.app.ui.addons

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.musaed.app.data.AddOn
import dev.musaed.app.data.DamageReport
import dev.musaed.app.data.AddOnInstaller
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.GitHubException
import dev.musaed.app.data.extensions.ExtensionUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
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
    data class ComponentImport(val source: String) : InstallPreview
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

    private var previewJob: Job? = null

    /** Keep root legacy add-ons on the old path; components use the library's permission review. */
    fun preview(source: String) {
        if (source.isBlank()) return
        previewJob?.cancel()
        val parsed = ExtensionUrl.parse(source)
        if (ExtensionUrl.parsePluginSpec(source) != null ||
            (parsed != null && (parsed.path.isNotBlank() || parsed.ref.isNotBlank()))) {
            _preview.value = InstallPreview.ComponentImport(source)
            return
        }
        if (parsed == null) {
            _preview.value = InstallPreview.Failed("اكتب owner/repo أو لينك GitHub.")
            return
        }
        _preview.value = InstallPreview.Loading
        previewJob = viewModelScope.launch {
            _preview.value = try {
                InstallPreview.Ready(installer.inspect(parsed.fullName))
            } catch (_: AddOnInstaller.NoLegacyLayout) {
                InstallPreview.ComponentImport(source)
            } catch (cancelled: CancellationException) {
                throw cancelled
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
        previewJob?.cancel()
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
