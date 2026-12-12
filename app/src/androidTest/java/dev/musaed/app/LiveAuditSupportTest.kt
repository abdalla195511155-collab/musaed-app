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

    override val request: String =
        "I need a SOX testing workpaper for the procure-to-pay three-way match control for September 2026, with a sample selected from the attached payment population"

    override val fixtures: List<String> = listOf("p2p.csv")
}
