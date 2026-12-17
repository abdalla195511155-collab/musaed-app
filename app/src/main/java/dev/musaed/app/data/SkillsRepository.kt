package dev.musaed.app.data

import android.content.Context
import dev.musaed.app.data.extensions.ExtensionSkills
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Loads skills from SKILL.md folders.
 *
 *  - Built-in skills ship in the APK under assets/skills/<id>/SKILL.md
 *  - User skills live under filesDir/skills/<id>/SKILL.md and can be added from the
 *    Skills screen (paste a SKILL.md) or by dropping files into the app's folder.
 *
 * A skill file is Markdown with an optional YAML front matter block:
 *
 *  ---
 *  name: Weekly review
 *  description: Summarizes the week and proposes next steps
 *  ---
 *  Instructions the model should follow...
 */
class SkillsRepository(
    context: Context,
    /** Skills an imported component brought, so a plugin's own reference files are reachable. */
    private val plugins: ExtensionSkills = ExtensionSkills()
) {


    private val appContext = context.applicationContext
    private val userDir: File = File(appContext.filesDir, "skills")
    private val prefs = appContext.getSharedPreferences("musaed_skills", Context.MODE_PRIVATE)
    private val toolJson = Json { ignoreUnknownKeys = true; isLenient = true }

    @Volatile
    private var cache: List<Skill> = emptyList()

    fun all(): List<Skill> {
        if (cache.isEmpty()) reload()
        return cache
    }

    fun reload(): List<Skill> {
        val found = mutableListOf<Skill>()

        assetSkillPaths().forEach { path ->
            val text = runCatching {
                appContext.assets.open(path).bufferedReader().use { it.readText() }
            }.getOrNull() ?: return@forEach
            val folder = skillFolder(path)
            found += parse(id = "builtin:$folder", raw = text, builtIn = true, fallbackName = folder)
        }

        userDir.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedBy { it.name }
            ?.forEach { dir ->
                val file = File(dir, "SKILL.md")
                if (file.isFile) {
                    found += parse(
                        id = "user:${dir.name}",
                        raw = file.readText(),
                        builtIn = false,
                        fallbackName = dir.name
                    )
                }
            }

        cache = found
        return found
    }

    /**
     * Paths of the bundled SKILL.md files.
     *
     * AssetManager does not agree with itself across builds and devices about what `list("skills")`
     * returns: sometimes the folder names, sometimes the file path inside them. Asking for
     * `skills/<entry>/SKILL.md` unconditionally meant every bundled skill failed to open and the
     * skills screen came up empty, so both shapes are handled here.
     */
    private fun assetSkillPaths(): List<String> {
        val entries = runCatching { appContext.assets.list("skills")?.toList() ?: emptyList() }
            .getOrDefault(emptyList())
        val paths = mutableListOf<String>()
        entries.sorted().forEach { entry ->
            if (entry.endsWith(".md", ignoreCase = true)) {
                paths += "skills/$entry"
            } else {
                val inner = runCatching {
                    appContext.assets.list("skills/$entry")?.toList() ?: emptyList()
                }.getOrDefault(emptyList())
                if (inner.any { it.equals("SKILL.md", ignoreCase = true) }) {
                    paths += "skills/$entry/SKILL.md"
                } else {
                    paths += "skills/$entry/SKILL.md"
                }
            }
        }
        return paths
    }

    /** `skills/arabic-style/SKILL.md` and `skills/arabic-style/SKILL.md/SKILL.md` both give `arabic-style`. */
    internal fun skillFolder(path: String): String = skillFolderFor(path)

    /**
     * Reads a file that belongs to a skill: the user's own folders first, then the bundled
     * assets. Used by the read_skill_file tool so a skill body can point at its references.
     */
    fun readSkillFile(path: String): Result<String> {
        SkillFiles.read(userDir, path)?.let { return Result.success(it) }
        val assetPath = "skills/" + path.trim().removePrefix("/")
        val bundled = runCatching {
            appContext.assets.open(assetPath).bufferedReader().use { it.readText() }
        }.getOrNull()
        if (bundled != null) return Result.success(bundled.take(SkillFiles.MAX_CHARS))
        // A skill that came from an imported component keeps its files in that component's
        // installed copy, so the same path is looked for there before saying it does not exist.
        plugins.readNamedFile(path)?.let { return Result.success(it.take(SkillFiles.MAX_CHARS)) }
        // Not a file: the model may be asking what a folder holds, which is how it reads a skill
        // the way Claude does - the listing first, then the file it needs.
        SkillFiles.list(userDir, path)?.let { return Result.success(it) }
        plugins.listNamed(path).takeIf { it.isNotEmpty() }?.let {
            return Result.success(SkillFiles.format(path, it))
        }
        runCatching { appContext.assets.list("skills/" + path.trim('/'))?.toList() }
            .getOrNull()?.takeIf { it.isNotEmpty() }?.let { names ->
                val base = "skills/" + path.trim('/').trimEnd('/')
                return Result.success(
                    SkillFiles.format(path, names.map { "$base/$it" to 0L })
                )
            }
        return Result.failure(
            IllegalStateException(
                "مفيش ملف بالمسار ده. المسار لازم يكون جوه مهارة متثبتة، أو " +
                    "<اسم-المكوّن>/<المسار> لملف جوه مكوّن مستورد: $path"
            )
        )
    }

    /** Handles the model's call to read_skill_file. */
    fun readSkillFileTool(tool: String, argumentsJson: String): McpToolResult {
        if (tool != SkillFiles.TOOL) return McpToolResult("Unknown tool $tool.", true)
        val path = runCatching {
            toolJson.parseToJsonElement(argumentsJson).jsonObject["path"]?.jsonPrimitive?.content
        }.getOrNull()
        if (path.isNullOrBlank()) {
            return McpToolResult("path is required, for example arabic-style/references/words.md.", true)
        }
        return readSkillFile(path).fold(
            onSuccess = { McpToolResult(it, false) },
            onFailure = { McpToolResult(it.message ?: "Could not read $path", true) }
        )
    }

    fun isEnabled(skill: Skill): Boolean = !disabledIds().contains(skill.id)

    fun setEnabled(skill: Skill, enabled: Boolean) {
        val current = disabledIds().toMutableSet()
        if (enabled) current.remove(skill.id) else current.add(skill.id)
        prefs.edit().putStringSet(KEY_DISABLED, current).apply()
    }

    /**
     * One line per enabled skill: what it is, and the file that holds it.
     *
     * The path is the part that makes the model able to choose. Claude lists each skill's name and
     * description and loads the body only when it decides the skill applies; the model reads the
     * file itself. Without the path in the line, the only way in was for the user to type the
     * name, which is the shortcut, not the mechanism.
     */
    fun catalog(maxChars: Int = 4_000): String {
        // Every enabled skill has to appear. A budget that stops halfway leaves the model unable
        // to choose the skills it was never told about, and the skill that vanishes is the one at
        // the end of the list - silently, so nothing looks wrong. The budget shortens the
        // description instead, and never the list.
        val lines = all().filter { isEnabled(it) }.map { skill ->
            val folder = skill.id.substringAfter(':')
            val description = skill.description.ifBlank { "no description" }
            listOf(skill.name, description, "$folder/SKILL.md")
        }
        if (lines.isEmpty()) return ""
        fun render(describe: (String) -> String): String = lines.joinToString("\n") {
            "- ${it[0]}: ${describe(it[1])} (read ${it[2]})"
        }
        val full = render { it }
        if (full.length <= maxChars) return full
        val firstSentence = render { text ->
            val cut = text.indexOf(". ")
            if (cut > 0) text.take(cut + 1) else text
        }
        if (firstSentence.length <= maxChars) return firstSentence
        return lines.joinToString("\n") { "- ${it[0]} (read ${it[2]})" }
    }

    fun enabledSkills(): List<Skill> = all().filter { isEnabled(it) }

    /** System-prompt block for every enabled skill, capped so prompts stay reasonable. */
    fun enabledPrompt(maxChars: Int = 12_000): String {
        val blocks = all().filter { isEnabled(it) }.map { it.promptBlock() }
        if (blocks.isEmpty()) return ""
        val builder = StringBuilder()
        for (block in blocks) {
            if (builder.length + block.length > maxChars) break
            builder.append(block).append("\n\n")
        }
        return builder.toString().trim()
    }

    /** Imports a pasted SKILL.md. Returns the saved skill or an error message. */
    fun importSkill(raw: String, fallbackName: String): Result<Skill> {
        if (raw.isBlank()) return Result.failure(IllegalArgumentException("Paste a SKILL.md first"))
        val skill = parse(id = "user:tmp", raw = raw, builtIn = false, fallbackName = fallbackName)
        if (skill.body.isBlank()) return Result.failure(IllegalArgumentException("The skill body is empty"))
        val slug = slugify(skill.name.ifBlank { fallbackName })
        return runCatching {
            val dir = File(userDir, slug)
            dir.mkdirs()
            File(dir, "SKILL.md").writeText(raw.trim() + "\n")
            reload().first { it.id == "user:$slug" }
        }
    }

    fun deleteSkill(skill: Skill): Boolean {
        if (skill.builtIn) return false
        val slug = skill.id.removePrefix("user:")
        val dir = File(userDir, slug)
        val removed = dir.deleteRecursively()
        reload()
        return removed
    }

    private fun disabledIds(): Set<String> =
        prefs.getStringSet(KEY_DISABLED, emptySet()) ?: emptySet()

    private fun parse(id: String, raw: String, builtIn: Boolean, fallbackName: String): Skill {
        val (meta, body) = splitFrontMatter(raw)
        val name = meta["name"]?.takeIf { it.isNotBlank() } ?: fallbackName
        val description = meta["description"]?.takeIf { it.isNotBlank() }
            ?: body.lineSequence().firstOrNull { it.isNotBlank() }?.take(140)
            ?: ""
        return Skill(
            id = id,
            name = name,
            description = description.trim(),
            body = body.trim(),
            builtIn = builtIn
        )
    }

    private fun splitFrontMatter(raw: String): Pair<Map<String, String>, String> {
        val normalized = raw.replace("\r\n", "\n")
        if (!normalized.startsWith("---")) return emptyMap<String, String>() to normalized
        val end = normalized.indexOf("\n---", startIndex = 3)
        if (end < 0) return emptyMap<String, String>() to normalized
        val header = normalized.substring(3, end).trim()
        val body = normalized.substring(end + 4).trimStart('\n')
        val meta = header.lineSequence()
            .mapNotNull { line ->
                val idx = line.indexOf(':')
                if (idx <= 0) null
                else line.substring(0, idx).trim() to line.substring(idx + 1).trim().trim('"', '\'')
            }
            .toMap()
        return meta to body
    }

    private fun slugify(value: String): String {
        val slug = value.lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("")
        return slug.trim('-').replace(Regex("-+"), "-").take(48).ifBlank { "مهارة" }
    }

    private companion object {
        const val KEY_DISABLED = "disabled_skill_ids"
    }
}

/** `skills/arabic-style/SKILL.md` and `skills/arabic-style/SKILL.md/SKILL.md` both give `arabic-style`. */
internal fun skillFolderFor(path: String): String =
    path.removePrefix("skills/").substringBefore('/').ifBlank { path }
