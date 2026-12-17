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

    /**
     * The least score a pick needs, and the margin it must have over the runner-up.
     *
     * Three rather than four because of how a request is actually written: «طابق الكشفين» is a verb
     * and an object and it names the work exactly, and a threshold that needs four words would
     * refuse it. The margin is what keeps the smaller threshold safe: two clear words of daylight
     * between the winner and the runner-up, so a request that could be either picks neither.
     */
    private const val MIN_SCORE = 3
    private const val MIN_MARGIN = 2

    /**
     * What a request picked, and what it nearly picked.
     *
     * The near misses are not decoration: when nothing wins, the turn asks the user which of the
     * two he meant instead of only saying that it could not tell. He types three words and expects
     * work, so a dead end is the one outcome worth avoiding.
     */
    data class Result(val skill: SelectedSkill?, val near: List<String>)

    /**
     * The skill this request is for, or null when nothing wins clearly.
     *
     * Null is a real answer and the turn says so: it is not "behave as before and hope".
     */
    fun pick(request: String, candidates: List<Candidate>): SelectedSkill? =
        decide(request, candidates).skill

    /** The same decision, with the two candidates it was between when nothing won. */
    fun decide(request: String, candidates: List<Candidate>): Result {
        // A request in Arabic has to be able to reach a skill described in English: the plugins
        // ship their descriptions in English, and the person types in Arabic. The bridge is a short
        // table of the words that name the work - not a translation of the request - and it only
        // adds words to the request side, so a skill's own wording still decides the score.
        val bridged = wordsOf(request).flatMap { word ->
            ARABIC_TO_ENGLISH[word].orEmpty() + ARABIC_TO_ENGLISH[stem(word)].orEmpty()
        }
        val words = wordsOf(request) + bridged
        if (words.isEmpty() || candidates.isEmpty()) return Result(null, emptyList())
        val keywordSets = candidates.map { candidate ->
            wordsOf(candidate.name.replace('-', ' ') + " " + candidate.description + " " + candidate.whenToUse)
        }
        val scored = candidates.mapIndexed { index, candidate ->
            val keywords = keywordSets[index]
            val nameWords = wordsOf(candidate.name.replace('-', ' '))
            var score = 0
            for (word in words) {
                if (word in keywords) {
                    // A word only one skill uses is what tells them apart; a word several of them
                    // use ("report", "file", "analysis") says nothing. The first version counted
                    // both the same, and a reconciliation request landed on journal-entry because
                    // the shared words outvoted the one word that named the work.
                    val users = keywordSets.count { word in it }
                    score += if (users == 1) 3 else 1
                }
                // A word from the skill's own name is the strongest signal there is.
                if (word in nameWords) score += 3
            }
            candidate to score
        }.sortedByDescending { it.second }
        val best = scored.first()
        val second = scored.getOrNull(1)?.second ?: 0
        val near = scored.take(2).filter { it.second > 0 }.map { it.first.name }
        if (best.second < MIN_SCORE) return Result(null, near)
        if (best.second - second < MIN_MARGIN) return Result(null, near)
        return Result(best.first.skill, near)
    }

    /**
     * The stem a bridged word may be hiding behind.
     *
     * Arabic names the work with a prefix and a plural: «الكشفين» is «كشف» with «ال» in front and
     * «ين» behind, and a bridge keyed on the bare word would miss the way a person writes it.
     */
    private fun stem(word: String): String {
        var text = word
        if (text.length > 3 && text.startsWith("ال")) text = text.substring(2)
        for (suffix in listOf("ين", "ون", "ات", "ها", "هم", "ية", "ة")) {
            if (text.length > suffix.length + 1 && text.endsWith(suffix)) {
                text = text.dropLast(suffix.length)
                break
            }
        }
        return text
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
