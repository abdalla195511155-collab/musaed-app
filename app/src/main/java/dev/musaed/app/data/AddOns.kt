package dev.musaed.app.data

import android.content.Context
import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.ExtensionUrl
import dev.musaed.app.data.extensions.TreeFile
import dev.musaed.app.data.extensions.TrustPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

@Serializable
enum class AddOnKind { SKILL, CONNECTOR }

@Serializable
data class AddOnSkill(
    val name: String,
    val description: String = "",
    val body: String
)

/** An installed add-on: a skill pack or a connector, installed from a public GitHub repo. */
@Serializable
data class AddOn(
    val id: String,
    val kind: AddOnKind,
    val name: String,
    val description: String,
    val source: String,
    val verified: Boolean = false,
    val version: String = "",
    val enabled: Boolean = true,
    val endpoint: String = "",
    /** The commit the install was pinned to, so an update is a visible decision. */
    val commit: String = "",
    val skills: List<AddOnSkill> = emptyList(),
    val installedAt: Long = System.currentTimeMillis()
)

/**
 * Installed add-ons, stored on the device only.
 *
 * Nothing is fetched after install: the skill bodies are copied at install time, so an
 * add-on keeps working offline and never phones home.
 */
class AddOnStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "addons.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _damaged = MutableStateFlow<DamageReport?>(null)

    /**
     * Set when the index on disk could not be read. The screen shows this instead of an empty
     * list, because "your data is damaged" and "you have no data" are not the same thing.
     */
    val damaged: StateFlow<DamageReport?> = _damaged.asStateFlow()

    /** The banner was read and closed. The kept copy of the damaged file is not touched. */
    fun dismissDamage() {
        _damaged.value = null
    }

    private val _addOns = MutableStateFlow(read())
    val addOns: StateFlow<List<AddOn>> = _addOns.asStateFlow()

    private fun read(): List<AddOn> = (when (val stored = JsonFile.load(file)) {
        is StoredText.Ok -> runCatching {
            json.decodeFromString(ListSerializer(AddOn.serializer()), stored.text)
        }.getOrElse {
            _damaged.value = DamagedData.report("الإضافات", file)
            emptyList()
        }
        is StoredText.Damaged -> {
            _damaged.value = DamagedData.report("الإضافات", file)
            emptyList()
        }
        StoredText.Missing -> emptyList()
    })
        // The badge is derived from the app's own list on every read, so an add-on cannot carry
        // a trusted label in its own JSON file any more than it could in its manifest.
        .map { it.copy(verified = TrustPolicy.isVerified(it.source)) }

    private fun write(list: List<AddOn>) {
        _addOns.value = list
        runCatching {
            JsonFile.writeAtomic(file, json.encodeToString(ListSerializer(AddOn.serializer()), list))
        }
    }

    fun install(addOn: AddOn) {
        val without = _addOns.value.filterNot { it.id == addOn.id }
        write(without + addOn.copy(verified = TrustPolicy.isVerified(addOn.source)))
    }

    fun remove(id: String) = write(_addOns.value.filterNot { it.id == id })

    fun setEnabled(id: String, enabled: Boolean) =
        write(_addOns.value.map { if (it.id == id) it.copy(enabled = enabled) else it })

    fun find(source: String): AddOn? =
        _addOns.value.firstOrNull { it.source.equals(source, ignoreCase = true) }

    /** One line per skill in every enabled add-on. No skill is dropped to fit the budget. */
    fun catalog(maxChars: Int = 4_000): String {
        val lines = _addOns.value
            .filter { it.enabled && it.kind == AddOnKind.SKILL }
            .flatMap { addOn ->
                addOn.skills.map { skill ->
                    listOf(skill.name, skill.description.ifBlank { addOn.description })
                }
            }
        if (lines.isEmpty()) return ""
        fun render(describe: (String) -> String): String =
            lines.joinToString("\n") { "- ${it[0]}: ${describe(it[1])}" }
        val full = render { it }
        if (full.length <= maxChars) return full
        val firstSentence = render { text ->
            val cut = text.indexOf(". ")
            if (cut > 0) text.take(cut + 1) else text
        }
        if (firstSentence.length <= maxChars) return firstSentence
        return lines.joinToString("\n") { "- ${it[0]}" }
    }

    fun enabledSkillBodies(maxChars: Int = 8_000): List<AddOnSkill> =
        _addOns.value.filter { it.enabled && it.kind == AddOnKind.SKILL }
            .flatMap { it.skills }
            .fold(mutableListOf<AddOnSkill>() to 0) { (acc, size), skill ->
                if (size + skill.body.length > maxChars) acc to size
                else (acc + skill).toMutableList().let { it to (size + skill.body.length) }
            }.first

}

