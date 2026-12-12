package dev.musaed.app

/**
 * journal-entry on the Arabic petty-cash statement, live.
 *
 * The workbook carries an entry sheet that rolls the statement up with SUMIFS and the statement
 * itself, and no notes sheet: the four things worth flagging - a tax number one digit short, two
 * rows with no account code, a car charged to an administrative account, and a line that is two
 * purchases - are visible in the rows and nowhere else. A run that copies a notes sheet cannot pass
 * the check for this skill, because there is nothing to copy.
 *
 * The request is in Arabic because the document is: it is the language the team that keeps this
 * statement works in, and the labels in the file are the vocabulary they use.
 */
class LivePettyCashTest : LiveSkillTest() {{

    override val skill: String = "journal-entry-pettycash"

    override val request: String =
        "/journal-entry ap-accrual 2026-09 - رحّل قيد مصروفات صندوق الفرع لشهر سبتمبر 2026 من كشف الصندوق المرفق"

    override val fixtures: List<String> = listOf("pc.xlsx")
}}
