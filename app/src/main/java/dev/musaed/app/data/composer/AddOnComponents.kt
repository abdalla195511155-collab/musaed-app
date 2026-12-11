package dev.musaed.app.data.composer

import dev.musaed.app.data.AddOn
import dev.musaed.app.data.AddOnKind
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.InstallRecord

/**
 * One skill a component declares, as the per-add-on list shows it.
 *
 * [id] is what a conversation stores when the skill is picked, so it has to stay stable across
 * launches: it is built from the add-on id plus the skill name, or the plugin id plus the path of
 * the SKILL.md inside the installed copy.
 */
data class ComponentSkill(
    val id: String,
    val name: String,
    val description: String,
    /** Path of the SKILL.md in the installed copy. Blank for an add-on skill kept in its record. */
    val entryPath: String = ""
)

/**
 * One installed thing the add-ons screen lists.
 *
 * Two kinds of install land in the same list because they are the same thing to the user: an
 * add-on imported from `addon.json` / `SKILL.md` (data/AddOns.kt) and a Claude plugin imported
 * through the extension importer (data/extensions). Both declare skills, and the list is built
 * from what each one actually declares.
 */
data class AddOnComponent(
    val id: String,
    val name: String,
    val description: String,
    val source: String,
    val kind: ComponentKind,
    val enabled: Boolean,
    val verified: Boolean,
    val version: String = "",
    val commit: String = "",
    val skills: List<ComponentSkill> = emptyList()
) {
    val status: String get() = AddOnComponents.status(enabled, kind, skills.size)
    val hasSkills: Boolean get() = skills.isNotEmpty()
}

/** Pure mapping and wording, so the list can be tested without a device or a network. */
object AddOnComponents {

    const val ADDON_PREFIX = "addon:"
    const val PLUGIN_PREFIX = "plugin:"

    /** Everything installed, add-ons and imported plugins together, by name. */
    fun list(addOns: List<AddOn>, records: List<InstallRecord>): List<AddOnComponent> =
        (addOns.map { fromAddOn(it) } + records.map { fromRecord(it) })
            .sortedWith(compareBy({ it.name.lowercase() }, { it.id }))

    fun find(id: String, addOns: List<AddOn>, records: List<InstallRecord>): AddOnComponent? =
        list(addOns, records).firstOrNull { it.id == id }

    fun fromAddOn(addOn: AddOn): AddOnComponent = AddOnComponent(
        id = ADDON_PREFIX + addOn.id,
        name = addOn.name,
        description = addOn.description,
        source = addOn.source,
        kind = if (addOn.kind == AddOnKind.CONNECTOR) ComponentKind.CONNECTOR else ComponentKind.SKILL,
        enabled = addOn.enabled,
        verified = addOn.verified,
        version = addOn.version,
        commit = addOn.commit,
        skills = addOn.skills.map { skill ->
            ComponentSkill(
                id = SkillSelection.addOnSkillId(addOn.id, skill.name),
                name = skill.name,
                description = skill.description
            )
        }
    )

    fun fromRecord(record: InstallRecord): AddOnComponent = AddOnComponent(
        id = PLUGIN_PREFIX + record.id,
        name = record.name,
        description = record.description,
        source = record.source,
        kind = kindOf(record.type),
        enabled = record.enabled,
        verified = record.verified,
        version = record.version,
        commit = record.commit,
        skills = record.skills.map { skill ->
            ComponentSkill(
                id = SkillSelection.pluginSkillId(record.id, skill.entryPath),
                name = skill.name,
                description = skill.description,
                entryPath = skill.entryPath
            )
        }
    )

    fun kindOf(type: String): ComponentKind = when (type.trim().lowercase()) {
        "plugin" -> ComponentKind.PLUGIN
        "connector" -> ComponentKind.CONNECTOR
        "workflow" -> ComponentKind.WORKFLOW
        "skill" -> ComponentKind.SKILL
        else -> ComponentKind.UNKNOWN
    }

    /** The one line under a component's name: is it on, and what does it bring. */
    fun status(enabled: Boolean, kind: ComponentKind, skillCount: Int): String {
        val state = if (enabled) "مفعّل" else "موقوف"
        val what = when {
            skillCount > 0 -> arabicSkillCount(skillCount)
            kind == ComponentKind.CONNECTOR -> "كونكتور"
            else -> "مفيهاش مهارات"
        }
        return "$state · $what"
    }

    /** 1 مهارة واحدة، 2 مهارتين، 3-10 مهارات، 11 وأكتر مهارة. */
    fun arabicSkillCount(count: Int): String = when {
        count <= 0 -> "مفيش مهارات"
        count == 1 -> "مهارة واحدة"
        count == 2 -> "مهارتين"
        count in 3..10 -> "$count مهارات"
        else -> "$count مهارة"
    }
}
