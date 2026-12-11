package dev.musaed.app.data

/**
 * Which key the next turn should try first.
 *
 * A key that just answered 429 sits out its cooldown so every turn does not fail over the same
 * way; if every key is cooling down the cooldown is ignored, because a turn with a possibly
 * rate-limited key still beats no answer at all. The active key keeps its place at the front.
 */
object KeyOrder {

    fun ordered(
        keys: List<ApiKey>,
        health: Map<String, KeyHealth>,
        activeId: String?,
        now: Long
    ): List<ApiKey> {
        val ready = keys.filter { (health[it.id]?.cooldownUntil ?: 0L) <= now }
        val pool = if (ready.isEmpty()) keys else ready
        if (activeId == null) return pool
        return pool.sortedBy { if (it.id == activeId) 0 else 1 }
    }
}
