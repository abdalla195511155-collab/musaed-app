package dev.musaed.app.ui.chat

import dev.musaed.app.data.Artifact
import dev.musaed.app.data.ChatMessage

/**
 * Which files a turn may show a card for.
 *
 * Only a call that returned successfully is bound to a file, and only by the file's own id: the
 * binding is written when the call returns, so an older turn that wrote the same name cannot
 * claim it and a failed call has nothing to show. The assistant's words are never read here.
 */
object ChatArtifacts {

    fun forTurn(message: ChatMessage, artifacts: List<Artifact>): List<Artifact> {
        if (message.role != ChatMessage.Role.ASSISTANT) return emptyList()
        val ids = message.toolCalls.map { it.id }.toSet()
        if (ids.isEmpty()) return emptyList()
        return artifacts.filter { it.callId != null && it.callId in ids }
    }
}

/**
 * A tool result as one short line, with the whole body kept behind a tap.
 *
 * A reconciliation answer runs to two hundred thousand characters, and the chat drew the first
 * twelve hundred of them in monospace under every step. The step is what the person needs while
 * the turn runs; the body is there when they ask for it.
 */
object ChatToolSummary {

    const val DETAIL_CHARS = 1200

    /** The first line that says something, trimmed to a length a phone can read at a glance. */
    fun line(text: String, limit: Int = 90): String {
        val first = text.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
        if (first.isEmpty()) return "خلص من غير نتيجة"
        return if (first.length <= limit) first else first.take(limit - 1).trimEnd() + "…"
    }

    /** True when there is more to the result than the line shows. */
    fun hasDetail(text: String): Boolean = text.length > line(text).length + 40

    /** The body the person sees when they ask for it: the same cap the screen used before. */
    fun detail(text: String): String = text.take(DETAIL_CHARS)
}
