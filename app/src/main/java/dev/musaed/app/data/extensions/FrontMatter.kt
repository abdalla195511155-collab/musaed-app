package dev.musaed.app.data.extensions

/**
 * The front matter of a SKILL.md, read as the YAML it is.
 *
 * A plugin's front matter is not always one `key: value` per line. The reference plugins use
 * `description: >` (folded) and `description: |` (literal) across several lines, quoted values,
 * and lists under a key. Reading only the first line of those gave the model a truncated sentence
 * or the literal `>` as the skill's description, which is the one thing it chooses by.
 *
 * This is a subset of YAML, chosen by what plugin files actually contain: top-level keys, quoted
 * and block scalars, plain multi-line values, and lists. Nested keys are kept as their parent's
 * value rather than leaking into the top level, and nothing is invented for a key that is absent.
 */
object FrontMatter {

    fun parse(raw: String): Map<String, String> {
        val text = raw.replace("\r\n", "\n")
        if (!text.startsWith("---")) return emptyMap()
        val end = text.indexOf("\n---", startIndex = 3)
        if (end <= 0) return emptyMap()
        val block = text.substring(3, end).trim('\n')
        val out = LinkedHashMap<String, String>()
        val lines = block.split("\n")
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            if (line.isBlank() || line.trimStart().startsWith("#") || line.first().isWhitespace()) {
                index++
                continue
            }
            val colon = line.indexOf(':')
            if (colon <= 0) {
                index++
                continue
            }
            val key = line.substring(0, colon).trim().lowercase()
            val rest = line.substring(colon + 1).trim()
            index++
            val continuation = mutableListOf<String>()
            while (index < lines.size && (lines[index].isBlank() || lines[index].first().isWhitespace())) {
                continuation += lines[index]
                index++
            }
            while (continuation.isNotEmpty() && continuation.last().isBlank()) {
                continuation.removeAt(continuation.size - 1)
            }
            val value = when {
                rest.startsWith("|") -> literal(continuation)
                rest.startsWith(">") -> folded(continuation)
                rest.isEmpty() && continuation.isNotEmpty() -> {
                    val items = continuation.map { it.trim() }
                    if (items.all { it == "-" || it.startsWith("- ") }) {
                        items.map { unquote(it.removePrefix("-").trim()) }
                            .filter { it.isNotEmpty() }
                            .joinToString(", ")
                    } else {
                        folded(continuation)
                    }
                }
                else -> unquote(rest)
            }
            if (key.isNotEmpty()) out[key] = value
        }
        return out
    }

    /** The body of the file: everything after the front matter, unchanged. */
    fun body(raw: String): String {
        val text = raw.replace("\r\n", "\n")
        if (!text.startsWith("---")) return text
        val end = text.indexOf("\n---", startIndex = 3)
        if (end <= 0) return text
        val after = text.indexOf('\n', end + 1)
        return if (after < 0) "" else text.substring(after + 1)
    }

    /**
     * The first line of the body that says something, for a skill that declares no description.
     *
     * Headings, blank lines and comments are skipped: `# Reconciliation` names the skill again and
     * is not what it does.
     */
    fun firstLine(raw: String): String = body(raw).lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("<!--") }
        .orEmpty()

    private fun literal(lines: List<String>): String {
        if (lines.isEmpty()) return ""
        val indent = lines.filter { it.isNotBlank() }.minOfOrNull { it.takeWhile { c -> c == ' ' }.length } ?: 0
        return lines.joinToString("\n") { it.drop(indent) }.trimEnd()
    }

    private fun folded(lines: List<String>): String {
        if (lines.isEmpty()) return ""
        val indent = lines.filter { it.isNotBlank() }.minOfOrNull { it.takeWhile { c -> c == ' ' }.length } ?: 0
        return lines.joinToString(" ") { it.drop(indent).trim() }
            .replace(Regex(" +"), " ")
            .trim()
    }

    private fun unquote(value: String): String {
        if (value.length >= 2 && value.first() == '"' && value.last() == '"') {
            return value.substring(1, value.length - 1)
                .replace("\\\"", "\"")
                .replace("\\n", "\n")
                .replace("\\\\", "\\")
        }
        if (value.length >= 2 && value.first() == '\'' && value.last() == '\'') {
            return value.substring(1, value.length - 1).replace("''", "'")
        }
        return value
    }
}
