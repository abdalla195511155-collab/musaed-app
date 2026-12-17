package dev.musaed.app

import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.data.composer.SkillAutoPick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The app picks the skill from the request, and says so when it cannot.
 *
 * Three measured runs on 1.59 showed the hole this closes: the plugin installed, the catalog in the
 * library, and no skill selected at the end of any turn, because the app could only record a skill
 * the model had read. A request that plainly names the work now picks it, and a request that names
 * nothing picks nothing rather than guessing - a wrong pick brings the wrong contract with it.
 */
class SkillAutoPickTest {

    private fun candidates(): List<SkillAutoPick.Candidate> = listOf(
        SkillAutoPick.Candidate(
            skill = SelectedSkill("plugin:finance:reconciliation", "reconciliation", "finance", auto = true),
            name = "reconciliation",
            description = "Reconcile a bank statement against a ledger, classify unmatched items, " +
                "and produce the reconciliation workpaper.",
            whenToUse = "Use when matching a bank statement to the books."
        ),
        SkillAutoPick.Candidate(
            skill = SelectedSkill("plugin:finance:journal-entry", "journal-entry", "finance", auto = true),
            name = "journal-entry",
            description = "Prepare a journal entry from source documents, with the accounts used " +
                "and the analysis of the document.",
            whenToUse = "Use when posting an entry for rent, depreciation or accruals."
        ),
        SkillAutoPick.Candidate(
            skill = SelectedSkill("plugin:finance:financial-statements", "financial-statements", "finance", auto = true),
            name = "financial-statements",
            description = "Build the income statement and balance sheet with comparisons, the key " +
                "metrics, the material variances and the follow-up questions.",
            whenToUse = "Use when a period's statements have to be presented."
        ),
        SkillAutoPick.Candidate(
            skill = SelectedSkill("plugin:finance:variance-analysis", "variance-analysis", "finance", auto = true),
            name = "variance-analysis",
            description = "Decompose a variance into volume, mix and price against the budget.",
            whenToUse = "Use for budget versus actual analysis."
        )
    )

    @Test
    fun `a request that names the work picks the skill`() {
        val picked = SkillAutoPick.pick(
            "طابق كشف البنك مع دفتر الأستاذ لشهر سبتمبر وعايز ورقة عمل بالمطابقة",
            candidates()
        )
        assertEquals("reconciliation", picked?.name)
        assertEquals("the pick is the app's, not the user's", true, picked?.auto)
    }

    @Test
    fun `a request about a journal entry does not pick the reconciliation`() {
        // The bridge turns «قيد» and «كشف» into journal and statement, and both words are subjects
        // rather than an instruction. What matters is that the reconciliation is not chosen: a tie
        // between the two journal skills means the app asks, which is the honest outcome.
        val picked = SkillAutoPick.pick(
            "اعمل قيد يومية للإيجار من كشف المصروفات وحلل المستند",
            candidates()
        )
        assertNotEquals("reconciliation", picked?.name)
    }

    @Test
    fun `the benchmark request picks the reconciliation`() {
        // The live prompt, cut to its instruction and its files. Before the verb weighting this
        // landed on journal-entry; it has to land on the reconciliation now.
        val picked = SkillAutoPick.pick(
            "المرفقين ملفين شغل: دفتر الأستاذ العام وكشف حساب البنك لشهر سبتمبر. " +
                "طابق حركات كشف سبتمبر مع قيود الدفتر، وطلع عدد الحركات وعدد اللي اتطابقت " +
                "وإجمالي مدين وإجمالي دائن للكشف والفرق بينهم",
            candidates()
        )
        assertEquals("reconciliation", picked?.name)
    }

    @Test
    fun `a request that names nothing picks nothing`() {
        assertNull(
            "no skill wins, and guessing one would apply the wrong shape",
            SkillAutoPick.pick("مرحبا، إيه الأخبار النهاردة؟", candidates())
        )
    }

    @Test
    fun `a reconciliation request does not land on the journal entry`() {
        // The live failure: a bank reconciliation request was picked as journal-entry, because a
        // word every skill shares counted the same as the word that named the work. The request
        // below is the shape of the one that failed.
        val picked = SkillAutoPick.pick(
            "طابق كشف البنك مع دفتر الأستاذ لشهر سبتمبر وعايز ورقة عمل بالمطابقة والفروق",
            candidates()
        )
        assertEquals("reconciliation", picked?.name)
    }

    @Test
    fun `one weak word is not enough to pick a skill`() {
        // "statement" alone could be any of them, and a pick on one word is a guess.
        assertNull(SkillAutoPick.pick("statement", candidates()))
    }

    @Test
    fun `a request that names the work in English picks it too`() {
        val picked = SkillAutoPick.pick(
            "decompose the variance against the budget into volume mix and price",
            candidates()
        )
        assertEquals("variance-analysis", picked?.name)
    }
}
