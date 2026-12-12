package dev.musaed.app

/**
 * reconciliation, live, through this harness rather than the older one.
 *
 * The older LiveReconciliationTest is left untouched, and it is the test that proved this path in
 * an earlier session. Two runs of it on 12 December died at the system file picker - "the picker has
 * to offer the file whose name starts with gl.xlsx" - while all ten fixtures were staged in
 * Downloads, and it carries no picture and no step log to say what the picker showed instead. This
 * class runs the same skill on the same three files through the harness that does: it photographs a
 * picker that refuses, retries the attachment twice, and writes its steps as it goes.
 *
 * The artifact is the same four-sheet workbook, so the reconciliation checks apply to it unchanged.
 */
class LiveReconciliationHarnessTest : LiveSkillTest() {

    override val skill: String = "reconciliation"

    override val request: String =
        "/reconciliation طابق دفتر الأستاذ مع كشف حساب سبتمبر والكشفين المرفقين"

    override val fixtures: List<String> = listOf("gl.xlsx", "sep.pdf", "aug.pdf")

    /** Reading two statements and a ledger through the runtime takes minutes, not seconds. */
    override val ceilingMs: Long get() = 1_200_000
}
