package dev.musaed.app.data

/**
 * What of a conversation is sent back to the provider.
 *
 * The transcript keeps everything: a tool result stays whole in the log the user can open, and
 * nothing the user wrote or uploaded is ever touched here. What travels is narrower, because a
 * reconciliation run hands back tens of thousands of characters per round and every round sent
 * all of them again. Measured on a ten-round run: the last request carried 318 KB and the run
 * sent 1.7 MB in total, all of it rows the model had already read. That is the wait before every
 * step, and it also drowns the model in rows it has finished with.
 *
 * The newest result travels whole, because that is what the model is working from. Every older
 * one travels as one line that names the tool, the time, the size, and says the whole of it is in
 * the user's log. Nothing is dropped silently: the model knows the result exists and can ask for
 * a detail, and the user still has it on screen.
 */
object WireHistory {

    /** How much of one tool result travels at most, newest included. */
    const val MAX_TOOL_RESULT_CHARS = 20_000

    /** Four characters to a token: the estimate the whole app already uses. */
    fun estimateTokens(text: String): Int = (text.length + 3) / 4

    /** What a list of messages costs, by the same estimate, thinking included. */
    fun tokens(messages: List<ChatMessage>): Int = messages.sumOf { message ->
        estimateTokens(message.content) +
            estimateTokens(message.thinking) +
            message.toolCalls.sumOf { estimateTokens(it.argumentsJson) }
    }

    /**
     * The messages as the request carries them: the newest tool result whole, older ones folded
     * to a line, and every word the user wrote exactly as it was.
     */
    fun forWire(messages: List<ChatMessage>): List<ChatMessage> {
        val newestResult = messages.indexOfLast { it.role == ChatMessage.Role.TOOL }
        return messages.mapIndexed { index, message ->
            when {
                message.role != ChatMessage.Role.TOOL -> message
                index == newestResult -> clip(message)
                else -> fold(message, toolBehind(messages, index))
            }
        }
    }

    /** A result too long to travel at all is cut, and the cut says so. */
    private fun clip(message: ChatMessage): ChatMessage {
        if (message.content.length <= MAX_TOOL_RESULT_CHARS) return message
        return message.copy(
            content = message.content.take(MAX_TOOL_RESULT_CHARS) +
                "\n\n[اقتطعت هنا: النتيجة الأصلية أطول، والباقي موجود في السجل عند المستخدم.]"
        )
    }

    /** A result the model has already worked from, as the one line that keeps it in mind. */
    private fun fold(message: ChatMessage, tool: String): ChatMessage {
        if (message.content.isBlank()) return message
        val at = timeOf(message.at)
        val head = buildString {
            append("[نتيجة ").append(tool)
            if (at.isNotBlank()) append(" · ").append(at)
            append(": ").append(message.content.length).append(" حرف")
        }
        return message.copy(
            content = head + "، اتحذفت من الطلب لتوفير المساحة، ومحفوظة كاملة في سجل المحادثة " +
                "عند المستخدم. لو محتاج تفصيلة منها، اطلب منه يفتحها.]"
        )
    }

    /** The tool that produced the result at [index]: the call it answers, by its id. */
    private fun toolBehind(messages: List<ChatMessage>, index: Int): String {
        val id = messages[index].toolCallId
        if (id.isNullOrBlank()) return "أداة"
        for (before in index - 1 downTo 0) {
            val call = messages[before].toolCalls.firstOrNull { it.id == id } ?: continue
            return call.name.substringAfterLast("__").ifBlank { call.name }
        }
        return "أداة"
    }

    /** "14:22" in the phone's own clock, or nothing when the message predates the field. */
    private fun timeOf(at: Long): String {
        if (at <= 0L) return ""
        val clock = java.util.Calendar.getInstance()
        clock.timeInMillis = at
        return String.format(
            "%02d:%02d",
            clock.get(java.util.Calendar.HOUR_OF_DAY),
            clock.get(java.util.Calendar.MINUTE)
        )
    }
}
