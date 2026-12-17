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
     * How many of the request's own words have to agree on the winner.
     *
     * One is not a decision. «statement» alone scored a win on financial-statements, and it is a
     * bank statement as often as it is financial statements: a picker that one word can push over
     * the line will misfire on his real requests, and a wrong skill brings a wrong shape and a
     * refusal of the right workbook. Two words of the request have to point at the same skill.
     */
    private const val MIN_WORDS = 2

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

    /** One candidate's score, and how many of the request's own words agreed on it. */
    private data class Scored(val candidate: Candidate, val score: Int, val agreeing: Int)

    /** The same decision, with the two candidates it was between when nothing won. */
    fun decide(request: String, candidates: List<Candidate>): Result {
        val literal = wordsOf(request).map { plural(it) }.toSet()
        // A bridge word may be hiding behind a prefix and a suffix: «الميزانية» is «ميزانية» with
        // «ال» in front and «ية» behind, and neither the bare word nor a single strip finds it.
        fun throughBridge(table: Map<String, List<String>>, word: String): List<String> =
            listOf(word, word.removePrefix("ال"), stem(word), stem(word.removePrefix("ال")))
                .flatMap { table[it].orEmpty() }
        // The verb that says what to do is an instruction; a noun is a subject. A request that
        // says «طابق ... مع قيود الدفتر» is a reconciliation, even though it mentions the ledger's
        // entries - which is exactly the sentence that picked journal-entry before.
        val verbWords = literal.flatMap { throughBridge(ARABIC_VERBS, it) }.map { plural(it) }.toSet()
        val nounWords = literal.flatMap { throughBridge(ARABIC_TO_ENGLISH, it) }
            .map { plural(it) }.toSet() - verbWords
        if (literal.isEmpty() || candidates.isEmpty()) return Result(null, emptyList())
        val keywordSets = candidates.map { candidate ->
            wordsOf(
                candidate.name.replace('-', ' ') + " " + candidate.description + " " + candidate.whenToUse
            ).map { plural(it) }.toSet()
        }
        val nameSets = candidates.map { candidate ->
            wordsOf(candidate.name.replace('-', ' ')).map { plural(it) }.toSet()
        }
        val scored = candidates.mapIndexed { index, candidate ->
            val keywords = keywordSets[index]
            val nameWords = nameSets[index]
            var score = 0
            // The request's own words that landed on this skill. Counted separately from the score
            // because a single word can be worth three and still not be a decision.
            val agreeing = HashSet<String>()
            for (word in literal) {
                if (word in keywords) {
                    // A word only one skill uses is what tells them apart; a word several of them
                    // use ("report", "file", "analysis") says nothing.
                    val users = keywordSets.count { word in it }
                    score += if (users == 1) 3 else 1
                    agreeing += word
                }
                // The skill's own name, written literally in the request, is the strongest signal.
                if (word in nameWords) {
                    score += 3
                    agreeing += word
                }
            }
            for (word in verbWords) {
                if (word in keywords) {
                    score += 3
                    agreeing += word
                }
            }
            // A noun that only reached the request through the bridge is capped: it says what the
            // work is about, not what is being asked for, and the ledger's entries and the bank's
            // statement both appear in a request that is only about one of them.
            val nounHits = nounWords.count { it in keywords }
            score += minOf(3, nounHits)
            Scored(candidate, score, agreeing.size)
        }.sortedByDescending { it.score }
        val best = scored.first()
        val second = scored.getOrNull(1)?.score ?: 0
        val near = scored.take(2).filter { it.score > 0 }.map { it.candidate.name }
        if (best.score < MIN_SCORE) return Result(null, near)
        if (best.agreeing < MIN_WORDS) return Result(null, near)
        if (best.score - second < MIN_MARGIN) return Result(null, near)
        return Result(best.candidate.skill, near)
    }

    /**
     * The singular of an English word, so «expenses» and «expense» are the same word.
     *
     * The bridge produces one form and the skill's description may use the other; comparing them
     * raw made a request about expenses score zero against the skill that analyses expenses.
     */
    private fun plural(word: String): String =
        if (word.length > 4 && word.endsWith("s") && !word.endsWith("ss")) word.dropLast(1) else word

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

    /**
     * The verbs that name the work being asked for.
     *
     * A verb is an instruction and a noun is a subject, so a verb match outweighs a noun match when
     * two skills are close. Kept separate from the noun bridge for exactly that reason.
     */
    private val ARABIC_VERBS = mapOf(
        "طابق" to listOf("reconcile", "reconciliation", "match"),
        "طابقت" to listOf("reconcile", "reconciliation"),
        "سجل" to listOf("journal", "entry"),
        "احلل" to listOf("variance", "analyse", "decompose"),
        "حلل" to listOf("variance", "analyse", "decompose"),
        "قفل" to listOf("close", "closing"),
        "راجع" to listOf("audit", "review"),
        "اصدر" to listOf("statements", "statement")
    )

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
