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

    /**
     * How much of a conversation may travel, in estimated tokens, before older turns are left out.
     *
     * Folding made a long run cheap; this is the other half: a conversation that has gone on for
     * hours must still be answerable. Past the budget the oldest turns stop travelling and the
     * newest ones always do, so the model keeps working from what is being discussed instead of
     * failing on a request the provider would refuse.
     */
    const val DEFAULT_HISTORY_TOKENS = 60_000

    /** What of a conversation fits, how much was left out, and the line that says so. */
    data class Window(
        val messages: List<ChatMessage>,
        val leftOut: Int,
        val note: String
    )

    /**
     * The newest part of a conversation that fits the budget.
     *
     * Nothing the user wrote is ever rewritten: whole messages are kept or left out, the cut starts
     * at a user turn so the model never opens on an answer to a question it cannot see, and the
     * note says how many turns were left behind. The transcript on the phone keeps all of them.
     */
    fun fit(messages: List<ChatMessage>, budgetTokens: Int = DEFAULT_HISTORY_TOKENS): Window {
        val total = tokens(messages)
        if (total <= budgetTokens || messages.isEmpty()) {
            return Window(messages, 0, "")
        }
        var used = 0
        var start = messages.size
        for (index in messages.indices.reversed()) {
            val cost = tokens(listOf(messages[index]))
            if (used + cost > budgetTokens && start < messages.size) break
            used += cost
            start = index
        }
        // Open on a user turn: an answer whose question was left out reads as the model talking
        // to itself, and it is the cheapest thing to fix.
        while (start < messages.size && messages[start].role != ChatMessage.Role.USER) start++
        val kept = if (start >= messages.size) messages.takeLast(1) else messages.drop(start)
        val leftOut = messages.size - kept.size
        val note = if (leftOut <= 0) "" else
            "اتشالت $leftOut رسالة قديمة من السياق عشان المحادثة كبرت. اللي اتشال موجود في السجل " +
                "على الجهاز، واللي فاضل هو الأحدث."
        return Window(kept, leftOut, note)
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
