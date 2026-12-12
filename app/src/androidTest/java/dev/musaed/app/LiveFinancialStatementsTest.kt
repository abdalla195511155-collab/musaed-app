package dev.musaed.app

/**
 * financial-statements, live: an income statement with prior period and budget columns.
 *
 * The skill's own usage is `<period-type> <period>`, and the trial balance carries three
 * columns of the same account - current, prior, budget - so the comparison columns have something
 * real to compare.
 */
class LiveFinancialStatementsTest : LiveSkillTest() {

    override val skill: String = "financial-statements"

    override val request: String =
        "/financial-statements monthly 2026-09 - build the income statement from the attached trial balance with prior period and budget comparison"

    override val fixtures: List<String> = listOf("tb.xlsx")
}
