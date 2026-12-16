package dev.musaed.app.data

import android.content.Context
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
        // An add-on's body is in the app's storage, not on disk, so the line names the tool that
        // hands it over. Without it the model knew a skill existed and had no way to read it, and
        // the only way in was the user typing the skill's name.
        fun render(describe: (String) -> String): String =
            lines.joinToString("\n") {
                "- ${it[0]}: ${describe(it[1])} (read: ${AddOnSkills.qualifiedName()})"
            }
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

    class NoLegacyLayout : Exception("No addon.json or SKILL.md found at the repository root")

    suspend fun inspect(input: String): AddOn {
        val ref = github.parseRepoInput(input)
            ?: throw GitHubException("Enter a GitHub repo, e.g. owner/repo")
        val info = github.repo(ref)
        val branch = info.defaultBranch

        val manifest = readManifest(ref, branch)
        val skills = collectSkillPaths(ref, branch).mapNotNull { path ->
            runCatching { github.file(ref, path, branch) }.getOrNull()
                ?.let { AddOnParser.parseSkill(path, it.text, MAX_SKILL_CHARS) }
        }

        if (skills.isEmpty() && manifest == null) {
            throw NoLegacyLayout()
        }

        val kind = when (manifest?.type?.lowercase()) {
            "كونكتور" -> AddOnKind.CONNECTOR
            "مهارة" -> AddOnKind.SKILL
            else -> if (skills.isNotEmpty()) AddOnKind.SKILL else AddOnKind.CONNECTOR
        }

        return AddOn(
            id = ref.fullName.lowercase(),
            kind = kind,
            name = manifest?.name ?: skills.firstOrNull()?.name ?: ref.name,
            description = manifest?.description ?: info.description ?: "",
            source = ref.fullName,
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

    private suspend fun readManifest(ref: RepoRef, branch: String): AddOnManifest? {
        for (path in MANIFEST_PATHS) {
            val file = runCatching { github.file(ref, path, branch) }.getOrNull() ?: continue
            AddOnParser.parseManifest(file.text)?.let { return it }
        }
        return null
    }

    private suspend fun collectSkillPaths(ref: RepoRef, branch: String): List<String> {
        val paths = mutableListOf<String>()
        val rootEntries = runCatching { github.entries(ref, "", branch) }.getOrDefault(emptyList())

        if (rootEntries.any { !it.isDir && it.name.equals("SKILL.md", ignoreCase = true) }) {
            paths += "SKILL.md"
        }
        val skillsDir = rootEntries.firstOrNull { it.isDir && it.name.equals("skills", true) }
        if (skillsDir != null) {
            val children = runCatching { github.entries(ref, "skills", branch) }.getOrDefault(emptyList())
            children.filter { it.isDir }.take(MAX_SKILLS).forEach {
                paths += "skills/${it.name}/SKILL.md"
            }
            if (children.any { !it.isDir && it.name.equals("SKILL.md", true) }) {
                paths += "skills/SKILL.md"
            }
        }
        return paths.distinct()
    }

    private companion object {
        val MANIFEST_PATHS = listOf("addon.json", "manifest.json", ".musaed/manifest.json")
        const val MAX_SKILLS = 20
        const val MAX_SKILL_CHARS = 12_000
    }
}
