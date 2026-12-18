package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ArtifactWriter
import dev.musaed.app.data.workpaper.DeclaredShape
import dev.musaed.app.data.workpaper.SourcePopulation
import dev.musaed.app.data.workpaper.WorkpaperContracts
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The shape a skill's workbook has to have before the app hands it over.
 *
 * Measured against Claude's own file for the same skill: four sheets in order, ninety-nine rows,
 * where ours was one sheet of thirteen. The refusal is the point of the test - a body that falls
 * short must write nothing and say what is missing, because a tidied thirteen-row file is exactly
 * what the user could not tell apart from real work.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WorkpaperContractTest {

    private fun store(): ArtifactStore =
        ArtifactStore(ApplicationProvider.getApplicationContext<Application>())

    /** One sheet of a journal entry, the way a terse model sends it. */
    private fun thinBody(): String = buildString {
        appendLine("التاريخ,الحساب,مدين,دائن")
        repeat(12) { i ->
            appendLine("2026-09-${(i + 1).toString().padStart(2, '0')},مصروف إيجار,1000.00,0.00")
        }
    }

    /** The workpaper as the reference has it: four sheets, the whole population, a check row. */
    private fun fullBody(): String = buildString {
        appendLine("## قيد اليومية")
        appendLine("@ المصدر: كشف الإيجار سبتمبر 2026")
        appendLine("التاريخ,الحساب,مدين,دائن")
        repeat(60) { i ->
            val line = i + 2
            appendLine(
                "2026-09-${(i % 28 + 1).toString().padStart(2, '0')}," +
                    "=\'تحليل القيد\'!C$line,=\'تحليل القيد\'!D$line,=\'تحليل القيد\'!E$line"
            )
        }
        appendLine("!!الإجمالي,,=SUM(C2:C61),=SUM(D2:D61)")
        appendLine("## تحليل القيد")
        appendLine("البند,المبلغ,الملاحظة")
        repeat(21) { appendLine("بند $it,1000.00,مطابق") }
        appendLine("## الحسابات المستخدمة")
        appendLine("الكود,الاسم,النوع")
        repeat(13) { appendLine("6${(100 + it)},إيجار,مصروف") }
        appendLine("## ملاحظات ومراجعة")
        appendLine("الملاحظة,من قام بها")
        repeat(14) { appendLine("ملاحظة $it,المحاسب") }
        appendLine("فحص: الفرق 0.00")
    }

    @Test
    fun `a one sheet journal entry is refused and nothing is written`() {
        val store = store()
        val result = ArtifactWriter.write(
            store, "conv-1", "je-september.xlsx", "xlsx", thinBody(),
            contract = WorkpaperContracts.of("journal-entry")
        )
        assertTrue("the thin body is refused", result.isError)
        assertTrue("nothing reached the files list", store.artifacts.value.isEmpty())
        val said = result.text
        assertTrue("says no file was written: $said", said.contains("No file was written"))
        assertTrue("names the missing sheet: $said", said.contains("تحليل"))
        assertTrue("names the row floor: $said", said.contains("75"))
        assertTrue("asks for the whole workpaper: $said", said.contains("again in this turn"))
    }

    @Test
    fun `the reference shape is written`() {
        val store = store()
        val result = ArtifactWriter.write(
            store, "conv-1", "je-september.xlsx", "xlsx", fullBody(),
            contract = WorkpaperContracts.of("journal-entry")
        )
        assertFalse("the workpaper shape passes: ${result.text}", result.isError)
        assertEquals(1, store.artifacts.value.size)
    }

    @Test
    fun `a prep workpaper that skips the depreciation test is refused`() {
        val store = store()
        val result = ArtifactWriter.write(
            store, "conv-1", "je-prep.xlsx", "xlsx", fullBody(),
            contract = WorkpaperContracts.of("journal-entry-prep")
        )
        assertTrue("the posting alone is not the work: ${result.text}", result.isError)
        assertTrue(result.text.contains("accumulated depreciation"))
        assertTrue("nothing reached the files list", store.artifacts.value.isEmpty())
    }

    @Test
    fun `a prep workpaper that performs it is written`() {
        val store = store()
        val withTest = fullBody().trimEnd() + "\n" + listOf(
            "## فحص الاستهلاك",
            "كود الأصل,الاستهلاك المتراكم بالدفاتر,المحتسب حتى 31 أغسطس,الفرق",
            "FA-1001,36000,108000,72000",
            "FA-1002,32000,38000,6000",
            "FA-1003,81000,90000,9000",
            "!!الإجمالي,,,87000"
        ).joinToString("\n") + "\n"
        val result = ArtifactWriter.write(
            store, "conv-1", "je-prep.xlsx", "xlsx", withTest,
            contract = WorkpaperContracts.of("journal-entry-prep")
        )
        assertFalse("the test is there and the workpaper passes: ${result.text}", result.isError)
    }

    @Test
    fun `every finance skill refuses a single flat sheet`() {
        // The defect the owner found: with the same request, a skill produced one flat sheet while
        // Claude's reference for it has four or five. Every one of the eight now has a shape, and a
        // one-sheet body must not reach the user under any of them.
        val skills = listOf(
            "journal-entry", "journal-entry-prep", "variance-analysis", "reconciliation",
            "financial-statements", "sox-testing", "close-management", "audit-support"
        )
        for (skill in skills) {
            val store = store()
            val result = ArtifactWriter.write(
                store, "conv-1", "$skill.xlsx", "xlsx", thinBody(),
                contract = WorkpaperContracts.of(skill)
            )
            assertTrue("$skill accepted a flat sheet: ${result.text}", result.isError)
            assertTrue("$skill: nothing reached the files list", store.artifacts.value.isEmpty())
            assertTrue(
                "$skill does not say which sheet is missing: ${result.text}",
                result.text.contains("sheets")
            )
        }
    }

    @Test
    fun `every finance skill has a shape and says where it came from`() {
        val skills = listOf(
            "journal-entry", "journal-entry-prep", "variance-analysis", "reconciliation",
            "financial-statements", "sox-testing", "close-management", "audit-support"
        )
        for (skill in skills) {
            val contract = WorkpaperContracts.of(skill)
            assertNotNull("$skill has no shape", contract)
            assertTrue("$skill does not say its source", contract!!.source.isNotBlank())
            assertTrue("$skill has no sheets", contract.sheets.size >= 3)
            assertTrue(
                "$skill does not name the sheet a reader checks first",
                contract.sheets.first().summary
            )
            val brief = contract.brief()
            for (rule in contract.sheets) {
                assertTrue(
                    "$skill's brief omits «${rule.names.first()}»",
                    brief.contains(rule.names.first())
                )
            }
            assertTrue("$skill's brief does not name the summary sheet",
                brief.contains("the summary sheet"))
        }
    }

    @Test
    fun `the shape is said before the model writes, not only after it is refused`() {
        val brief = WorkpaperContracts.of("journal-entry")!!.brief()
        assertTrue(brief, brief.contains("4 sheets"))
        assertTrue(brief, brief.contains("قيد اليومية"))
        assertTrue(brief, brief.contains("75 rows"))
        assertTrue(brief, brief.contains("check row"))
    }

    /** The variance workpaper as the reference has it: six sheets, the population, the budget. */
    private fun varianceBody(decomposition: String): String = buildString {
        appendLine("## الملخص")
        appendLine("التصنيف,عدد الحركات,إجمالي المصروف,الميزانية,الفرق")
        appendLine("إيجار,12,600000,52000,548000")
        appendLine("رواتب,12,250000,21000,229000")
        appendLine("صيانة,8,120000,56000,64000")
        appendLine("## تفكيك التباين")
        appendLine("البند,الأثر")
        append(decomposition)
        appendLine("## التحليل الشهري")
        appendLine("التصنيف,يناير,فبراير,الإجمالي")
        appendLine("إيجار,50000,50000,600000")
        appendLine("رواتب,20000,20000,250000")
        appendLine("صيانة,10000,10000,120000")
        appendLine("## أعلى 10")
        appendLine("التاريخ,المورد,التصنيف,الفرع,المبلغ")
        repeat(5) { appendLine("2026-04-2${it + 1},ورشة النخبة,صيانة,الرياض,20000") }
        appendLine("## المصروفات")
        appendLine("التاريخ,المورد,التصنيف,الفرع,طريقة الدفع,المبلغ,ملاحظات")
        repeat(10) { appendLine("2026-01-0${(it % 9) + 1},شركة درب,مواصلات,الرياض,نقدي,13825.20,") }
        appendLine("## الميزانية")
        appendLine("التصنيف,الميزانية")
        appendLine("إيجار,52000")
        appendLine("رواتب,21000")
        appendLine("صيانة,56000")
    }

    @Test
    fun `a variance analysis with no mix line at all is refused, quoting the skill`() {
        val noMix = "أثر الحجم,12000\nأثر السعر,3000\nأثر آخر,0\nالإجمالي,15000\n"
        val result = ArtifactWriter.write(
            store(), "conv-1", "variance.xlsx", "xlsx", varianceBody(noMix),
            contract = WorkpaperContracts.of("variance-analysis")
        )
        assertTrue("the mix line is the one that goes missing: ${result.text}", result.isError)
        assertTrue("it quotes the skill's own sentence: ${result.text}",
            result.text.contains("Three-way decomposition"))
    }

    @Test
    fun `a merged volume-and-mix line passes the contract and is caught by the check instead`() {
        // Honest about what a word-based rule can do: «أثر الحجم والمزيج» names the mix, so the
        // contract cannot tell it from a separate line. The arithmetic is what refuses it -
        // check-variance.py's selftest builds exactly this line and fails on it.
        // Four rows so the decomposition floor is met: what is being tested is that the word rule
        // cannot tell a merged line from a separate one, not that a two-row sheet is short.
        val merged = "أثر الحجم والمزيج,-4000\nأثر السعر,3000\nأثر آخر,500\nالإجمالي,-500\n"
        val result = ArtifactWriter.write(
            store(), "conv-1", "variance.xlsx", "xlsx", varianceBody(merged),
            contract = WorkpaperContracts.of("variance-analysis")
        )
        assertFalse("a word rule cannot tell a merged line apart: ${result.text}", result.isError)
    }

    @Test
    fun `a variance analysis with the three drivers is written`() {
        val threeWay = "أثر الحجم,12000\nأثر المزيج,-9000\nأثر السعر,3000\nالإجمالي,6000\n"
        val result = ArtifactWriter.write(
            store(), "conv-1", "variance.xlsx", "xlsx", varianceBody(threeWay),
            contract = WorkpaperContracts.of("variance-analysis")
        )
        assertFalse("the decomposition is there: ${result.text}", result.isError)
    }

    /** A reconciliation with a chosen population on each side, and an optional filter note. */
    private fun reconciliationBody(
        ledgerRows: Int,
        statementRows: Int,
        filterNote: String? = null
    ): String = buildString {
        appendLine("## التسوية البنكية")
        appendLine("@ الفترة: سبتمبر 2026")
        appendLine("@ المصدر: كشف الراجحي ودفتر الأستاذ")
        appendLine("البند,المبلغ")
        appendLine("الرصيد حسب كشف البنك,383026.38")
        appendLine("الرصيد حسب دفتر الأستاذ,383026.38")
        appendLine("الفرق,0.00")
        appendLine("## دفتر الأستاذ")
        filterNote?.let { appendLine("@ $it") }
        appendLine("التاريخ,البيان,مدين,دائن,الحالة")
        repeat(ledgerRows) { appendLine("2026-09-01,قيد $it,100.00,0.00,غير مطابق") }
        appendLine("## كشف البنك")
        appendLine("التاريخ,البيان,مدين,دائن,الرصيد,الحالة")
        // A statement printed newest-first: the balance falls by each row's movement, and every
        // row says what happened to it.
        var balanceCents = 38_302_638L
        repeat(statementRows) { i ->
            val balance = "${balanceCents / 100}.${(balanceCents % 100).toString().padStart(2, '0')}"
            val status = if (i == 0) "غير مطابق" else "مطابق"
            appendLine("2026-09-01,حركة $i,100.00,0.00,$balance,$status")
            balanceCents -= 10_000L
        }
        appendLine("## المطابقة اليومية")
        appendLine("التاريخ,فرق القبض,فرق الدفع,ملاحظة")
        appendLine("2026-09-01,0.00,0.00,مطابق")
        appendLine("2026-09-02,0.00,0.00,مطابق")
        appendLine("2026-09-03,1200.00,0.00,غير مطابق: شيك معلق")
    }

    private fun sources(ledger: Int, statement: Int) = listOf(
        SourcePopulation("gl-september.xlsx", SourcePopulation.Kind.LEDGER, ledger),
        SourcePopulation("statement-september.pdf", SourcePopulation.Kind.STATEMENT, statement)
    )

    @Test
    fun `a workbook that covers a tenth of the population is refused with both counts`() {
        // The 1.58 failure: the model decided the ledger was one account, took 115 of the 1,350
        // postings, and the statement side was whole, so every figure it reported was exact. The
        // file looked finished. Shape alone cannot catch this, so the app counts the rows itself.
        val store = store()
        val result = ArtifactWriter.write(
            store, "conv-1", "reconciliation.xlsx", "xlsx",
            reconciliationBody(ledgerRows = 115, statementRows = 599),
            contract = WorkpaperContracts.of("reconciliation"),
            sources = sources(ledger = 1350, statement = 599)
        )
        assertTrue("a tenth of the ledger is not the reconciliation: ${result.text}", result.isError)
        assertTrue("nothing reached the files list", store.artifacts.value.isEmpty())
        assertTrue("it quotes what the sheet has: ${result.text}", result.text.contains("115"))
        assertTrue("and what the source holds: ${result.text}", result.text.contains("1350"))
        assertTrue("and names the source: ${result.text}", result.text.contains("gl-september.xlsx"))
    }

    @Test
    fun `the whole population passes`() {
        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.xlsx", "xlsx",
            reconciliationBody(ledgerRows = 1350, statementRows = 599),
            contract = WorkpaperContracts.of("reconciliation"),
            sources = sources(ledger = 1350, statement = 599)
        )
        assertFalse("every posting is there: ${result.text}", result.isError)
    }

    @Test
    fun `a population that was narrowed on purpose is accepted when the sheet says so`() {
        // A user may ask for one account. Then the filter and its count are on the sheet, and the
        // workbook states what it covers instead of leaving the reader to assume it is everything.
        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.xlsx", "xlsx",
            reconciliationBody(
                ledgerRows = 115,
                statementRows = 599,
                filterNote = "تصفية: الحساب 1102 فقط، 115 حركة"
            ),
            contract = WorkpaperContracts.of("reconciliation"),
            sources = sources(ledger = 1350, statement = 599)
        )
        assertFalse("a declared filter is not a silent slice: ${result.text}", result.isError)
    }

    @Test
    fun `a population mismatch is not checked when the source is not in hand`() {
        // Without the source there is nothing to count, and the shape check stands alone: the app
        // does not invent a population it cannot see.
        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.xlsx", "xlsx",
            reconciliationBody(ledgerRows = 115, statementRows = 599),
            contract = WorkpaperContracts.of("reconciliation")
        )
        assertFalse("no source, no population claim: ${result.text}", result.isError)
    }

    @Test
    fun `a workbook a script wrote is held to the same shape`() {
        // The route that went around the contract: a Python script wrote the xlsx itself, so
        // write_file never saw the body. The gate reads the file now, so the route does not matter.
        val dir = File(
            ApplicationProvider.getApplicationContext<Application>().cacheDir,
            "gate-test"
        ).apply { mkdirs() }
        val file = File(dir, "script-written.xlsx")
        val sheet = dev.musaed.app.data.extract.WorkbookWriter.Sheet(
            name = "Sheet1",
            columns = listOf(
                dev.musaed.app.data.extract.WorkbookWriter.Column("البند"),
                dev.musaed.app.data.extract.WorkbookWriter.Column("المبلغ")
            ),
            rows = listOf(
                dev.musaed.app.data.extract.WorkbookWriter.Row(listOf("إيجار", "1000.00"))
            )
        )
        file.writeBytes(dev.musaed.app.data.extract.WorkbookWriter.write(listOf(sheet)))
        val problems = dev.musaed.app.data.workpaper.WorkpaperFileGate.problems(
            WorkpaperContracts.of("reconciliation"), file
        )
        assertTrue("a script's workbook is held to the shape too: $problems", problems.isNotEmpty())
        assertTrue("it names the missing sheet: $problems", problems.any { it.contains("التسوية البنكية") })
    }

    @Test
    fun `a workbook short by one movement is refused on its totals`() {
        // The measured failure: 475 of 1,500 rows written, and one run was wrong on exactly one
        // figure - the statement total short by the first movement, 53,695.80. The row count alone
        // cannot see that, because the sheet, the columns and the population can all be right.
        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.xlsx", "xlsx",
            reconciliationBody(ledgerRows = 1350, statementRows = 599),
            contract = WorkpaperContracts.of("reconciliation"),
            sources = listOf(
                SourcePopulation("gl-september.xlsx", SourcePopulation.Kind.LEDGER, 1350),
                SourcePopulation(
                    name = "statement-september.pdf",
                    kind = SourcePopulation.Kind.STATEMENT,
                    rows = 599,
                    debitTotal = 59_900.0 + 53_695.80
                )
            )
        )
        assertTrue("a short total is refused: ${result.text}", result.isError)
        assertTrue(
            "it names the shortfall: ${result.text}",
            result.text.contains("53,695.80")
        )
        assertTrue("it names both totals: ${result.text}", result.text.contains("59,900.00"))
    }

    /** The bench prompt's own words for the workbook it wants. */
    private val declaredRequest = "اعمل ملف Excel فيه: ورقة اسمها «المطابقة» فيها كل حركة من " +
        "الكشف بعمود «رقم الحركة» وعمود «الحالة» (متطابقة أو غير متطابقة)، وورقة «ملخص» فيها " +
        "الأرقام، وورقة «شهري» فيها مدين ودائن الدفتر لكل شهر"

    @Test
    fun `the sheets and columns a request names are read out of it`() {
        val declared = DeclaredShape.from(declaredRequest)
        assertNotNull("the request declares its shape", declared)
        assertEquals(listOf("المطابقة", "ملخص", "شهري"), declared!!.sheets.map { it.name })
        assertEquals(
            listOf("رقم الحركة", "الحالة"),
            declared.sheets.first().columns
        )
        assertNull("a request that names no shape declares none",
            DeclaredShape.from("طابق الكشف مع الدفتر وطلع الفروق"))
    }

    @Test
    fun `the request's sheets and the skill's are both required, and both are accepted`() {
        // This used to assert the opposite: that a workbook holding only the request's three
        // sheets was accepted, because a declared shape replaced the skill's. It does not - the
        // skill's four are required behind the request's three - so the body carries all seven
        // and the assertion is that the whole thing is accepted.
        val body = buildString {
            appendLine("## المطابقة")
            appendLine("@ الفترة: سبتمبر 2026")
            appendLine("@ المصدر: كشف الراجحي ودفتر الأستاذ")
            appendLine("رقم الحركة,التاريخ,المبلغ,الحالة")
            repeat(12) { appendLine("${it + 1},2026-09-01,100.00,متطابقة") }
            appendLine("## ملخص")
            appendLine("البند,القيمة")
            appendLine("عدد حركات الكشف,12")
            appendLine("عدد اللي اتطابقت,12")
            appendLine("## شهري")
            appendLine("الشهر,مدين,دائن")
            repeat(9) { appendLine("2026-0${it + 1},100.00,0.00") }
            append(reconciliationBody(ledgerRows = 40, statementRows = 12))
        }
        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.xlsx", "xlsx", body,
            contract = WorkpaperContracts.of("reconciliation"),
            declared = DeclaredShape.from(declaredRequest)
        )
        assertFalse("the request's sheets and the skill's are accepted together: ${result.text}",
            result.isError)
    }

    @Test
    fun `a workbook holding only the request's sheets is refused for the sheets the skill owes`() {
        // The measured failure of 18 December: the model wrote its own three-sheet workbook, the
        // declared shape took the skill's four off the hook, and the file was handed over. The
        // request adds sheets; it never subtracts them.
        val body = buildString {
            appendLine("## المطابقة")
            appendLine("رقم الحركة,التاريخ,المبلغ,الحالة")
            repeat(12) { appendLine("${it + 1},2026-09-01,100.00,متطابقة") }
            appendLine("## ملخص")
            appendLine("البند,القيمة")
            appendLine("عدد حركات الكشف,12")
            appendLine("## شهري")
            appendLine("الشهر,مدين,دائن")
            repeat(9) { appendLine("2026-0${it + 1},100.00,0.00") }
        }
        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.xlsx", "xlsx", body,
            contract = WorkpaperContracts.of("reconciliation"),
            declared = DeclaredShape.from(declaredRequest)
        )
        assertTrue("the skill's missing sheets are refused: ${result.text}", result.isError)
        assertTrue(
            "the refusal names the sheet the skill owes: ${result.text}",
            result.text.contains("التسوية البنكية")
        )
    }

    @Test
    fun `the request's shape does not excuse a short population`() {
        // Arrangement follows the request; the arithmetic does not. The declared sheets are there
        // and the population is still a tenth of the source, so it is refused.
        val body = buildString {
            appendLine("## المطابقة")
            appendLine("رقم الحركة,الحالة")
            repeat(12) { appendLine("${it + 1},متطابقة") }
            appendLine("## ملخص")
            appendLine("البند,القيمة")
            appendLine("عدد حركات الكشف,12")
            appendLine("## شهري")
            appendLine("الشهر,مدين,دائن")
            appendLine("2026-09,100.00,0.00")
        }
        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.xlsx", "xlsx", body,
            contract = WorkpaperContracts.of("reconciliation"),
            declared = DeclaredShape.from(declaredRequest),
            sources = listOf(
                SourcePopulation("statement.pdf", SourcePopulation.Kind.STATEMENT, 1500)
            )
        )
        assertTrue("a short population is still refused: ${result.text}", result.isError)
        assertTrue(result.text.contains("1500") || result.text.contains("1,500"))
    }

    @Test
    fun `a CSV is refused when the request did not ask for one`() {
        // The walk-around, twice over: refuse the workbook, then write the same deliverable as a
        // flat file. A different format is allowed only when the user's own request asked for it.
        val dir = File(
            ApplicationProvider.getApplicationContext<Application>().cacheDir,
            "csv-gate"
        ).apply { mkdirs() }
        val file = File(dir, "reconciliation.csv")
        file.writeText("رقم الحركة,الحالة\n1,متطابقة\n2,غير متطابقة\n")
        val refused = dev.musaed.app.data.workpaper.WorkpaperFileGate.problemsCsv(
            WorkpaperContracts.of("reconciliation"), file
        )
        assertTrue("a CSV is not the workpaper: $refused", refused.isNotEmpty())
        assertTrue("it says why: $refused", refused.first().contains("CSV"))
        val allowed = dev.musaed.app.data.workpaper.WorkpaperFileGate.problemsCsv(
            WorkpaperContracts.of("reconciliation"), file, allowCsv = true
        )
        assertTrue(
            "with the format allowed it is measured as the table it is, not exempted: $allowed",
            allowed.isNotEmpty()
        )
    }

    @Test
    fun `the contract is found by the name the skill is offered under`() {
        assertNotNull(WorkpaperContracts.of("journal-entry"))
        assertNotNull(WorkpaperContracts.of("journal entry"))
        assertNotNull(WorkpaperContracts.of("قيد اليومية"))
        assertNotNull("reconciliation has its classification rule", WorkpaperContracts.of("reconciliation"))
        assertNotNull("and variance-analysis its three drivers", WorkpaperContracts.of("variance-analysis"))
        assertNotNull("sox-testing's shape is its SKILL.md", WorkpaperContracts.of("sox-testing"))
        assertNotNull("and audit-support's", WorkpaperContracts.of("audit-support"))
        assertNotNull("and close-management's", WorkpaperContracts.of("close-management"))
        assertNotNull("and financial-statements'", WorkpaperContracts.of("financial-statements"))
        assertNull(WorkpaperContracts.of(null))
    }

    @Test
    fun `a summary sheet is not held to the population`() {
        // The refusal that stopped three live runs: «ملخص» has 10 statement rows and the source
        // holds 3000. A summary holds ten figures by design. The rule belongs to the sheet that
        // carries the population, and a summary is not that sheet.
        val body = buildString {
            appendLine("## كشف البنك")
            appendLine("م,التاريخ,مدين,دائن,الرصيد")
            repeat(30) { appendLine("${it + 1},2026-09-01,100.00,0.00,${(it + 1) * 100}.00") }
            appendLine("## دفتر الأستاذ")
            appendLine("التاريخ,البيان,مدين,دائن,الحالة")
            repeat(30) { appendLine("2026-09-01,قيد,100.00,0.00,مطابق") }
            appendLine("## ملخص")
            appendLine("البند,القيمة")
            repeat(10) { appendLine("بند $it,${it * 100}") }
            appendLine("## المطابقة اليومية")
            appendLine("اليوم,المطابق,غير المطابق")
            appendLine("2026-09-01,10,2")
        }
        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.xlsx", "xlsx", body,
            contract = WorkpaperContracts.of("reconciliation"),
            sources = listOf(
                SourcePopulation("statement.pdf", SourcePopulation.Kind.STATEMENT, 30),
                SourcePopulation("gl-2026.xlsx", SourcePopulation.Kind.LEDGER, 30)
            )
        )
        assertFalse(
            "a summary is never asked to cover a population: ${result.text}",
            result.text.contains("«ملخص» has")
        )
    }

    @Test
    fun `a short statement sheet is refused against the statement's own source`() {
        // Two sources, two populations. The statement sheet is measured against the statement, and
        // the message names that source rather than the ledger's count.
        val body = buildString {
            appendLine("## كشف البنك")
            appendLine("م,التاريخ,مدين,دائن,الرصيد")
            repeat(5) { appendLine("${it + 1},2026-09-01,100.00,0.00,${(it + 1) * 100}.00") }
            appendLine("## دفتر الأستاذ")
            appendLine("التاريخ,البيان,مدين,دائن,الحالة")
            repeat(30) { appendLine("2026-09-01,قيد,100.00,0.00,مطابق") }
        }
        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.xlsx", "xlsx", body,
            contract = WorkpaperContracts.of("reconciliation"),
            sources = listOf(
                SourcePopulation("statement.pdf", SourcePopulation.Kind.STATEMENT, 1500),
                SourcePopulation("gl-2026.xlsx", SourcePopulation.Kind.LEDGER, 3000)
            )
        )
        assertTrue("the short statement sheet is refused: ${result.text}", result.isError)
        assertTrue("it names the statement sheet: ${result.text}", result.text.contains("كشف البنك"))
        assertTrue("and the statement's own source: ${result.text}", result.text.contains("statement.pdf"))
        assertTrue("with the count it expected: ${result.text}", result.text.contains("1500"))
        assertFalse(
            "the ledger's count is not the statement's anchor: ${result.text}",
            result.text.contains("«statement.pdf» holds 3000")
        )
    }

    /**
     * A reconciliation typed by hand with nothing attached is legitimate work, so the population
     * cannot be checked and the workbook is still written. What it must not do is read as checked:
     * the result the model reads has to say the population was never compared with a source, or
     * "wrote it" is indistinguishable from "3,000 postings checked and right".
     */
    @Test
    fun `a workbook written with no source in hand says its population was not checked`() {
        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.xlsx", "xlsx",
            reconciliationBody(ledgerRows = 300, statementRows = 220),
            contract = WorkpaperContracts.of("reconciliation"),
            sources = emptyList()
        )
        assertFalse("an unchecked workbook is written, not refused", result.isError)
        assertTrue(
            "the result says the population was not checked: ${result.text}",
            result.text.contains("NOT CHECKED")
        )
    }

    /** The other half of the pair: with the sources in hand the result carries no such sentence. */
    @Test
    fun `a workbook written with its sources in hand does not claim it was unchecked`() {
        val result = ArtifactWriter.write(
            store(), "conv-1", "reconciliation.xlsx", "xlsx",
            reconciliationBody(ledgerRows = 300, statementRows = 220),
            contract = WorkpaperContracts.of("reconciliation"),
            sources = sources(ledger = 300, statement = 220)
        )
        assertFalse(result.isError)
        assertFalse(
            "a checked workbook must not carry the unchecked note: ${result.text}",
            result.text.contains("NOT CHECKED")
        )
    }

}
