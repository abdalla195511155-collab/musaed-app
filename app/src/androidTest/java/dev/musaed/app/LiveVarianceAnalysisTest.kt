package dev.musaed.app

/**
 * variance-analysis, live: the revenue variance decomposed into volume and price.
 *
 * The skill's own usage is `<line item> <period> vs <comparison>`. The input carries volume and
 * price only, budget against actual, so the decomposition has to be calculated rather than read:
 * volume effect plus price effect has to equal the total variance for every product.
 */
class LiveVarianceAnalysisTest : LiveSkillTest() {

    override val skill: String = "variance-analysis"

    override val request: String =
        "/variance-analysis revenue 2026-Q3 vs budget - decompose the variance into volume and price with a waterfall"

    override val fixtures: List<String> = listOf("rev.xlsx")
}
