package dev.musaed.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * What the app decided about one tool call.
 *
 * It travels from the code that made the decision, and it is never read back out of what a tool
 * printed. A blocked call, a declined one and an approval nobody answered all produce text that
 * reads like an ordinary answer, so a verdict inferred from the result says "allow" for calls that
 * never ran - the one thing an audit log must not do. When nothing decided, the row says so.
 */
enum class ToolDecision(val wire: String) {
    /** Offered, needed no prompt, and ran. */
    ALLOWED("allow"),

    /** «السماح للكل» is on, so the call ran without asking. It says why, which [ALLOWED] does not. */
    ALLOWED_BY_SETTING("allow_all"),

    /** The call is outside the tools the skill in play declared. Nothing ran, and nobody was asked. */
    OUT_OF_SCOPE("out_of_scope"),

    /** The user said yes at the approval card, and it ran. */
    APPROVED("approved"),

    /** The user said no at the approval card. Nothing ran. */
    DECLINED("deny"),

    /** The policy for this tool is block. It was never offered and never ran. */
    BLOCKED("blocked"),

    /** The approval card expired with no answer. Nothing ran, and nobody decided. */
    NO_ANSWER("no_answer"),

    /** Nothing in the app decided: an unknown tool name, or a call that never reached a decision. */
    UNKNOWN("unknown");

    companion object {
        /** A decision as it was stored. A value this build does not know reads as [UNKNOWN]. */
        fun of(wire: String): ToolDecision = entries.firstOrNull { it.wire == wire } ?: UNKNOWN
    }
}

/** One tool the model ran, kept so "what did it actually do on my account" has an answer. */
@Serializable
data class ToolCallEntry(
    val id: String = UUID.randomUUID().toString(),
    val connector: String,
    val tool: String,
    val argumentsJson: String = "{}",
    val result: String = "",
    val isError: Boolean = false,
    val decision: String = "ask",
    val durationMs: Long = 0,
    val at: Long = System.currentTimeMillis()
)

class AuditStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "tool-audit.json")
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

    private val _entries = MutableStateFlow(read())
    val entries: StateFlow<List<ToolCallEntry>> = _entries.asStateFlow()

    private fun read(): List<ToolCallEntry> = when (val stored = JsonFile.load(file)) {
        is StoredText.Ok -> runCatching {
            json.decodeFromString(ListSerializer(ToolCallEntry.serializer()), stored.text)
        }.getOrElse {
            _damaged.value = DamagedData.report("سجل الأدوات", file)
            emptyList()
        }
        is StoredText.Damaged -> {
            _damaged.value = DamagedData.report("سجل الأدوات", file)
            emptyList()
        }
        StoredText.Missing -> emptyList()
    }

    private fun write(list: List<ToolCallEntry>) {
        _entries.value = list.sortedByDescending { it.at }
        runCatching { JsonFile.writeAtomic(file, json.encodeToString(ListSerializer(ToolCallEntry.serializer()), list)) }
    }

    fun record(entry: ToolCallEntry) {
        // Keep the newest 500: enough to answer the question without growing without limit.
        write((_entries.value + entry).sortedByDescending { it.at }.take(500))
    }

    fun forConnector(name: String): List<ToolCallEntry> =
        _entries.value.filter { it.connector == name }.sortedByDescending { it.at }

    fun clear() = write(emptyList())
}
