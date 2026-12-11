package dev.musaed.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Turns a tool call's arguments into a short readable list for the approval card, so the user
 * approves what is actually being sent instead of scanning raw JSON.
 *
 * This is a preview of the request we are about to send, not a dry run: nothing is executed and
 * the connector is not asked what it would do. That is why the card still shows the raw body too.
 */
object ApprovalPreview {

    data class Field(val name: String, val value: String)

    data class Preview(val fields: List<Field>, val hidden: Int) {
        val isEmpty: Boolean get() = fields.isEmpty()
    }

    private const val MAX_FIELDS = 8
    private const val MAX_VALUE = 140
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * The script a run_python call carries, as the card shows it. Code execution is the one call
     * where the user has to see the actual thing that will run, not a one-line summary of it, so
     * this keeps the line breaks and the first [maxChars] characters.
     */
    fun code(argumentsJson: String, maxChars: Int = 1600): String {
        val root = runCatching { json.parseToJsonElement(argumentsJson) }.getOrNull() as? JsonObject
            ?: return ""
        val raw = (root["code"] as? JsonPrimitive)?.contentOrNull.orEmpty().trimEnd()
        return if (raw.length <= maxChars) raw else raw.take(maxChars).trimEnd() + "\n..."
    }

    fun preview(argumentsJson: String): Preview {
        val root = runCatching { json.parseToJsonElement(argumentsJson) }.getOrNull() as? JsonObject
            ?: return Preview(emptyList(), 0)
        val fields = mutableListOf<Field>()
        var hidden = 0
        for ((key, value) in root) {
            if (fields.size >= MAX_FIELDS) {
                hidden++
                continue
            }
            val rendered = render(key, value)
            if (fields.size + rendered.size > MAX_FIELDS) {
                hidden += rendered.size
                continue
            }
            fields += rendered
        }
        return Preview(fields, hidden)
    }

    /** One level of nesting is flattened to `parent.child`, which is how most tool bodies read. */
    private fun render(name: String, value: JsonElement): List<Field> = when (value) {
        is JsonObject -> if (value.isEmpty()) {
            listOf(Field(name, "{}"))
        } else {
            value.entries.flatMap { (child, nested) -> listOf(Field("$name.$child", text(nested))) }
        }
        else -> listOf(Field(name, text(value)))
    }

    private fun text(value: JsonElement): String {
        val raw = when (value) {
            is JsonPrimitive -> if (value.isString) value.content else value.toString()
            is JsonArray -> if (value.all { it is JsonPrimitive }) {
                value.joinToString(", ") { (it as JsonPrimitive).let { p -> if (p.isString) p.content else p.toString() } }
            } else {
                value.toString()
            }
            is JsonObject -> value.entries.joinToString(", ") { (k, v) -> "$k: ${text(v)}" }
        }
        val clean = raw.replace("\n", " ").replace("\r", " ").trim()
        return if (clean.length > MAX_VALUE) clean.take(MAX_VALUE).trimEnd() + "..." else clean
    }
}
