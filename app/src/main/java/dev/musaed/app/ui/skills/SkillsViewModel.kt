package dev.musaed.app.ui.skills

import androidx.lifecycle.ViewModel
import dev.musaed.app.data.Skill
import dev.musaed.app.data.SkillsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SkillsViewModel(private val skills: SkillsRepository) : ViewModel() {

    data class Row(val skill: Skill, val enabled: Boolean)

    private val _rows = MutableStateFlow<List<Row>>(emptyList())
    val rows: StateFlow<List<Row>> = _rows.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        _rows.value = skills.reload().map { Row(it, skills.isEnabled(it)) }
    }

    fun toggle(skill: Skill, enabled: Boolean) {
        skills.setEnabled(skill, enabled)
        refresh()
    }

    /** Returns an error message, or null when the import worked. */
    fun importSkill(raw: String, name: String): String? =
        skills.importSkill(raw, name).fold(
            onSuccess = { refresh(); null },
            onFailure = { it.message ?: "مش قادر أستورد المهارة دي. اتأكد إن فيها ملف SKILL.md سليم." }
        )

    fun delete(skill: Skill) {
        skills.deleteSkill(skill)
        refresh()
    }

    fun enabledPromptPreview(): String = skills.enabledPrompt()
}
