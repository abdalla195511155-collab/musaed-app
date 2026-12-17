package dev.musaed.app.data.composer

/**
 * Picks the skill a request is for, from the skills the user has installed.
 *
 * Until now the app could only record a skill the model had read: if the model never opened a
 * SKILL.md, nothing was selected, no contract applied, and the turn behaved exactly as it did before
 * skills existed. Three measured runs on 1.59 showed it - the plugin installed, the catalog in the
 * library, and `selectedSkill` null at the end of every turn. A feature that depends on the model
 * volunteering is not a feature.
 *
 * So the request itself decides. Each installed skill carries a name, a description and the
 * situations it is for; a request is scored against those words, and a skill is picked only when
 * one wins clearly. The threshold is deliberately unfriendly: a wrong pick is worse than no pick,
 * because a wrong skill brings its own shape and its own contract, and a workbook refused for the
 * wrong skill's shape is a worse outcome than a turn that simply says which skill it did not
 * recognise.
 */
object SkillAutoPick {

    /** One installed skill, in the words the plugin ships for it. */
    data class Candidate(
        val skill: SelectedSkill,
        val name: String,
        val description: String,
        val whenToUse: String = ""
    )

    /** The least score a pick needs, and the margin it must have over the runner-up. */
    private const val MIN_SCORE = 4
    private const val MIN_MARGIN = 2

    /**
     * The skill this request is for, or null when nothing wins clearly.
     *
     * Null is a real answer and the turn says so: it is not "behave as before and hope".
     */
    fun pick(request: String, candidates: List<Candidate>): SelectedSkill? {
        // A request in Arabic has to be able to reach a skill described in English: the plugins
        // ship their descriptions in English, and the person types in Arabic. The bridge is a short
        // table of the words that name the work - not a translation of the request - and it only
        // adds words to the request side, so a skill's own wording still decides the score.
        val words = wordsOf(request) + wordsOf(request).flatMap { ARABIC_TO_ENGLISH[it].orEmpty() }
        if (words.isEmpty() || candidates.isEmpty()) return null
        val scored = candidates.map { candidate ->
            val keywords = wordsOf(
                candidate.name.replace('-', ' ') + " " + candidate.description + " " + candidate.whenToUse
            )
            val nameWords = wordsOf(candidate.name.replace('-', ' '))
            var score = 0
            for (word in words) {
                if (word in keywords) score += 1
                // A word from the skill's own name counts double: it is what the skill is called.
                if (word in nameWords) score += 1
            }
            candidate to score
        }.sortedByDescending { it.second }
        val best = scored.first()
        val second = scored.getOrNull(1)?.second ?: 0
        if (best.second < MIN_SCORE) return null
        if (best.second - second < MIN_MARGIN) return null
        return best.first.skill
    }

    /**
     * The words that can decide anything.
     *
     * Short words and the words every request carries are dropped: they match everything, so they
     * would make every skill look equally likely and hand the pick back to chance.
     */
    private fun wordsOf(text: String): Set<String> {
        val words = text.lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 && it !in STOP_WORDS }
        return words.toSet()
    }

    /** The words that name a piece of finance work, in the words the skills use for it. */
    private val ARABIC_TO_ENGLISH = mapOf(
        "تسوية" to listOf("reconciliation", "reconcile"),
        "مطابقة" to listOf("reconciliation", "matching", "reconcile"),
        "طابق" to listOf("reconcile", "reconciliation", "match"),
        "قيد" to listOf("journal", "entry"),
        "قيود" to listOf("journal", "entries"),
        "يومية" to listOf("journal", "entry"),
        "تباين" to listOf("variance"),
        "انحراف" to listOf("variance"),
        "انحرافات" to listOf("variance", "variances"),
        "ميزانية" to listOf("budget"),
        "كشف" to listOf("statement"),
        "دفتر" to listOf("ledger"),
        "أستاذ" to listOf("ledger"),
        "استهلاك" to listOf("depreciation"),
        "إهلاك" to listOf("depreciation"),
        "إقفال" to listOf("close"),
        "مراجعة" to listOf("audit"),
        "ضوابط" to listOf("controls", "control"),
        "قوائم" to listOf("financial", "statements"),
        "مصروفات" to listOf("expense", "expenses")
    )

    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "from", "this", "that", "you", "your", "are", "was", "were",
        "have", "has", "had", "will", "would", "can", "could", "should", "about", "into", "over",
        "في", "من", "على", "عن", "مع", "ده", "دي", "هو", "هي", "انا", "أنت", "انت", "عايز",
        "عاوز", "محتاج", "اعمل", "عمل", "لي", "لو", "كل", "بس", "بعد", "قبل", "عشان", "علشان",
        "الشهر", "شهر", "اللي", "اللى", "عندي", "عندى", "ممكن", "يكون", "كان", "الملف", "ملف"
    )
}
