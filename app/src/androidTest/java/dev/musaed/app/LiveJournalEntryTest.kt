package dev.musaed.app

/**
 * journal-entry, live: an AP accrual booked from the open purchase orders.
 *
 * The skill's own argument hint is `ap-accrual <period>`, so the turn carries both, and the
 * document is the schedule the accrual has to be calculated from: goods received, with the invoice
 * status on each row, so a total that accrues everything is visibly wrong.
 */
class LiveJournalEntryTest : LiveSkillTest() {

    override val skill: String = "journal-entry"

    override val request: String =
        "/journal-entry ap-accrual 2026-09 - book the September accrual from the attached open PO schedule"

    override val fixtures: List<String> = listOf("pos.xlsx")
}
