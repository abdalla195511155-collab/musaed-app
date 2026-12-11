package dev.musaed.app.data.extensions

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One tool a plugin declares: an HTTP request template the app builds and sends itself.
 *
 * This is the shape section 5.2 of the platform plan gives a plugin's `tools[]`, and it is why a
 * plugin can hand the model a real tool without a line of downloaded code: the component declares
 * the request, the app sends it inside the hosts the user granted.
 */
@Serializable
data class ExtensionTool(
    val name: String,
    val description: String = "",
    /** "read", "write" or "send". The app still asks when the name looks like a write. */
    val sensitivity: String = "read",
    val method: String = "GET",
    /** Path on the component's endpoint, with `{arg}` placeholders filled from the call. */
    val path: String = "",
    /** Values may contain `${secret.name}`, replaced at call time and never logged. */
    val headers: Map<String, String> = emptyMap(),
    val body: String = "",
    /** Field name -> a small JSON path like `$.rate`, used to shape what the model sees. */
    val response: Map<String, String> = emptyMap()
) {
    val isReadOnly: Boolean get() = sensitivity == "read"

    companion object {
        val METHODS = setOf("GET", "POST", "PUT", "PATCH", "DELETE")
        val SENSITIVITIES = setOf("read", "write", "send")
        val NAME = Regex("^[a-z][a-z0-9_]{0,39}$")
    }
}

/** The JSON schema the model is given for a declared tool, built from its path placeholders. */
object ToolSchema {

    private val PLACEHOLDER = Regex("\\{([a-zA-Z0-9_]+)\\}")

    fun placeholders(tool: ExtensionTool): List<String> =
        PLACEHOLDER.findAll(tool.path).map { it.groupValues[1] }.distinct().toList()

    fun forTool(tool: ExtensionTool): String {
        val names = placeholders(tool)
        if (names.isEmpty()) return """{"type":"object","properties":{}}"""
        val properties = names.joinToString(",") { "\"$it\":{\"type\":\"string\"}" }
        val required = names.joinToString(",") { "\"$it\"" }
        return """{"type":"object","properties":{$properties},"required":[$required]}"""
    }
}

/** A small JSON path reader: `$.a.b`, `$.items[0].name`. Anything else returns null. */
object JsonPath {

    fun read(element: JsonElement, path: String): JsonElement? {
        var current: JsonElement = element
        for (token in tokens(path)) {
            current = if (token.startsWith("[")) {
                val index = token.removeSurrounding("[", "]").toIntOrNull() ?: return null
                (current as? JsonArray)?.getOrNull(index) ?: return null
            } else {
                (current as? JsonObject)?.get(token) ?: return null
            }
        }
        return current
    }

    fun text(element: JsonElement, path: String): String? = read(element, path)?.let { value ->
        when (value) {
            is JsonPrimitive -> value.content
            else -> value.toString()
        }
    }

    private fun tokens(path: String): List<String> {
        val clean = path.trim().removePrefix("$").removePrefix(".")
        if (clean.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        var buffer = StringBuilder()
        for (ch in clean) {
            when (ch) {
                '.' -> {
                    if (buffer.isNotEmpty()) {
                        out += buffer.toString()
                        buffer = StringBuilder()
                    }
                }

                '[' -> {
                    if (buffer.isNotEmpty()) {
                        out += buffer.toString()
                        buffer = StringBuilder()
                    }
                    buffer.append('[')
                }

                ']' -> {
                    buffer.append(']')
                    out += buffer.toString()
                    buffer = StringBuilder()
                }

                else -> buffer.append(ch)
            }
        }
        if (buffer.isNotEmpty()) out += buffer.toString()
        return out
    }
}
