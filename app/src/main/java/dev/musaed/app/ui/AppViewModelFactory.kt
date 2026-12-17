package dev.musaed.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import dev.musaed.app.Graph
import dev.musaed.app.ui.addons.AddOnsViewModel
import dev.musaed.app.ui.chat.ChatViewModel
import dev.musaed.app.ui.composer.ComposerAddOnsViewModel
import dev.musaed.app.ui.connectors.ConnectorViewModel
import dev.musaed.app.ui.files.FilesViewModel
import dev.musaed.app.ui.github.GitHubViewModel
import dev.musaed.app.ui.settings.SettingsViewModel
import dev.musaed.app.ui.skills.SkillsViewModel

/**
 * Builds every screen ViewModel with its dependency from [Graph].
 *
 * This is an explicit map rather than a list of initializers so that a ViewModel the UI asks for
 * and nobody registered fails with a message naming it, and so a plain unit test can assert the
 * set without touching Graph. SkillsViewModel was missing from the initializer list once, and the
 * app died the moment onboarding finished and the chat screen was built.
 */
object AppViewModels {

    private val builders: Map<Class<out ViewModel>, () -> ViewModel> = mapOf(
        ChatViewModel::class.java to {
            ChatViewModel(
                Graph.chat, Graph.settings, Graph.skills, Graph.addOns, Graph.projects,
                Graph.artifacts, Graph.ingest, Graph.extensionSkills
            )
        },
        ComposerAddOnsViewModel::class.java to {
            ComposerAddOnsViewModel(Graph.addOns, Graph.extensions, Graph.chat)
        },
        AddOnsViewModel::class.java to { AddOnsViewModel(Graph.addOns, Graph.installer) },
        GitHubViewModel::class.java to { GitHubViewModel(Graph.github) },
        SettingsViewModel::class.java to { SettingsViewModel(Graph.settings) },
        ConnectorViewModel::class.java to {
            ConnectorViewModel(
                Graph.settings,
                Graph.mcp,
                Graph.audit,
                records = { Graph.extensions.records.value }
            )
        },
        SkillsViewModel::class.java to { SkillsViewModel(Graph.skills) },
        FilesViewModel::class.java to {
            FilesViewModel(
                Graph.fileRecords, Graph.ingest, Graph.appContext, Graph.artifacts, Graph.projects,
                workspace = Graph.fileWorkspace
            )
        }
    )

    /** For tests: every ViewModel the screens are allowed to ask for. */
    val supported: Set<Class<out ViewModel>> get() = builders.keys

    fun create(modelClass: Class<out ViewModel>): ViewModel =
        builders[modelClass]?.invoke()
            ?: throw IllegalArgumentException("No ViewModel builder registered for ${modelClass.name}")
}

val AppViewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        AppViewModels.create(modelClass) as T
}
