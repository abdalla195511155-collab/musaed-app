package dev.musaed.app

/**
 * journal-entry-prep, live: depreciation booked from the fixed asset register.
 *
 * This skill is `user-invocable: false`, so there is no `/` token to type: the request is
 * the words a person would use, and whether the model loads the skill is part of what is measured -
 * the tool log names every file the turn read.
 */
class LiveJournalEntryPrepTest : LiveSkillTest() {

    override val skill: String = "journal-entry-prep"

    override val request: String =
        "Prepare the September 2026 depreciation journal entry from the attached fixed asset register, with the supporting documentation and the review checklist"

    override val fixtures: List<String> = listOf("fa.xlsx")
}
