package dev.musaed.app.data.extensions

/**
 * The skills an installed Claude plugin brought, ready for the system prompt.
 *
 * A plugin's skills are ordinary SKILL.md files: the catalog is the name and the description
 * (cheap, always present) and a body is loaded only when the message names that skill. The body
 * is read from the installed copy on disk, so the prompt never depends on GitHub being reachable.
 */
class ExtensionSkills(
    private val records: () -> List<InstallRecord> = { emptyList() },
    private val readFile: (InstallRecord, String) -> String? = { _, _ -> null },
    /**
     * The servers this user has set up, by name. A plugin's files talk about categories
     * (`~~data warehouse`), and the model has to be told which of them exist here.
     */
    private val connected: () -> Set<String> = { emptySet() }
) {

    /**
     * A plugin file with the connector note it needs, when it uses `~~category`.
     *
     * The text is handed over as the plugin wrote it and the note follows it, so nothing in the
     * plugin's own instructions is rewritten and nothing is claimed on its behalf.
     */
    private fun withConnectors(record: InstallRecord, text: String): String {
        val prepared = substitutePluginRoot(record, substituteUserConfig(record, text))
        if (!prepared.contains("~~")) return prepared
        // The installed copy keeps the component's own folder in the path, and older installs did
        // not, so both layouts are tried before the note is dropped.
        val doc = listOf(
            "CONNECTORS.md",
            record.name.trim('/') + "/CONNECTORS.md",
            record.sourcePath.trim('/') + "/CONNECTORS.md"
        )
            .filter { it.isNotBlank() }
            .firstNotNullOfOrNull { readFile(record, it) }
        val footer = ConnectorPlaceholders.footer(
            text = prepared,
            connectorsDoc = doc,
            connected = connected().map { it.trim().lowercase() }.toSet()
        ) ?: return prepared
        return prepared.trimEnd() + "\n\n" + footer + "\n"
    }

    /**
     * `${user_config.KEY}` is a value the plugin expects a person to give it.
     *
     * The app does not collect them yet, so a default the plugin declared is used and anything
     * else says plainly that it is not set: the placeholder never reaches the model as if it were
     * a value, and the review screen names the same fields before the install.
     */
    private fun substituteUserConfig(record: InstallRecord, text: String): String {
        if (!text.contains(USER_CONFIG)) return text
        var out = text
        for (field in record.userConfig) {
            val placeholder = USER_CONFIG + field.key + "}"
            if (!out.contains(placeholder)) continue
            val value = if (field.hasDefault) field.default else "غير مضبوط (${field.key})"
            out = out.replace(placeholder, value)
        }
        // A file can name a key the manifest never declared. It is still not a value.
        return UNDECLARED_USER_CONFIG.replace(out) { found ->
            "غير مضبوط (${found.groupValues[1]})"
        }
    }

    /**
     * `${CLAUDE_PLUGIN_ROOT}` is where the plugin is installed, and a file that says it means the
     * real place. Musaed handed the placeholder to the model as written, so a path built from it
     * pointed nowhere. The installed component's own folder is what it stands for here.
     */
    private fun substitutePluginRoot(record: InstallRecord, text: String): String {
        if (!text.contains(CLAUDE_PLUGIN_ROOT)) return text
        val root = record.name.trim('/').ifBlank { record.sourcePath.trim('/') }
        return text.replace(CLAUDE_PLUGIN_ROOT, root)
    }

    /**
     * One line per skill of every enabled component: what it is, and how to read it.
     *
     * The path is `<component>/<path inside it>`, which is the form `read_skill_file` resolves,
     * so the model can choose a skill from its description and then read the file itself instead
     * of waiting for the user to type the name.
     */
    fun catalog(maxChars: Int = 8_000): String {
        // Every installed skill has to appear. A budget that silently stops halfway leaves the
        // model unable to choose the skills it was never told about, and the plugin's own order
        // decides which ones vanish. So the budget shortens descriptions, never the list.
        val entries = enabled().flatMap { record ->
            // `disable-model-invocation: true` is the user's skill, not the model's: it stays out
            // of this list so the model cannot reach for it, and stays in the `/` menu.
            record.skills.filter { it.modelInvocable }.map { skill ->
                // entryPath is the path as installed, which is what read_skill_file resolves and
                // what the model has to be given: the plugin's own folder is already part of it.
                listOf(
                    skill.name,
                    listOf(skill.description.ifBlank { record.description }, skill.whenToUse)
                        .filter { it.isNotBlank() }
                        .joinToString(" "),
                    // A forked skill is not read into this conversation: the model asks for it by
                    // name and gets its answer back, so the line says how to reach it.
                    if (skill.fork) {
                        "run it with ${ForkedSkill.qualifiedName()} and skill \"${skill.name}\""
                    } else {
                        "read ${skill.entryPath}"
                    }
                )
            }
        }
        if (entries.isEmpty()) return ""
        fun render(description: (String) -> String): String = entries.joinToString("\n") {
            "- ${it[0]}: ${description(it[1])} (${it[2]})"
        }
        val full = render { it }
        if (full.length <= maxChars) return full
        val firstSentence = render { text ->
            val cut = text.indexOf(". ")
            if (cut > 0) text.take(cut + 1) else text
        }
        if (firstSentence.length <= maxChars) return firstSentence
        return entries.joinToString("\n") { "- ${it[0]} (${it[2]})" }
    }

    /** The skills that asked to run in their own context, with the component they came from. */
    fun forked(): List<Pair<InstallRecord, PluginSkill>> = enabled().flatMap { record ->
        record.skills.filter { it.fork && it.modelInvocable }.map { record to it }
    }

    /**
     * What a skill says about how it runs: its own model, and the tools it is allowed.
     *
     * Empty model means the conversation's own; an empty tool list means no restriction, which is
     * the same as Claude's default and the opposite of "no tools at all".
     */
    fun policy(recordId: String, entryPath: String): SkillPolicy? {
        val record = records().firstOrNull { it.id == recordId } ?: return null
        val skill = record.skills.firstOrNull { it.entryPath == entryPath } ?: return null
        return SkillPolicy(model = skill.model, allowedTools = skill.allowedTools)
    }

    /** Bodies for the skills this message named, within a character budget. */
    fun bodies(userText: String, mentioned: String?, maxChars: Int = 8_000): List<String> {
        val lower = userText.lowercase()
        val token = mentioned?.lowercase()
        val out = mutableListOf<String>()
        var size = 0
        for (record in enabled()) {
            for (skill in record.skills) {
                val name = skill.name.lowercase()
                val hit = name == token || (lower.isNotBlank() && lower.contains(name))
                if (!hit) continue
                val body = readFile(record, skill.entryPath) ?: continue
                val remaining = maxChars - size
                if (remaining <= 0) return out
                // A skill the message named is loaded even when its file is bigger than the
                // budget: the budget trims the text, it does not drop the skill.
                val trimmed = if (body.length > remaining) body.take(remaining) else body
                size += trimmed.length
                out += "## Skill: ${skill.name}\n$trimmed"
            }
        }
        return out
    }

    /**
     * The skill an installed component's file belongs to, when the file is its SKILL.md.
     *
     * The model reads a skill's SKILL.md to follow it, and that read is the choice: this is how the
     * app knows which skill it picked, to show it and to let the user correct it.
     */
    fun chosenBy(path: String): dev.musaed.app.data.composer.SelectedSkill? {
        val clean = path.trim().removePrefix("/").trimEnd('/')
        if (!clean.endsWith("SKILL.md", ignoreCase = true)) return null
        for (record in enabled()) {
            val skill = record.skills.firstOrNull { candidate ->
                candidate.entryPath.trimEnd('/').equals(clean, ignoreCase = true) ||
                    clean.endsWith("/" + candidate.entryPath.trimEnd('/'), ignoreCase = true) ||
                    clean.endsWith("/" + candidate.folder.trimEnd('/') + "/SKILL.md", ignoreCase = true)
            } ?: continue
            return dev.musaed.app.data.composer.SelectedSkill(
                id = dev.musaed.app.data.composer.SkillSelection.pluginSkillId(record.id, skill.entryPath),
                name = skill.name,
                componentName = record.name
            )
        }
        return null
    }

    /** The body for an explicit `/skill-name`, or null when no installed plugin has it. */
    fun resolve(token: String?): String? {
        if (token == null) return null
        val needle = token.lowercase()
        for (record in enabled()) {
            val skill = record.skills.firstOrNull {
                it.name.lowercase() == needle || it.folder.substringAfterLast('/').lowercase() == needle
            } ?: continue
            val body = readFile(record, skill.entryPath) ?: continue
            return "## Skill: ${skill.name}\n$body"
        }
        return null
    }

    /**
     * The SKILL.md text of one skill of one installed component, read from the installed copy.
     * Null when the record is gone, disabled, or no longer declares that file.
     */
    fun body(recordId: String, entryPath: String): String? {
        val record = records().firstOrNull { it.id == recordId } ?: return null
        if (!record.enabled) return null
        if (record.skills.none { it.entryPath == entryPath }) return null
        val text = readFile(record, entryPath) ?: return null
        return withConnectors(record, RelativeLinks.rewrite(text, entryPath, record.name))
    }

    /**
     * Every file an installed component ships under [path], for the listing read_skill_file gives
     * before the model guesses a name.
     */
    fun listNamed(path: String): List<Pair<String, Long>> {
        val clean = path.trim().removePrefix("/").trimEnd('/')
        if (clean.isEmpty()) return emptyList()
        val cut = clean.indexOf('/')
        val component = (if (cut <= 0) clean else clean.substring(0, cut)).lowercase()
        val rest = if (cut <= 0) "" else clean.substring(cut + 1).trim().trimEnd('/')
        val record = enabled().firstOrNull { it.name.lowercase() == component } ?: return emptyList()
        val wanted = listOf(rest, record.sourcePath.trim('/') + "/" + rest)
        // The files of the active version: an InstallRecord keeps its versions for rollback, and
        // only the active one is what the model is looking at.
        val files = record.active?.files ?: emptyList()
        return files.map { it.path to it.bytes }
            .filter { (file, _) ->
                wanted.any { prefix ->
                    prefix.isEmpty() || file == prefix || file.startsWith(prefix.trimEnd('/') + "/")
                }
            }
            .sortedBy { it.first }
    }

    /**
     * A file that belongs to an installed component, addressed as `<component>/<path>`.
     *
     * The skill body of an imported plugin points at files next to it, and those files are in the
     * installed copy, not in the app's own skills folder. Without this the model was told the file
     * did not exist while it sat on disk. The installed copy's own layout is not the model's
     * business, so each plausible base is tried and the first hit wins.
     */
    fun readNamedFile(path: String): String? {
        val clean = path.trim().removePrefix("/")
        if (clean.isEmpty()) return null
        val cut = clean.indexOf('/')
        if (cut <= 0) return null
        val component = clean.substring(0, cut).lowercase()
        val rest = clean.substring(cut + 1).trim()
        if (rest.isEmpty()) return null
        val record = enabled().firstOrNull { it.name.lowercase() == component } ?: return null
        // A path may move around inside its own component - `skills/x/../y/SKILL.md` is a path a
        // person would write - but it may not climb out of it, and the resolver is where that is
        // decided rather than a blanket refusal of `..`.
        val inside = RelativeLinks.resolve(rest, "") ?: return null
        val candidates = listOf(inside, record.sourcePath.trim('/') + "/" + inside, "$component/$inside")
        for (candidate in candidates) {
            if (candidate.isBlank()) continue
            readFile(record, candidate)?.let {
                return RelativeLinks.rewrite(it, "$component/$inside", record.name)
            }
        }
        return null
    }

    /** Every skill name an enabled component offers, for `/token` matching. */
    fun names(): List<Pair<String, String>> = enabled().flatMap { record ->
        record.skills.map { it.name to record.name }
    }

    /**
     * Skills a plugin hid from the user's `/` list. The model still sees them in the catalog: that
     * is what `user-invocable: false` means, and hiding one from the model as well would make the
     * plugin's own routing instructions point at nothing.
     */
    fun hiddenNames(): Set<String> = enabled()
        .flatMap { it.skills }
        .filter { !it.userInvocable }
        .map { it.name.trim().lowercase() }
        .toSet()

    /** Skills the model can see right now: enabled records only. */
    fun enabled(): List<InstallRecord> = records().filter { it.enabled && it.skills.isNotEmpty() }
}

/** A skill's own instructions about the model and the tools it runs with. */
data class SkillPolicy(
    val model: String = "",
    val allowedTools: List<String> = emptyList()
)

/** The prefix a plugin's files use for a value the user was expected to supply. */
const val USER_CONFIG = "\${user_config."

/** The same placeholder in a file, including keys the manifest never declared. */
private val UNDECLARED_USER_CONFIG = Regex("\\$\\{user_config\\.([A-Za-z0-9_.-]+)}")

/** The placeholder a plugin's own files use for the place it is installed. */
const val CLAUDE_PLUGIN_ROOT = "\${CLAUDE_PLUGIN_ROOT}"
