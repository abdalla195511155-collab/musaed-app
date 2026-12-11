package dev.musaed.app.data

/**
 * Comparing two answers from two providers. The honest part: only numbers are compared, because
 * that is the one thing a deterministic check can do without a third model judging the other two.
 */
object CrossCheck {

    private val numberPattern = Regex("""\d+(?:[.,]\d+)*""")

    fun numbers(text: String): Set<String> =
        numberPattern.findAll(text)
            .map { it.value.replace(",", "") }
            .filter { it.length > 1 || it != "0" }
            .toSet()

    /** Numbers one answer states that the other does not. */
    fun disagreements(first: String, second: String): List<String> {
        val a = numbers(first)
        val b = numbers(second)
        return (a - b).union(b - a).sorted()
    }

    fun summary(first: String, second: String): String {
        val differing = disagreements(first, second)
        return when {
            differing.isEmpty() -> "مفيش أرقام مختلفة بين الإجابتين."
            differing.size <= 5 -> "أرقام مختلفة: ${differing.joinToString("، ")}"
            else -> "أرقام مختلفة: ${differing.take(5).joinToString("، ")} وغيرها (${differing.size})"
        }
    }
}
