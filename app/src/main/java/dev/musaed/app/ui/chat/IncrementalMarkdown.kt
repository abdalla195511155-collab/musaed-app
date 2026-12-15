package dev.musaed.app.ui.chat

/**
 * The markdown of an answer that is still arriving, parsed once instead of from the start.
 *
 * A streaming answer is appended to about twenty times a second, and every one of those used to
 * parse the whole text again: measured at 0.79 ms a frame for an eight-thousand-character answer,
 * 127 ms of work for one answer, and it grows with the square of the length. Nothing before the
 * last blank line can change while text is only appended, so that part is parsed once and kept,
 * and only the tail after it is parsed again.
 *
 * A fence that is still open is the one thing that breaks the rule - a blank line inside a code
 * block is not a block boundary - so the boundary is only taken where the fences before it are
 * balanced.
 */
class IncrementalMarkdown {

    private var text = ""
    private var stable = 0
    private var head: List<MdBlock> = emptyList()

    fun blocks(newText: String): List<MdBlock> {
        // Anything other than an append - an edit, a different message, a reload - starts over.
        if (!newText.startsWith(text)) {
            text = ""
            stable = 0
            head = emptyList()
        }
        text = newText
        val boundary = boundaryOf(newText)
        if (boundary > stable) {
            // Only the part that has just become stable is parsed: the blocks before it are kept,
            // which is the whole point. Parsing the prefix again each time is what made the first
            // version of this measure no faster than parsing from the start.
            head = head + Markdown.parse(newText.substring(stable, boundary))
            stable = boundary
        }
        val tail = newText.substring(stable)
        if (tail.isBlank()) return head
        return head + Markdown.parse(tail)
    }

    /** The end of the last block that can no longer change, or 0 when there is none yet. */
    private fun boundaryOf(value: String): Int {
        var index = value.lastIndexOf("\n\n")
        while (index > 0) {
            if (fencesBefore(value, index) % 2 == 0) return index + 2
            index = value.lastIndexOf("\n\n", index - 1)
        }
        return 0
    }

    private fun fencesBefore(value: String, end: Int): Int {
        var count = 0
        var at = value.indexOf("```")
        while (at >= 0 && at < end) {
            count++
            at = value.indexOf("```", at + 3)
        }
        return count
    }
}
