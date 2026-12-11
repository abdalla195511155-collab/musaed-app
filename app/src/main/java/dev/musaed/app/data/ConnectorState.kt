package dev.musaed.app.data

import java.util.concurrent.TimeUnit

/**
 * Extra headers a connector needs, typed by the user as `Name: value` lines.
 *
 * Kept pure and separate from the screen so the parsing rules are unit tested: a header with a
 * line break in it would let a value escape its own line, and a header the transport owns
 * (`Content-Type`, `Mcp-Session-Id`) would fight the protocol.
 */
object ConnectorHeaders {

    /** Names the client sets itself; a user header must not be able to rewrite them. */
    private val RESERVED = setOf(
        "content-type",
        "content-length",
        "host",
        "accept",
        "connection",
        "transfer-encoding",
        "mcp-session-id",
        "mcp-protocol-version"
    )

    /** RFC 7230 token characters. */
    private val NAME = Regex("^[A-Za-z0-9!#$%&'*+.^_`|~-]+$")

    data class Parsed(
        val headers: Map<String, String> = emptyMap(),
        /** One plain sentence per line that was refused, so the screen can say which and why. */
        val problems: List<String> = emptyList()
    ) {
        val ok: Boolean get() = problems.isEmpty()
    }

    fun parse(text: String): Parsed {
        val headers = LinkedHashMap<String, String>()
        val problems = mutableListOf<String>()
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            val index = line.indexOf(':')
            if (index <= 0) {
                problems += "السطر \"$line\" مش بصيغة الاسم: القيمة."
                return@forEach
            }
            val name = line.substring(0, index).trim()
            val value = line.substring(index + 1).trim()
            when {
                !NAME.matches(name) -> problems += "اسم الهيدر \"$name\" فيه حروف مش مسموحة."
                name.lowercase() in RESERVED ->
                    problems += "الهيدر \"$name\" التطبيق بيظبطه بنفسه، فمش هينفع تغيّره."

                value.isEmpty() -> problems += "الهيدر \"$name\" مفيهوش قيمة."
                value.contains('\n') || value.contains('\r') ->
                    problems += "قيمة الهيدر \"$name\" فيها سطر جديد، وده مرفوض."

                else -> headers[name] = value
            }
        }
        return Parsed(headers, problems)
    }

    /** `Name: value` lines for the editor. A saved credential is never rendered back. */
    fun render(headers: Map<String, String>): String =
        headers.entries.joinToString("\n") { (name, value) -> "$name: $value" }
}

/**
 * The one sentence the connectors screen shows for a connector's state.
 *
 * It is built from what a real `tools/list` returned, so "متصل" always comes with the tool count
 * that proves it, and a failure always carries the reason instead of a bare "خطأ".
 */
object ConnectorStateText {

    fun label(state: ConnectorState?, now: Long = System.currentTimeMillis()): String {
        if (state == null || !state.known) return "لسه متجربش"
        val when_ = ago(state.at, now)
        return when (state.status) {
            ConnectorState.STATUS_CONNECTED -> "متصل · ${tools(state.toolCount)} · $when_"
            ConnectorState.STATUS_REFUSED -> "السيرفر رفض الاتصال: ${reason(state)} · $when_"
            ConnectorState.STATUS_UNREACHABLE -> "مش قادر أوصل: ${reason(state)} · $when_"
            else -> "الاختبار فشل: ${reason(state)} · $when_"
        }
    }

    fun reason(state: ConnectorState): String =
        state.reason.ifBlank { "من غير سبب واضح" }

    /** Arabic tool count: one, two, a few, or many. */
    fun tools(count: Int): String = when (count) {
        0 -> "مفيش أدوات"
        1 -> "أداة واحدة"
        2 -> "أداتين"
        in 3..10 -> "$count أدوات"
        else -> "$count أداة"
    }

    /** How long ago the test ran, in words, so a stale green line cannot look live. */
    fun ago(at: Long, now: Long = System.currentTimeMillis()): String {
        if (at <= 0L) return "من غير وقت"
        val minutes = TimeUnit.MILLISECONDS.toMinutes((now - at).coerceAtLeast(0L))
        return when {
            minutes < 1 -> "دلوقتي"
            minutes < 60 -> "من $minutes دقيقة"
            minutes < 60 * 24 -> "من ${minutes / 60} ساعة"
            else -> "من ${minutes / (60 * 24)} يوم"
        }
    }

    /** The stored state a failure produces. A server that answered is not the same as one that is down. */
    fun from(kind: McpFailureKind, message: String, now: Long = System.currentTimeMillis()): ConnectorState {
        val status = when (kind) {
            McpFailureKind.TIMEOUT, McpFailureKind.UNREACHABLE -> ConnectorState.STATUS_UNREACHABLE
            McpFailureKind.UNKNOWN -> ConnectorState.STATUS_FAILED
            else -> ConnectorState.STATUS_REFUSED
        }
        return ConnectorState(status = status, reason = message, at = now)
    }

    fun connected(toolCount: Int, now: Long = System.currentTimeMillis()): ConnectorState =
        ConnectorState(
            status = ConnectorState.STATUS_CONNECTED,
            toolCount = toolCount,
            reason = "",
            at = now
        )
}
