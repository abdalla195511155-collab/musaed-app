package dev.musaed.app.data

import java.io.File

/**
 * Level three of skill loading: a skill body may point at a reference file that lives next to
 * it, and the model reads that one file through a tool instead of every skill shipping its whole
 * folder into the prompt.
 *
 * Paths are relative to the skills root (`<folder>/references/notes.md`) and can never escape
 * it: no absolute paths, no `..`, and the resolved file has to sit under the root.
 */
object SkillFiles {

    /** A tool of the app's own, not a connector, so the name cannot clash with a real server. */
    const val SERVER = "musaed"
    const val TOOL = "read_skill_file"
    const val MAX_CHARS = 20_000

    val declaration = McpTool(
        name = TOOL,
        description = "Read one file that belongs to an installed skill, such as " +
            "arabic-style/references/words.md, or a file inside an imported component, " +
            "written as component-name/path, such as finance/CONNECTORS.md. The path is " +
            "relative to the skills folder. Use this when the skill's own instructions point at a " +
            "reference file and the work needs it: read that one file, not the whole folder, and " +
            "read_skill_file is not for the user's documents, which are in the chat and belong to " +
            "profile_file and the other file tools. Give it a folder - a skill's own name, or " +
            "component-name/skills/skill-name - and it lists what that folder ships instead of " +
            "reading one file, so you can see the references and examples before deciding what to " +
            "read.",
        inputSchema = """{"type":"object","properties":{"path":{"type":"string",""" +
            """"description":"path relative to the skills folder"}},"required":["path"]}""",
        readOnly = true
    )

    fun qualifiedName(): String = ToolBridge.qualified(SERVER, TOOL)

    /** The file `path` names inside `root`, or null when it is missing or points outside. */
    fun resolve(root: File, path: String): File? {
        val clean = path.trim().removePrefix("/")
        if (clean.isEmpty() || clean.contains("..")) return null
        val candidate = runCatching { File(root, clean).canonicalFile }.getOrNull() ?: return null
        val base = runCatching { root.canonicalPath }.getOrNull() ?: return null
        if (!candidate.path.startsWith(base + File.separator)) return null
        return candidate.takeIf { it.isFile }
    }

    /**
     * The text of that file, or null when it cannot be read.
     *
     * A file longer than [maxChars] is cut, and the cut is said in the text: a reference file that
     * ends mid-sentence with no word about it reads as the whole file, and the model then answers
     * from a part of it without knowing there was more.
     */
    fun read(root: File, path: String, maxChars: Int = MAX_CHARS): String? {
        val file = resolve(root, path) ?: return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        if (text.length <= maxChars) return text
        return text.take(maxChars) + "\n\n[The file is longer than one read: " +
            "$maxChars of ${text.length} characters are shown here. Ask before assuming the rest.]"
    }


    /**
     * What a folder of a skill holds, one line per file.
     *
     * A skill that ships references, examples or assets is read the way it was written to be read:
     * the model sees the folder before it decides what to open, instead of guessing paths from the
     * body. The listing is bounded - a folder of a thousand files is not a listing, it is a wall.
     */
    const val MAX_LISTED = 200

    fun list(root: File, path: String): String? {
        val clean = path.trim().removePrefix("/").trimEnd('/')
        if (clean.contains("..")) return null
        val dir = runCatching { File(root, clean).canonicalFile }.getOrNull() ?: return null
        val base = runCatching { root.canonicalPath }.getOrNull() ?: return null
        if (!dir.path.startsWith(base + File.separator) && dir.path != base) return null
        if (!dir.isDirectory) return null
        return format(clean.ifEmpty { "." }, walk(dir, clean))
    }

    /** Every file under [dir], as paths relative to the skills root, with their sizes. */
    private fun walk(dir: File, prefix: String): List<Pair<String, Long>> {
        val found = ArrayList<Pair<String, Long>>()
        fun visit(current: File) {
            if (found.size >= MAX_LISTED) return
            val children = current.listFiles()?.sortedBy { it.name } ?: return
            for (child in children) {
                if (found.size >= MAX_LISTED) return
                if (child.isDirectory) visit(child)
                else found += (prefix.trimEnd('/') + "/" + child.relativeTo(dir).path) to child.length()
            }
        }
        visit(dir)
        return found
    }

    /** The listing as the model reads it: the path it asked for, then a line per file. */
    fun format(path: String, files: List<Pair<String, Long>>): String {
        if (files.isEmpty()) return "«$path» holds no files."
        val body = files.joinToString("\n") { (name, bytes) ->
            if (bytes > 0) "- $name (${bytes}B)" else "- $name"
        }
        val more = if (files.size >= MAX_LISTED) "\n[The listing stops at $MAX_LISTED files.]" else ""
        return "Files in «$path» - read any of them with read_skill_file:\n$body$more"
    }
}
