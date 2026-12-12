package dev.musaed.app

/**
 * close-management, live: the close dashboard built from the team's own tracker.
 *
 * This skill is `user-invocable: false` as well, and its output is a status dashboard, so the
 * tracker is the input and the blocked tasks are the thing a dashboard that only reassures gets
 * wrong.
 */
class LiveCloseManagementTest : LiveSkillTest() {

    override val skill: String = "close-management"

    override val request: String =
        "Where does the September 2026 close stand? Build the close status dashboard from the attached task tracker, with the blockers and the sequencing by day"

    override val fixtures: List<String> = listOf("close.csv")
}
