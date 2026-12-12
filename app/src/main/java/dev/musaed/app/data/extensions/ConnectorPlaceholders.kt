package dev.musaed.app.data.extensions

/**
 * `~~category` in a plugin's files, and what this user actually has set up in that category.
 *
 * A plugin is written to be tool-agnostic: its skills say "if ~~erp or ~~data warehouse is
 * connected", and its own `CONNECTORS.md` table says which servers belong to each category. The
 * placeholder is not meant to reach the model. Musaed imported the files as they were, so the
 * model read `~~erp` and had no way to know whether anything was there - and the skill's
 * instruction to pull data automatically read as available when nothing was set up at all.
 *
 * The table is the plugin's claim about categories; the connected set is this user's. Neither is
 * guessed, and a category with nothing set up says so instead of disappearing.
 */
object ConnectorPlaceholders {

    /** Category (lowercase, without the `~~`) to the servers the plugin's own table names for it. */
    fun table(connectorsDoc: String): Map<String, List<String>> {
        val out = LinkedHashMap<String, List<String>>()
        for (line in connectorsDoc.lineSequence()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("|")) continue
            val cells = trimmed.trim('|').split('|').map { it.trim() }
            if (cells.size < 3) continue
            // The placeholder column is what the files actually contain; the header row and the
            // dashes under it have no `~~` and fall out here.
            val placeholder = cells[1].trim('`', ' ').trim()
            if (!placeholder.startsWith("~~")) continue
            val category = placeholder.removePrefix("~~").trim().lowercase()
            if (category.isEmpty()) continue
            val servers = cells[2]
                .split(',', '،')
                // Markdown footnotes: `Snowflake\*` is Snowflake.
                .map { it.replace("\\", "").replace("*", "").trim().lowercase() }
                .filter { it.isNotEmpty() && it.first().isLetter() }
            if (category !in out) out[category] = servers
        }
        return out
    }

    /**
     * Every `~~category` a text uses, once each, in the order it first appears.
     *
     * A category can be two words ("data warehouse"), so the known categories are tried longest
     * first at each placeholder. A placeholder with no known category takes the one word after it,
     * which is what the file says and all that can be known without a table.
     */
    fun used(text: String, categories: Set<String> = emptySet()): List<String> {
        val known = categories.sortedByDescending { it.length }
        val found = LinkedHashMap<String, Unit>()
        var index = 0
        while (true) {
            val start = text.indexOf("~~", index)
            if (start < 0) break
            val after = start + 2
            val hit = known.firstOrNull { category ->
                text.regionMatches(after, category, 0, category.length, ignoreCase = true)
            }
            if (hit != null) {
                found[hit] = Unit
                index = after + hit.length
                continue
            }
            var end = after
            while (end < text.length && (text[end].isLetterOrDigit() || text[end] == '-' || text[end] == '_')) {
                end++
            }
            val word = text.substring(after, end).lowercase()
            if (word.isNotEmpty()) found[word] = Unit
            index = end.coerceAtLeast(after)
        }
        return found.keys.toList()
    }

    /**
     * A short block naming what each placeholder in this text resolves to for this user, or null
     * when the text uses none.
     *
     * [connected] holds the names of the servers this user has set up, lowercased. "Set up" is the
     * honest word: a configured server is reachable-or-not when it is used, and this block must
     * not promise a connection the app has not made.
     */
    fun footer(text: String, connectorsDoc: String?, connected: Set<String>): String? {
        val table = connectorsDoc?.let { table(it) }.orEmpty()
        val categories = used(text, table.keys)
        if (categories.isEmpty()) return null
        val lines = categories.map { category ->
            val servers = table[category].orEmpty()
            val setUp = servers.filter { it in connected }
            when {
                setUp.isNotEmpty() ->
                    "- `~~$category` is ${setUp.joinToString(", ")} here, and it is set up."
                servers.isEmpty() ->
                    "- `~~$category` has nothing set up, and this plugin names no server for it."
                else ->
                    "- `~~$category` has nothing set up yet. The plugin offers " +
                        servers.joinToString(", ") + "."
            }
        }
        return "## Connectors these instructions refer to\n\n" +
            "The text above is written for whatever tool you connect in a category. This is what " +
            "this app has, so do not assume the rest:\n\n" + lines.joinToString("\n")
    }
}
