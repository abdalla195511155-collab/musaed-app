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
        "Prepare the audit support for our September 2026 procure-to-pay payment population from the attached file: " +
            "the payments that failed the three-way match and what they total, the payments approved after the payment " +
            "date and what they total, and the shape of the population itself, with the evidence an auditor will ask for"

    override val fixtures: List<String> = listOf("p2p.csv")
}