/** Fields an add-on manifest can declare. */
data class AddOnManifest(
    val name: String? = null,
    val description: String? = null,
    val type: String? = null,
    val version: String? = null,
    /** Parsed for compatibility and never used: a manifest cannot vouch for itself. */
    val verified: Boolean = false,
    val endpoint: String? = null
)

/**
 * Pure parsing for add-on files, kept separate from the network so it can be unit tested.
 */
object AddOnParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseManifest(text: String): AddOnManifest? {
        val obj = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        fun str(key: String): String? = runCatching { obj[key]?.jsonPrimitive?.content }.getOrNull()
        val verified = runCatching { obj["verified"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() }
            .getOrNull() ?: false
        return AddOnManifest(
            name = str("name"),
            description = str("description"),
            type = str("type"),
            version = str("version"),
            verified = verified,
            endpoint = str("endpoint") ?: str("url")
        )
    }

    fun parseSkill(path: String, raw: String, maxChars: Int = 12_000): AddOnSkill {
        val normalized = raw.replace("\r\n", "\n")
        var meta = emptyMap<String, String>()
        var body = normalized
        if (normalized.startsWith("---")) {
            val end = normalized.indexOf("\n---", startIndex = 3)
            if (end > 0) {
                meta = normalized.substring(3, end).lineSequence().mapNotNull { line ->
                    val idx = line.indexOf(':')
                    if (idx <= 0) null
                    else line.substring(0, idx).trim() to line.substring(idx + 1).trim().trim('"', '\'')
                }.toMap()
                body = normalized.substring(end + 4).trimStart('\n')
            }
        }
        val folder = path.split('/').dropLast(1).lastOrNull() ?: path
        val name = meta["name"]?.takeIf { it.isNotBlank() } ?: folder
        return AddOnSkill(
            name = name,
            description = meta["description"] ?: "",
            body = body.trim().take(maxChars)
        )
    }

    /** Candidate SKILL.md paths for a repo whose root listing is known. */
    fun skillPaths(rootFileNames: List<String>, rootDirNames: List<String>): List<String> {
        val paths = mutableListOf<String>()
        if (rootFileNames.any { it.equals("SKILL.md", ignoreCase = true) }) paths += "SKILL.md"
        if (rootDirNames.any { it.equals("skills", ignoreCase = true) }) {
            paths += "skills/SKILL.md"
        }
        return paths
    }
}

/**
 * Installs add-ons from a public GitHub repo by reading it over the GitHub REST API.
 *
 * Accepted repo layouts:
 *   addon.json / manifest.json at the root -> name, description, type, version, verified
 *   SKILL.md at the root, or skills/<name>/SKILL.md -> skill bodies
 * A repo with a manifest of type "كونكتور" (or no SKILL.md at all) installs as a connector.
 */
class AddOnInstaller(private val github: GitHubClient) {

    /**
     * A repository that holds more than one plugin, and nothing at its root: the screen has to ask
     * which one before it can preview anything. Carrying the list instead of a sentence is what
     * lets the dialog offer the plugins rather than refusing the whole repository.
     */
    class ChoicesNeeded(
        val repo: String,
        val options: List<dev.musaed.app.data.extensions.PluginChoice>
    ) : Exception("$repo holds ${options.size} plugins")

    /**
     * Reads what the user pasted. The same text the library screen accepts is accepted here:
     * `owner/repo`, `owner/repo/folder`, `https://github.com/owner/repo`, a `.../tree/<ref>/<folder>`
     * link, and the `.git` clone URL GitHub hands out. A folder inside the repository is read at
     * that folder; a repository that keeps its plugins in folders and has nothing at the root
     * answers with the plugins it counted instead of "nothing to install".
     */
    suspend fun inspect(input: String): AddOn {
        val source = ExtensionUrl.parseOrThrow(input)
        val ref = RepoRef(source.owner, source.repo)
        val info = github.repo(ref)
        val branch = source.ref.ifBlank { info.defaultBranch }

        var folder = source.path
        var manifest: AddOnManifest? = null
        var skills: List<AddOnSkill> = emptyList()

        if (folder.isBlank()) {
            manifest = readManifest(ref, branch, "")
            skills = readSkills(ref, branch, "")
            if (skills.isEmpty() && manifest == null) {
                // Not a single component at the root. A Claude plugin repository keeps each plugin
                // in its own folder, so one plugin is read from its folder and several are offered.
                folder = resolvePluginFolder(ref, branch)
                manifest = readManifest(ref, branch, folder)
                skills = readSkills(ref, branch, folder)
            }
        } else {
            manifest = readManifest(ref, branch, folder)
            skills = readSkills(ref, branch, folder)
        }

        if (skills.isEmpty() && manifest == null) {
            val where = if (folder.isBlank()) ref.fullName else "${ref.fullName}/$folder"
            throw GitHubException("No addon.json and no SKILL.md found in $where")
        }

        val kind = when (manifest?.type?.lowercase()) {
            "كونكتور" -> AddOnKind.CONNECTOR
            "مهارة" -> AddOnKind.SKILL
            else -> if (skills.isNotEmpty()) AddOnKind.SKILL else AddOnKind.CONNECTOR
        }
        // The folder is part of the identity: two plugins from one repository are two add-ons, and
        // an id of only owner/repo would have the second one overwrite the first.
        val id = if (folder.isBlank()) ref.fullName.lowercase() else "${ref.fullName.lowercase()}/$folder"

        return AddOn(
            id = id,
            kind = kind,
            name = manifest?.name ?: skills.firstOrNull()?.name ?: ref.name,
            description = manifest?.description ?: info.description ?: "",
            source = if (folder.isBlank()) ref.fullName else "${ref.fullName}/$folder",
            // Not manifest.verified: a repository writing `"verified": true` in its own
            // manifest used to hand itself the badge. Trust comes from the app's list only.
            verified = TrustPolicy.isVerified(ref.fullName),
            version = manifest?.version ?: "",
            enabled = true,
            endpoint = manifest?.endpoint ?: "",
            commit = github.headCommit(ref, branch).orEmpty(),
            skills = skills
        )
    }

