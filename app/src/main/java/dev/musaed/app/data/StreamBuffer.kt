package dev.musaed.app.data

/**
 * Collects the pieces of a streaming answer and decides when they are worth showing.
 *
 * A provider sends a fragment per token, and every fragment used to be applied to the message
 * list: a copy of every message, a copy of every conversation, and the title recomputed, per
 * token. On a long conversation that is the most expensive thing in the app during an answer, and
 * none of it makes the answer arrive any sooner.
 *
 * This holds the fragments and hands them over at most once per [flushEveryMs]. Nothing is lost:
 * whatever has not been handed over is returned by [take], which the turn calls when the stream
 * ends, so the finished message is always complete.
 *
 * Pure and clock-injected, so the rule is tested without waiting on real time.
 */
internal class StreamBuffer(
    private val flushEveryMs: Long = DEFAULT_FLUSH_MS,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val pending = StringBuilder()
    private var lastFlush = Long.MIN_VALUE

    /** The text to append now, or null when it can wait. */
    fun add(text: String): String? {
        if (text.isEmpty()) return null
        pending.append(text)
        val now = clock()
        if (lastFlush == Long.MIN_VALUE) {
            lastFlush = now
            return null
        }
        if (now - lastFlush < flushEveryMs) return null
        lastFlush = now
        return drain()
    }

    /** Everything still held. Called when the stream ends, so the message is never short. */
    fun take(): String = drain()

    private fun drain(): String {
        if (pending.isEmpty()) return ""
        val out = pending.toString()
        pending.setLength(0)
        return out
    }

    companion object {
        /** About twenty updates a second: faster than the eye reads, far slower than a token. */
        const val DEFAULT_FLUSH_MS = 50L
    }
}
