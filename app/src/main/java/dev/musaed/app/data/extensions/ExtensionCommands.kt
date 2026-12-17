package dev.musaed.app.data.extensions

import dev.musaed.app.data.composer.SkillSelection

/**
 * The commands an installed Claude plugin brought: `/name` in the composer, and the file behind it.
 *
 * A command is not a skill. A skill is chosen and the model follows it; a command is typed, and its
 * body is the instruction that turn runs. The words typed after the name are the command's
 * arguments, put where the body asks for them: `$ARGUMENTS` is all of them and `$1` to `$9` are one
 * each, which is the form Claude's own commands are written in.
 */
class ExtensionCommands(
    private val records: () -> List<InstallRecord> = { emptyList() },
    private val readFile: (InstallRecord, String) -> String? = { _, _ -> null }
) {

    /** Components that are on and brought at least one command. */
    fun enabled(): List<InstallRecord> = records().filter { it.enabled && it.commands.isNotEmpty() }

    /** Every command an enabled component offers, with the component it came from. */
    fun names(): List<Pair<String, String>> = enabled().flatMap { record ->
        record.commands.map { it.name to record.name }
    }

    /** True when a token names a command, by its name or by `component:name`. */
    fun has(token: String?): Boolean = find(token) != null

    /** The command a token names, with the record that holds it. */
    fun find(token: String?): Pair<InstallRecord, PluginCommand>? {
        val needle = token?.trim()?.removePrefix("/")?.lowercase().orEmpty()
        if (needle.isEmpty()) return null
        // A bare name settles it while it is unambiguous; the qualified form settles it when two
        // plugins ship a command with the same name, exactly as it does for skills.
        val all = enabled().flatMap { record -> record.commands.map { record to it } }
        val qualified = all.filter { (record, command) ->
            SkillSelection.matchesQualified(record.name, command.name, needle)
        }
        if (qualified.size == 1) return qualified.first()
        val bare = all.filter { (_, command) -> SkillSelection.matches(command.name, needle) }
        return bare.singleOrNull()
    }

    /**
     * What a command turns into: its body, with the arguments where the body asks for them.
     *
     * Null when the token names nothing, when the component is off, or when the file behind it is
     * not on the device. The caller says which of those it was; this returns nothing rather than
     * an empty instruction that would look like a command that ran.
     */
    fun expand(token: String?, arguments: String): String? {
        val (record, command) = find(token) ?: return null
        val raw = readFile(record, command.entryPath) ?: return null
        // The front matter is the command's own description of itself, not instruction: sending it
        // put `---`, `description:` and `argument-hint:` into the turn, and into the bubble the
        // person reads, which is what the first picture of this feature showed.
        return substitute(FrontMatter.body(raw), arguments)
    }

    /** The body of one command of one component, read from the installed copy. */
    fun body(recordId: String, entryPath: String): String? {
        val record = records().firstOrNull { it.id == recordId } ?: return null
        if (!record.enabled) return null
        if (record.commands.none { it.entryPath == entryPath }) return null
        return readFile(record, entryPath)
    }

    companion object {

        const val ARGUMENTS = "\$ARGUMENTS"

        /**
         * `$ARGUMENTS` becomes everything typed after the name, `$1` to `$9` one word each.
         *
         * The positional forms are replaced from the highest number down so `$1` cannot eat the
         * front of `$10`, and a body that asks for more arguments than were typed keeps the
         * placeholder rather than being handed an empty string that reads as if it had a value.
         */
        fun substitute(body: String, arguments: String): String {
            val args = arguments.trim()
            val words = args.split(Regex("\\s+")).filter { it.isNotEmpty() }
            var out = body
            for (index in 9 downTo 1) {
                val value = words.getOrNull(index - 1) ?: continue
                out = out.replace("\$$index", value)
            }
            return out.replace(ARGUMENTS, args)
        }
    }
}
