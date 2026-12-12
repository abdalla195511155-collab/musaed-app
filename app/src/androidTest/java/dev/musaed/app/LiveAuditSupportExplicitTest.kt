package dev.musaed.app

/**
 * Audit support with the skill named in the request.
 *
 * Claude's recorded prompt for audit-support is the same sentence that made this app load
 * sox-testing, so the routing case cannot say anything about how audit-support itself runs. This
 * case keeps Claude's words and puts the skill's own name in front of them: the app has to load
 * audit-support, and the answer is then held against the same reference figures. Selection is
 * measured in LiveAuditSupportTest; execution is measured here; the two are reported apart.
 */
class LiveAuditSupportExplicitTest : LiveSkillTest() {

    override val skill: String = "audit-support"

    override val request: String =
        "Using the audit-support skill: " +
            "I need a SOX testing workpaper for the procure-to-pay three-way match control for September 2026, " +
            "with a sample selected from the attached payment population"

    override val fixtures: List<String> = listOf("p2p.csv")
}
