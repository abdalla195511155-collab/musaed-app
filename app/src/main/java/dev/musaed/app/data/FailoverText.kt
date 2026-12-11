package dev.musaed.app.data

/**
 * The one line a failed turn leaves in the conversation.
 *
 * With several keys it names every key that was tried and why it failed, which is what the
 * user needs to decide what to fix; a single key gets its own reason in Arabic.
 */
object FailoverText {

    fun summary(attempts: List<Pair<String, String>>, lastError: String?): String {
        if (attempts.isEmpty()) return ErrorText.arabic(lastError ?: "")
        if (attempts.size == 1) return ErrorText.arabic(attempts.first().second)
        return "جربت ${attempts.size} مفاتيح: " + attempts.joinToString("؛ ") { (label, reason) ->
            "$label — ${ErrorText.arabic(reason)}"
        }
    }
}
