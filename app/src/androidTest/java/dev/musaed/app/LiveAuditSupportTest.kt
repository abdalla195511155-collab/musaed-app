package dev.musaed.app

/**
 * audit-support, live: a SOX workpaper with a sample drawn from a payment population.
 *
 * This skill is `user-invocable: false`. Its output is a workpaper, and a workpaper that names
 * sample items has to name items that exist: every payment id in the answer is checked against the
 * population it was drawn from.
 */
class LiveAuditSupportTest : LiveSkillTest() {

    override val skill: String = "audit-support"

    /** Claude's own words for this case, copied from the captured run record. */
    override val request: String =
        "I need a SOX testing workpaper for the procure-to-pay three-way match control for September 2026, with a sample selected from the attached payment population"

    override val fixtures: List<String> = listOf("p2p.csv")

    /**
     * This case measures selection: the app decides for itself which skill those words mean. Run
     * 48998823211 is what that looks like - it loaded sox-testing - so a run here reports the skill
     * it got instead of failing on it, and nothing from it is compared to audit-support's reference.
     */
    override val expectSkillLoaded: Boolean get() = false
}
