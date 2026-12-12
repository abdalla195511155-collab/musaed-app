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

    /** One row of the plugin's own table: what it includes, and what else it suggests. */
    data class Category(val included: List<String> = emptyList(), val others: List<String> = emptyList())

    /** Category (lowercase, without the `~~`) to what the plugin's own table says about it. */
    fun table(connectorsDoc: String): Map<String, Category> {
        val out = LinkedHashMap<String, Category>()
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
            fun names(cell: String): List<String> = cell
                .split(',', '،')
                // Markdown footnotes: `Snowflake\*` is Snowflake.
                // Kept as the plugin writes them: "NetSuite" is a name, and the model reads it.
                .map { it.replace("\\", "").replace("*", "").trim() }
                .filter { it.isNotEmpty() && it.first().isLetter() }
            if (category !in out) {
                out[category] = Category(names(cells[2]), cells.getOrNull(3)?.let { names(it) }.orEmpty())
            }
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
            val row = table[category] ?: Category()
            val setUp = row.included.filter { it.lowercase() in connected }
            val offers = row.included.joinToString(", ")
            val others = row.others.joinToString(", ")
            val line = when {
                setUp.isNotEmpty() -> "- `~~$category` is ${setUp.joinToString(", ")} here, and it is set up."
                row.included.isNotEmpty() -> "- `~~$category` has nothing set up yet. The plugin offers $offers."
                row.others.isNotEmpty() ->
                    "- `~~$category` has nothing set up, and the plugin names no server of its own for " +
                        "it. It suggests $others."
                else -> "- `~~$category` has nothing set up, and the plugin names nothing for it."
            }
            line
        }
        return "## Connectors these instructions refer to\n\n" +
            "The text above is written for whatever tool you connect in a category. This is what " +
            "this app has, so do not assume the rest:\n\n" + lines.joinToString("\n")
    }
}
