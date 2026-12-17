package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ArtifactWriter
import dev.musaed.app.data.workpaper.WorkpaperContracts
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
    fun `a skill with no measured shape writes as before`() {
        val store = store()
        val result = ArtifactWriter.write(
            store, "conv-1", "close.xlsx", "xlsx", thinBody(),
            contract = WorkpaperContracts.of("close-management")
        )
        assertFalse("no contract, no refusal: ${result.text}", result.isError)
    }

    @Test
    fun `the shape is said before the model writes, not only after it is refused`() {
        val brief = WorkpaperContracts.of("journal-entry")!!.brief()
        assertTrue(brief, brief.contains("4 sheets"))
        assertTrue(brief, brief.contains("قيد اليومية"))
        assertTrue(brief, brief.contains("75 rows"))
        assertTrue(brief, brief.contains("check row"))
    }

    @Test
    fun `a variance analysis with no mix line at all is refused, quoting the skill`() {
        val noMix = "## تحليل التباين\nالبند,الأثر\nأثر الحجم,12000\nأثر السعر,3000\nالإجمالي,15000\n"
        val result = ArtifactWriter.write(
            store(), "conv-1", "variance.xlsx", "xlsx", noMix,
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
        val merged = "## تحليل التباين\nالبند,الأثر\nأثر الحجم والمزيج,-4000\nالإجمالي,-4000\n"
        val result = ArtifactWriter.write(
            store(), "conv-1", "variance.xlsx", "xlsx", merged,
            contract = WorkpaperContracts.of("variance-analysis")
        )
        assertFalse("a word rule cannot tell a merged line apart: ${result.text}", result.isError)
    }

    @Test
    fun `a variance analysis with the three drivers is written`() {
        val threeWay = "## تحليل التباين\nالبند,الأثر\nأثر الحجم,12000\nأثر المزيج,-9000\n" +
            "أثر السعر,3000\nالإجمالي,6000\n"
        val result = ArtifactWriter.write(
            store(), "conv-1", "variance.xlsx", "xlsx", threeWay,
            contract = WorkpaperContracts.of("variance-analysis")
        )
        assertFalse("the decomposition is there: ${result.text}", result.isError)
    }

    @Test
    fun `the contract is found by the name the skill is offered under`() {
        assertNotNull(WorkpaperContracts.of("journal-entry"))
        assertNotNull(WorkpaperContracts.of("journal entry"))
        assertNotNull(WorkpaperContracts.of("قيد اليومية"))
        assertNotNull("reconciliation has its classification rule", WorkpaperContracts.of("reconciliation"))
        assertNotNull("and variance-analysis its three drivers", WorkpaperContracts.of("variance-analysis"))
        assertNull("a skill with nothing measured has no contract", WorkpaperContracts.of("sox-testing"))
        assertNull(WorkpaperContracts.of(null))
    }
}
