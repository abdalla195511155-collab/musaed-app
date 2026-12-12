package dev.musaed.app

/**
 * sox-testing, live: the control matrix, a sample and a workpaper for procure to pay.
 *
 * The skill's own usage is `<control-area> <period>`. Two documents are attached because the
 * skill needs both halves: the control inventory says what is tested, the population is what the
 * sample is drawn from.
 */
class LiveSoxTestingTest : LiveSkillTest() {

    override val skill: String = "sox-testing"

    override val request: String =
        "/sox-testing p2p 2026-Q3 - test the procure-to-pay controls in the attached control inventory, sampling from the attached payment population"

    override val fixtures: List<String> = listOf("ctrl.xlsx", "p2p.csv")
}
