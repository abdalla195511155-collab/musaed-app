package dev.musaed.app.data.search

import dev.musaed.app.data.McpTool
import dev.musaed.app.data.McpToolResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * `search_files`: the words the user is looking for, as passages, instead of the whole file.
 *
 * The index has answered the Files screen's search since 1.53, but the model could not ask it
 * anything: the only way to find out what was in a document was to carry the document into the
 * turn. That is the opposite of what a long file needs - it is slow, it is expensive, and on a
 * workbook of thousands of rows it is what fills the context before the work starts.
 *
 * What comes back is a short list of places: the file, its state, and the line each passage is on.
 * A passage the model can place is a passage it can go back to with read_rows or pdf_pages, and a
 * line number is what makes the second read cheap.
 */
object SearchFilesTool {

    const val TOOL = "search_files"

    /** How many files one answer reports, unless the model asks for fewer or more. */
    const val DEFAULT_LIMIT = 6
    const val MAX_LIMIT = 10

    /** Passages per file. Three is enough to place a topic without turning into a document. */
    const val PASSAGES_PER_FILE = 3

    /** The whole answer is capped: a search that answers with the file has failed at its job. */
    const val MAX_CHARS = 4_000

    val declaration = McpTool(
        name = TOOL,
        description = "Search the user's own files and the app's outputs by words, and get the " +
            "matching passages with the file name and the line number. Use this before reading " +
            "a file that may be large or when there are many files: it tells you which file holds " +
            "the thing and where in it, in a few hundred tokens, in Arabic or English. It searches " +
            "the text the app has already read; a file it could not read is named with the reason. " +
            "This is not the web search and it is not a file reader: to see the rows around a " +
            "passage, use read_rows, pdf_pages or profile_file with the file name it gives you.",
        inputSchema = """{"type":"object","properties":{""" +
            """"query":{"type":"string","description":"the words to look for, in Arabic or English"},""" +
            """"file":{"type":"string","description":"only report files whose name contains this"},""" +
            """"limit":{"type":"integer","description":"how many files to report, at most $MAX_LIMIT; $DEFAULT_LIMIT by default"}},""" +
            """"required":["query"]}""",
        readOnly = true
    )

    /** The arguments of one call, as the model wrote them. */
    data class Ask(val query: String, val file: String, val limit: Int)

    fun ask(argumentsJson: String): Ask? {
        val element = runCatching { Json.parseToJsonElement(argumentsJson) }.getOrNull()
        val object0 = element as? JsonObject ?: return null
        fun text(key: String): String =
            (object0[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val query = text("query")
        if (query.isBlank()) return null
        val limit = (object0["limit"] as? JsonPrimitive)?.intOrNull ?: DEFAULT_LIMIT
        return Ask(query = query, file = text("file"), limit = limit.coerceIn(1, MAX_LIMIT))
    }

    /**
     * One answer, in words a model can act on: which files hold the words, where in them, and
     * what could not be searched. A file with no text and a file still being read are said out
     * loud, because "no results" and "not read yet" are different answers and only one of them is
     * about the user's files.
     */
    fun answer(
        ask: Ask,
        hits: List<FileIndex.Hit>,
        content: (String) -> StoredContent?,
        waiting: Int = 0,
        broken: Boolean = false
    ): McpToolResult {
        if (broken) {
            return McpToolResult(
                "The file index could not be opened, so nothing was searched. Tell the user the " +
                    "search is not working rather than that his files hold nothing.",
                true
            )
        }
        val tokens = ArabicSearchText.tokens(ask.query)
        if (tokens.isEmpty()) {
            return McpToolResult("The query has no words to look for.", true)
        }
        val named = if (ask.file.isBlank()) hits else hits.filter {
            it.name.contains(ask.file, ignoreCase = true)
        }
        val shown = named.take(ask.limit)
        if (shown.isEmpty()) {
            return McpToolResult(emptyAnswer(ask, waiting), false)
        }

        val builder = StringBuilder()
        builder.append("search_files: \"${ask.query}\" — ${shown.size} of ${named.size} matching files")
        if (ask.file.isNotBlank()) builder.append(", name contains \"${ask.file}\"")
        builder.append(".\n")
        var cut = false
        shown.forEachIndexed { position, hit ->
            if (builder.length > MAX_CHARS) {
                cut = true
                return@forEachIndexed
            }
            builder.append("\n${position + 1}. ${hit.name} (${kindOf(hit)}, ${stateOf(hit)})\n")
            val text = content(hit.fileId)?.searchableText().orEmpty()
            val passages = ArabicSearchText.passages(text, tokens, PASSAGES_PER_FILE)
            if (passages.isEmpty()) {
                // Where the words are is decided from the name itself, not from the snippet the
                // index happened to carry: a name match with no snippet is still a name match, and
                // saying "no text" would tell the model the file is empty when its name answers.
                val inName = tokens.any { token -> hit.name.contains(token, ignoreCase = true) }
                builder.append(
                    if (hit.snippet.isNotBlank() || inName) {
                        "   the words are in its name, not in its text\n"
                    } else {
                        "   no text to search in this file\n"
                    }
                )
            } else {
                passages.forEach { passage ->
                    builder.append("   line ${passage.line}: ${passage.text}\n")
                }
            }
        }
        if (cut) builder.append("\n[The answer was cut at $MAX_CHARS characters; ask for fewer files.]\n")
        if (waiting > 0) {
            builder.append("\n$waiting file(s) are still being read, so this answer may be incomplete.\n")
        }
        return McpToolResult(builder.toString().trim(), false)
    }

    private fun emptyAnswer(ask: Ask, waiting: Int): String {
        val base = if (ask.file.isBlank()) {
            "No file holds every word of \"${ask.query}\"."
        } else {
            "No file whose name contains \"${ask.file}\" holds every word of \"${ask.query}\"."
        }
        val tail = when {
            waiting > 0 -> " $waiting file(s) are still being read, so try again in a moment."
            else -> " The files that were read do not contain it."
        }
        return base + tail
    }

    private fun kindOf(hit: FileIndex.Hit): String = when (hit.source) {
        FileIndex.SOURCE_ARTIFACT -> "the app's output"
        else -> "a file"
    }

    private fun stateOf(hit: FileIndex.Hit): String = when (hit.state) {
        FileIndex.STATE_INDEXED -> "read"
        FileIndex.STATE_NO_TEXT -> "no text: ${hit.reason.ifBlank { "nothing readable" }}"
        else -> "could not be read: ${hit.reason.ifBlank { "unknown reason" }}"
    }
}
