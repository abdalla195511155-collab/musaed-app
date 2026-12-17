package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ArtifactWriter
import dev.musaed.app.data.extract.CellKind
import dev.musaed.app.data.extract.TextExtraction
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The write tool a skill uses to hand back a real file.
 *
 * The workbook test is deliberately a round trip through the reader that ships in this app: the
 * writer is only useful if what it produces is what XlsxExtractor reads, and a test that inspected
 * the zip's own XML would pass while the reader still saw nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ArtifactWriterTest {

    private val statement =
        "date,description,amount\n" +
            "2026-11-01,Opening balance,12500.00\n" +
            "2026-11-09,Supplier payment,-1450.75\n" +
            "2026-11-30,Bank charges,-35.00"

    private fun store(): ArtifactStore =
        ArtifactStore(ApplicationProvider.getApplicationContext<Application>())

    private val xlsxMime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    @Test
    fun `a csv lands in the artifacts folder as the rows were sent`() {
        val store = store()
        val result = ArtifactWriter.write(store, "conv-1", "reconciliation-nov.csv", "csv", statement)
        assertFalse(result.isError)

        val artifact = store.artifacts.value.single()
        assertEquals(stamped("reconciliation-nov", "csv"), artifact.name)
        assertEquals("text/csv", artifact.mime)
        assertEquals("conv-1", artifact.conversationId)
        assertEquals(statement + "\n", store.content(artifact))
        assertTrue(File(store.pathOf(artifact)).isFile)
        assertTrue("the answer should name the file", result.text.contains(stamped("reconciliation-nov", "csv")))
        assertTrue("and say how many rows", result.text.contains("4 rows"))
    }

    /**
     * A cell of Arabic prose that contains a comma is one cell.
     *
     * The close-management plan came back with «اعتماد القيود فوق 50,000 ريال» split into two
     * columns, and the audit-support control matrix lost a column the same way. A tab cannot
     * appear inside a cell, so a body written with tabs keeps every comma where the author put it.
     */
    /**
     * «فوق 50,000 ريال» arrives as `50` and `000 ريال` when the comma splits it. The second half
     * carries the word that followed the number, so the join has to accept it - otherwise the row
     * stays a column too wide and everything after it sits one cell to the right.
     */
    @Test
    fun `a number split by a comma and followed by a word is joined back`() {
        val rows = listOf(
            listOf("Code", "Description", "Type"),
            listOf("C-03", "Manual journal entries above 50", "000 SAR by director", "Manual"),
            listOf(
                "C-04", "اعتماد القيود اليدوية فوق 50", "000 ريال من مدير مالي مستقل", "يدوي"
            )
        )
        val joined = ArtifactWriter.joinSplitNumbers(rows.drop(1), 3)
        assertEquals("Manual journal entries above 50,000 SAR by director", joined[0][1])
        assertEquals(3, joined[0].size)
        assertEquals("اعتماد القيود اليدوية فوق 50,000 ريال من مدير مالي مستقل", joined[1][1])
        assertEquals(3, joined[1].size)
    }

    /**
     * A comma inside prose splits a row even when no number is involved: "a receipt, and invoice
     * match" lands as two extra cells. The header names the columns, so the overflow stays in the
     * last column as the sentence it was, and the row is as wide as its header.
     */
    @Test
    fun `a row split twice comes back to the width of its header`() {
        val rows = listOf(
            listOf("Code", "Description", "Steps"),
            listOf(
                "C-02", "Three-way match", "1. Confirm match", "receipt", "and invoice match"
            ),
            listOf("C-03", "اعتماد القيود اليدوية فوق 50", "000 ريال من مدير مالي مستقل", "Manual")
        )
        val joined = ArtifactWriter.joinSplitNumbers(rows.drop(1), 3)
        assertEquals(3, joined[0].size)
        assertEquals("1. Confirm match, receipt, and invoice match", joined[0][2])
        assertEquals(3, joined[1].size)
        assertEquals(
            "اعتماد القيود اليدوية فوق 50,000 ريال من مدير مالي مستقل",
            joined[1][1]
        )
    }

    /**
     * A body sent as JSON has no delimiter to trip over: a comma, a quote and a line break all stay
     * inside their cell. The audit-support control matrix came back as thirty-one rows because the
     * testing steps were written across several lines in one cell.
     */
    /**
     * A JSON workbook with one quote missing is refused, not split on its commas. The audit-support
     * control matrix arrived that way and landed as one row of 155 columns of raw JSON.
     */
    @Test
    fun `a json body that does not parse writes no workbook`() {
        val store = store()
        val body = """{"sheets":[{"name":"Control_Matrix","rows":[["Control_ID","Description"],[C-03","Manual entries above 50,000"]]}]}"""
        val result = ArtifactWriter.write(store, "conv-1", "controls.xlsx", "xlsx", body)
        assertTrue("a broken JSON body is refused: ${result.text}", result.isError)
        assertTrue(
            "the refusal says what to do: ${result.text}",
            result.text.contains("does not parse")
        )
        assertTrue("nothing was written", store.artifacts.value.isEmpty())
    }

    @Test
    fun `a json body keeps a comma and a line break inside the cell`() {
        val store = store()
        val body = """[
            ["Code", "Testing steps", "Amount"],
            ["C-03", "1. Confirm approval\n2. Select 20 entries", "50000.00"]
        ]""".trimIndent()
        val result = ArtifactWriter.write(store, "conv-1", "controls.xlsx", "xlsx", body)
        assertFalse("a JSON body is accepted: ${result.text}", result.isError)

        val artifact = store.artifacts.value.single()
        val read = TextExtraction.extract(File(store.pathOf(artifact)).readBytes(), xlsxMime, artifact.name)
        val table = read.tables.single()
        assertEquals("header plus one row", 2, table.rowCount)
        assertEquals("three columns", 3, table.columnCount)
        assertTrue(
            "the line break is inside the cell: ${table.cells.first { it.address == "B2" }.text}",
            table.cells.first { it.address == "B2" }.text.contains("1. Confirm approval")
        )
        assertEquals("the amount is a number, not text", 50000.0, table.cells.first { it.address == "C2" }.number!!, 0.001)
    }

    @Test
    fun `a tab-separated body keeps a comma inside the cell`() {
        val store = store()
        val body = "المهمة\tالمسؤول\tالمبلغ\n" +
            "اعتماد القيود فوق 50,000 ريال\tمنى الحربي\t50000.00\n" +
            "مطابقة البنك\tأحمد المصري\t1250.50"
        val result = ArtifactWriter.write(store, "conv-1", "close-plan.xlsx", "xlsx", body)
        assertFalse(result.isError)

        val artifact = store.artifacts.value.single()
        val read = TextExtraction.extract(File(store.pathOf(artifact)).readBytes(), xlsxMime, artifact.name)
        val table = read.tables.single()
        assertEquals("header plus two rows", 3, table.rowCount)
        assertEquals("three columns, not four", 3, table.columnCount)
        assertEquals(
            "the comma stayed inside the cell",
            "اعتماد القيود فوق 50,000 ريال",
            table.cells.first { it.address == "A2" }.text
        )
        assertEquals("منى الحربي", table.cells.first { it.address == "B2" }.text)
    }

    @Test
    fun `an xlsx is a workbook the app's own reader reads back cell for cell`() {
        val store = store()
        val result = ArtifactWriter.write(store, "conv-1", "reconciliation-nov.xlsx", "xlsx", statement)
        assertFalse(result.isError)

        val artifact = store.artifacts.value.single()
        assertEquals(stamped("reconciliation-nov", "xlsx"), artifact.name)
        assertEquals(xlsxMime, artifact.mime)
        val bytes = File(store.pathOf(artifact)).readBytes()
        assertEquals(artifact.sizeBytes, bytes.size.toLong())

        val read = TextExtraction.extract(bytes, xlsxMime, artifact.name)
        assertTrue("the workbook has to be readable: ${read.reason}", read.isUsable)
        val table = read.tables.single()
        assertEquals("header plus three rows", 4, table.rowCount)
        assertEquals("date", table.cells.first { it.address == "A1" }.text)
        assertEquals("Supplier payment", table.cells.first { it.address == "B3" }.text)
        // A number stays a number, so Excel can total the column instead of treating it as text.
        assertEquals(-1450.75, table.cells.first { it.address == "C3" }.number!!, 0.0001)
        assertEquals(12500.0, table.cells.first { it.address == "C2" }.number!!, 0.0001)
    }

    @Test
    fun `the name cannot point outside the artifacts folder`() {
        val store = store()
        val result = ArtifactWriter.write(store, null, "../../etc/passwd", "csv", statement)
        assertFalse(result.isError)
        val artifact = store.artifacts.value.single()
        assertTrue(
            "the name cannot carry a path out of the folder: ${artifact.name}",
            !artifact.name.contains("/") && !artifact.name.contains("\\")
        )
        assertTrue(
            "and it keeps what the user asked for: ${artifact.name}",
            artifact.name.startsWith("passwd") && artifact.name.endsWith(".csv")
        )
        val path = File(store.pathOf(artifact)).canonicalPath
        val folder = File(ApplicationProvider.getApplicationContext<Application>().filesDir, "artifacts")
            .canonicalPath
        assertTrue("the file has to stay inside the artifacts folder: $path", path.startsWith(folder + File.separator))
    }

    @Test
    fun `content over the cap is refused and says the limit`() {
        val store = store()
        val huge = "a,b\n" + "x".repeat(ArtifactWriter.MAX_CHARS)
        val result = ArtifactWriter.write(store, null, "big.csv", "csv", huge)
        assertTrue(result.isError)
        assertTrue(result.text.contains(ArtifactWriter.MAX_CHARS.toString()))
        assertTrue("nothing may be written", store.artifacts.value.isEmpty())
    }

    @Test
    fun `an unknown format is refused rather than guessed`() {
        val store = store()
        val result = ArtifactWriter.write(store, null, "deck.pptx", "pptx", statement)
        assertTrue(result.isError)
        assertTrue(store.artifacts.value.isEmpty())
    }

    /**
     * A report, written through the tool and read back through the reader that ships with the app.
     *
     * The point of the round trip is the same as the workbook's: what the writer produces has to be
     * what the viewer can show, or the card in the chat opens onto nothing.
     */
    @Test
    fun `a word report lands as a docx the app can read back`() {
        val store = store()
        val report = """
            # تقرير التسوية البنكية
            إجمالي الإيرادات 1,234,567.89 ريال.
        """.trimIndent()

        val result = ArtifactWriter.write(store, "conv-2", "report.docx", "docx", report)

        assertFalse(result.text, result.isError)
        val artifact = store.artifacts.value.single()
        assertEquals("docx", artifact.name.substringAfterLast('.'))
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", artifact.mime)
        val bytes = File(store.pathOf(artifact)).readBytes()
        assertEquals("a docx is a zip with the document in it", "PK", String(bytes, 0, 2, Charsets.US_ASCII))
        val read = TextExtraction.extract(bytes, artifact.mime, artifact.name)
        assertTrue("the report has to read back: ${'$'}{read.reason}", read.text.contains("التسوية"))
    }

    @Test
    fun `a pdf report lands as a pdf the app can read back`() {
        val store = store()
        val report = """
            # تقرير التسوية البنكية
            إجمالي الإيرادات 1,234,567.89 ريال.
        """.trimIndent()

        val result = ArtifactWriter.write(store, "conv-3", "report.pdf", "pdf", report)

        assertFalse(result.text, result.isError)
        val artifact = store.artifacts.value.single()
        assertEquals("pdf", artifact.name.substringAfterLast('.'))
        assertEquals("application/pdf", artifact.mime)
        val bytes = File(store.pathOf(artifact)).readBytes()
        assertEquals("%PDF", String(bytes, 0, 4, Charsets.US_ASCII))
        val read = TextExtraction.extract(bytes, artifact.mime, artifact.name)
        assertTrue("the report has to read back: ${'$'}{read.reason}", read.text.contains("التسوية"))
    }

    @Test
    fun `a report with no blocks writes no file`() {
        val store = store()
        val result = ArtifactWriter.write(store, null, "empty.docx", "docx", "   \n\n ")
        assertTrue(result.isError)
        assertTrue(store.artifacts.value.isEmpty())
    }

    @Test
    fun `the tool call shape the model sends is understood`() {
        val store = store()
        val arguments = """{"name":"reconciliation-nov.xlsx","format":"xlsx","content":${
            org.json.JSONObject.quote(statement)
        }}"""
        val result = ArtifactWriter.run(store, "conv-7", arguments)
        assertFalse(result.text, result.isError)
        val artifact = store.artifacts.value.single()
        assertNotNull(artifact)
        assertEquals("conv-7", artifact.conversationId)
        assertEquals(stamped("reconciliation-nov", "xlsx"), artifact.name)
    }

    @Test
    fun `a body with sheet markers becomes a workbook with those sheets, styled`() {
        val store = store()
        val body = listOf(
            "## التسوية البنكية",
            "@ الحساب: 1201020001",
            "@ الفترة: 01/09/2026 - 30/09/2026",
            "البند,المبلغ",
            "==كشف الحساب",
            "رصيد الإقفال,\"13,193.85\"",
            "==دفتر الأستاذ",
            "رصيد الإقفال,\"13,193.85\"",
            "الفرق,\"0.00\"",
            "## دفتر الأستاذ",
            "تاريخ البنك,البيان,المبلغ",
            "08/09/2026,شركة مشد,\"572.00\"",
            "10/09/2026,محطة النجاح,\"-11,040.00\"",
            "## كشف البنك",
            "التاريخ,البيان,المبلغ,الرصيد الجاري",
            "30/09/2026,شركة مشد,\"572.00\",\"11,905.05\"",
            "## المطابقة اليومية",
            "اليوم,مطابق,غير مطابق",
            "08/09/2026,2,0"
        ).joinToString("\n")
        val result = ArtifactWriter.write(store, "conv-2", "reconciliation-sep.xlsx", "xlsx", body)
        assertFalse(result.text, result.isError)

        val artifact = store.artifacts.value.single()
        assertEquals(xlsxMime, artifact.mime)
        val read = TextExtraction.extract(File(store.pathOf(artifact)).readBytes(), xlsxMime, artifact.name)
        assertTrue("the workbook has to be readable: ${read.reason}", read.isUsable)
        assertEquals(
            listOf("التسوية البنكية", "دفتر الأستاذ", "كشف البنك", "المطابقة اليومية"),
            read.tables.map { it.name }
        )
        val pairs = read.tables.first { it.name == "دفتر الأستاذ" }
        assertEquals("a date is a date", CellKind.DATE, pairs.cells.first { it.address == "A2" }.kind)
        assertEquals("a payment is a number with its sign", -11040.0, pairs.cells.first { it.address == "C3" }.number!!, 0.0001)

        // The title block sits above the table, and the table still starts where it should.
        val summary = read.tables.first { it.name == "التسوية البنكية" }
        assertEquals("الحساب", summary.cells.first { it.address == "A1" }.text)
        assertEquals("1201020001", summary.cells.first { it.address == "B1" }.text)
        assertEquals("the header row follows the title block and a blank line", "البند", summary.cells.first { it.address == "A4" }.text)
        // A column of amounts stays a column of amounts: text in it would make the sheet untotallable.
        val balance = summary.cells.first { it.address == "B6" }
        assertEquals(CellKind.NUMBER, balance.kind)
        assertEquals(13193.85, balance.number!!, 0.0001)
    }

    /**
     * The name a file gets: the stem the model asked for, the day it was written, and the format.
     * The day is part of the name because two runs of the same skill are two files in the list.
     */
    private fun stamped(stem: String, format: String): String =
        stem + "-" +
            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) +
            "." + format
}
