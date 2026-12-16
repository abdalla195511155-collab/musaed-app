package dev.musaed.app.data

/**
 * `read_addon_skill`: the body of an add-on's skill, on request.
 *
 * An add-on's skills live in the app's own storage rather than on disk, so the catalogue used to
 * list their names with nothing behind them: the model could see that a skill existed and had no
 * way to read it, and the only way in was the user typing the skill's name into the message. The
 * plugin skills have had this door all along, which is `read_skill_file`; this is the same door
 * for the skills that are held in memory.
 *
 * It only reads, so it is declared read-only and asks for no approval.
 */
object AddOnSkills {

    /** A tool of the app's own, sharing the built-in server name with [SkillFiles] and [ArtifactWriter]. */
    const val SERVER = "musaed"
    const val TOOL = "read_addon_skill"

    val declaration = McpTool(
        name = TOOL,
        description = "Read the full instructions of an installed add-on skill, by the name the " +
            "catalog lists. Do this before starting work that matches the skill: the catalog line " +
            "is a summary, and the body says how the job is done.",
        inputSchema = """{"type":"object","properties":{"name":{"type":"string",""" +
            """"description":"the skill's name, as the catalog lists it"}},"required":["name"]}""",
        readOnly = true
    )

    fun qualifiedName(): String = ToolBridge.qualified(SERVER, TOOL)

    /** Every enabled add-on skill's name, in the order the catalogue lists them. */
    fun names(addOns: AddOnStore): List<String> =
        addOns.addOns.value
            .filter { it.enabled && it.kind == AddOnKind.SKILL }
            .flatMap { addOn -> addOn.skills.map { it.name } }
            .filter { it.isNotBlank() }

    /**
     * The body of the skill `name` names, or null when no enabled add-on offers it.
     *
     * The comparison ignores case and surrounding space, because the name travels through a model
     * that may copy it either way, and a skill that exists must not read as missing.
     */
    fun body(addOns: AddOnStore, name: String): String? {
        val wanted = name.trim().lowercase()
        if (wanted.isEmpty()) return null
        return addOns.addOns.value
            .filter { it.enabled && it.kind == AddOnKind.SKILL }
            .flatMap { it.skills }
            .firstOrNull { it.name.trim().lowercase() == wanted }
            ?.body
            ?.takeIf { it.isNotBlank() }
    }
}