    /**
     * Which plugin folder inside the repository to read. One is taken as the answer; several are
     * returned as choices, counted from the tree and the repository's own catalog, so nothing is
     * claimed that was not read.
     */
    private suspend fun resolvePluginFolder(ref: RepoRef, branch: String): String {
        val commit = runCatching { github.resolveCommit(ref, branch) }.getOrNull()
            ?: throw GitHubException("No branch named \"$branch\" in ${ref.fullName}")
        val tree = github.tree(ref, commit).filter { !it.isDir }
        val files = tree.map { TreeFile(it.path, it.size, it.sha) }
        val catalogText = runCatching { github.file(ref, MARKETPLACE_CATALOG, commit).text }.getOrNull()
        val catalog = catalogText?.let { ClaudePluginReader.parseMarketplace(it) }
        val all = ClaudePluginReader.catalog(files, catalog)
            // A plugin whose files live in another repository is that repository's to offer, and
            // this reader cannot follow it from here.
            .filter { it.elsewhereUrl.isBlank() }
        val installable = all.filter { it.skills > 0 || ClaudePluginReader.hasPlugin(files, it.root) }
        return when {
            installable.size == 1 -> installable.first().root
            installable.isEmpty() -> throw GitHubException(
                "No addon.json and no SKILL.md found in ${ref.fullName}"
            )
            else -> throw ChoicesNeeded(ref.fullName, installable)
        }
    }

    private suspend fun readManifest(ref: RepoRef, branch: String, folder: String): AddOnManifest? {
        val prefix = if (folder.isBlank()) "" else "$folder/"
        for (path in MANIFEST_PATHS) {
            val file = runCatching { github.file(ref, prefix + path, branch) }.getOrNull() ?: continue
            AddOnParser.parseManifest(file.text)?.let { return it }
        }
        return null
    }

    /** The skill bodies themselves: the paths are only where to read them from. */
    private suspend fun readSkills(ref: RepoRef, branch: String, folder: String): List<AddOnSkill> =
        collectSkillPaths(ref, branch, folder).mapNotNull { path ->
            runCatching { github.file(ref, path, branch) }.getOrNull()
                ?.let { AddOnParser.parseSkill(path, it.text, MAX_SKILL_CHARS) }
        }

    private suspend fun collectSkillPaths(ref: RepoRef, branch: String, folder: String): List<String> {
        val paths = mutableListOf<String>()
        val prefix = if (folder.isBlank()) "" else "$folder/"
        val entries = runCatching { github.entries(ref, folder, branch) }.getOrDefault(emptyList())

        if (entries.any { !it.isDir && it.name.equals("SKILL.md", ignoreCase = true) }) {
            paths += prefix + "SKILL.md"
        }
        val skillsDir = entries.firstOrNull { it.isDir && it.name.equals("skills", true) }
        if (skillsDir != null) {
            val children = runCatching { github.entries(ref, prefix + "skills", branch) }
                .getOrDefault(emptyList())
            children.filter { it.isDir }.take(MAX_SKILLS).forEach {
                paths += prefix + "skills/${it.name}/SKILL.md"
            }
            if (children.any { !it.isDir && it.name.equals("SKILL.md", true) }) {
                paths += prefix + "skills/SKILL.md"
            }
        }
        return paths.distinct()
    }

    private companion object {
        const val MARKETPLACE_CATALOG = ".claude-plugin/marketplace.json"
        val MANIFEST_PATHS = listOf("addon.json", "manifest.json", ".musaed/manifest.json")
        const val MAX_SKILLS = 20
        const val MAX_SKILL_CHARS = 12_000
    }
}
