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
 * One connector an installed component declares, as the plugin's own page lists it.
 *
 * [configured] is the truth on the device: a connector the manifest names but that has no URL is
 * listed as "not connected" rather than hidden, because the user still has to set it up.
 */
data class ComponentConnector(
    val name: String,
    val host: String = "",
    val configured: Boolean = false
) {
    val state: String get() = if (configured) "مضبوط" else "مش متصل"
}

/**
 * One file inside an installed component's copy on the device, for the Files tab.
 *
 * The list comes from the install record, so it is exactly what was written: nothing that the
 * manifest claims and nothing that was not downloaded.
 */
data class ComponentFile(val path: String, val bytes: Long = 0L) {
    val name: String get() = path.substringAfterLast('/')
    val extension: String get() = name.substringAfterLast('.', "").lowercase()
    val size: String get() = when {
        bytes <= 0L -> ""
        bytes < 1024L -> "$bytes B"
        else -> "${bytes / 1024} KB"
    }

    /** Text formats the Files tab can actually show. Anything else says it cannot. */
    val readable: Boolean
        get() = extension in setOf("md", "txt", "json", "yaml", "yml", "csv", "xml", "js", "py")
}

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
    val skills: List<ComponentSkill> = emptyList(),
    val connectors: List<ComponentConnector> = emptyList(),
    val files: List<ComponentFile> = emptyList()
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
        },
        connectors = record.connectors.map {
            ComponentConnector(name = it.name, host = it.host, configured = it.configured)
        },
        files = record.active?.files?.map { ComponentFile(path = it.path, bytes = it.bytes) }
            ?: emptyList()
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

    /**
     * The label under a skills list: show the rest when some are hidden, fewer when all are shown.
     * Null when there is nothing to toggle, so a short list never shows a dead control.
     */
    fun skillToggleLabel(shown: Int, total: Int): String? = when {
        total <= shown -> if (total > 0) "عرض أقل" else null
        else -> "عرض كل الـ $total مهارات"
    }

    /** 1 ملف واحد، 2 ملفين، 3-10 ملفات، 11 وأكتر ملف. */
    fun fileCountLabel(count: Int): String = when {
        count <= 0 -> "مفيش ملفات"
        count == 1 -> "ملف واحد"
        count == 2 -> "ملفين"
        count in 3..10 -> "$count ملفات"
        else -> "$count ملف"
    }

    /**
     * The components this app can name in Arabic.
     *
     * A plugin declares a wire name - `finance` - because that is what its manifest says and what
     * an install record stores. The map names the same component «التمويل», and a person reading
     * the sheet is not reading a manifest. Only the names below are translated: a component the
     * table does not know keeps the name it declared, so nothing imported by hand is relabelled
     * into something it is not.
     */
    private val KNOWN_COMPONENTS = mapOf("finance" to "التمويل")

    /**
     * The skills this app can name in Arabic, with the one line that says what each does.
     *
     * Same rule as KNOWN_COMPONENTS: the declared name is the key, and a skill whose name is
     * Arabic already, or a name this table does not hold, passes through untouched.
     */
    private val KNOWN_SKILLS = mapOf(
        "reconciliation" to ("مطابقة كشف البنك" to "طابق الكشف مع دفتر اليومية"),
        "journal-entry" to ("تسجيل القيود اليومية" to "حوّل العمليات إلى قيود مرتبة"),
        "journal-entries" to ("تسجيل القيود اليومية" to "حوّل العمليات إلى قيود مرتبة"),
        "variance-analysis" to ("تحليل الفروقات" to "اشرح سبب أي فرق في الأرصدة"),
        "expense-report" to ("تقرير المصروفات" to "ملخص شهري جاهز للمشاركة")
    )

    /** What to call a component: the app's own Arabic name, or the one it declares. */
    fun componentName(name: String, id: String = ""): String {
        val key = name.trim().lowercase()
        KNOWN_COMPONENTS[key]?.let { return it }
        val tail = id.trim().lowercase().substringAfterLast('/').substringAfterLast(':')
        return KNOWN_COMPONENTS[tail] ?: name
    }

    /** What to call a skill: the app's own Arabic name, or the one it declares. */
    fun skillName(name: String): String = KNOWN_SKILLS[name.trim().lowercase()]?.first ?: name

    /** The one line under a skill: the app's own Arabic sentence, or the one it declares. */
    fun skillDescription(name: String, description: String): String =
        KNOWN_SKILLS[name.trim().lowercase()]?.second ?: description

    /** 1 مهارة واحدة، 2 مهارتين، 3-10 مهارات، 11 وأكتر مهارة. */
    fun arabicSkillCount(count: Int): String = when {
        count <= 0 -> "مفيش مهارات"
        count == 1 -> "مهارة واحدة"
        count == 2 -> "مهارتين"
        count in 3..10 -> "$count مهارات"
        else -> "$count مهارة"
    }
}
