package dev.musaed.app.ui.composer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.composer.AddOnComponent
import dev.musaed.app.data.composer.AddOnComponents
import dev.musaed.app.data.composer.ComponentSkill
import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.data.composer.SkillSelection
import dev.musaed.app.data.extensions.ExtensionStore
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * The add-ons the composer's "+" menu shows: every installed add-on and imported plugin, with the
 * skills each one declares.
 */
class ComposerAddOnsViewModel(
    private val addOns: AddOnStore,
    private val extensions: ExtensionStore,
    private val chat: ChatRepository
) : ViewModel() {

    val components: StateFlow<List<AddOnComponent>> =
        combine(addOns.addOns, extensions.records) { installed, records ->
            AddOnComponents.list(installed, records)
        }.stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            AddOnComponents.list(addOns.addOns.value, extensions.records.value)
        )

    fun component(id: String): AddOnComponent? = components.value.firstOrNull { it.id == id }

    /**
     * Picks a skill for the open conversation and puts its `/token` at the composer's cursor, so
     * what will be used is visible and editable before anything is sent.
     */
    fun select(component: AddOnComponent, skill: ComponentSkill) {
        chat.selectSkill(
            SelectedSkill(
                id = skill.id,
                name = skill.name,
                componentName = component.name
            )
        )
        // The skill is the conversation's now, and the composer shows it as a chip the person can
        // remove. A `/skill` token in the box made the choice look like text they had to keep
        // right, and left two ways to say the same thing.
    }
}
