package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.Cell
import dev.musaed.app.data.extract.CellKind
import dev.musaed.app.data.extract.ExtractionResult
import dev.musaed.app.data.extract.ExtractionStatus
import dev.musaed.app.data.extract.ExtractionTable
import dev.musaed.app.data.extract.TextExtraction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ledger side on the real GL workbook (315 rows, 21 columns, no header row worth the name).
 *
 * Nothing here is read by position: the workbook's own values decide which column is the date, the
 * description, the debit and the credit. These tests hold both halves of that: the real export
 * reads correctly, and a workbook with the same content in a different order reads the same way.
 */
class LedgerTableTest {

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/reconciliation/$name")!!.use { it.readBytes() }

    private fun realLedger(): LedgerTable {
        val extraction = TextExtraction.extract(
            resource("gl-september-2026.xlsx"),
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "gl-september-2026.xlsx"
        )
        assertEquals(ExtractionStatus.OK, extraction.status)
        return LedgerTableBuilder.build(extraction)
    }

    @Test
    fun `the real workbook reads as 314 postings with the opening balance from row 1`() {
        val ledger = realLedger()

        assertEquals(314, ledger.rows.size)
        assertEquals(0, ledger.problems.size)
        val layout = ledger.layout!!
        // The fixture's columns: Account, Date, Journal, Description, Debit, Credit.
        assertEquals("B", layout.letter(layout.dateColumn))
        assertEquals("D", layout.letter(layout.descriptionColumn))
        assertEquals("E", layout.letter(layout.debitColumn))
        assertEquals("F", layout.letter(layout.creditColumn))
        assertEquals(2, layout.openingSheetRow)
        assertEquals(900000.00, ledger.opening!!, 0.005)
    }

    @Test
    fun `the ledger's own totals land on its closing balance`() {
        val ledger = realLedger()

        // The fixture's own totals: 1,224,971.29 of debits including the 900,000 opening row and
        // 378,576.49 of credits, so 324,971.29 in against 378,576.49 out.
        assertEquals(324971.29, ledger.inTotal, 0.005)
        assertEquals(378576.49, ledger.outTotal, 0.005)
        assertEquals(846394.80, ledger.closing!!, 0.005)
        assertEquals(ledger.closing!!, ledger.opening!! + ledger.net, 0.005)
    }

    @Test
    fun `a posting keeps its date, its description and its side`() {
        val ledger = realLedger()
        val first = ledger.rows.first()

        // The generator shuffles the postings, so which one comes first is not fixed. The sheet row
        // is: row 1 is the header and row 2 the opening balance, so the first posting is row 3.
        assertEquals(3, first.sheetRow)
        // The reference columns a real GL export carries, read by their labels rather than by
        // position: the entry number, the document it came from, and the entry type.
        assertEquals("16090001", first.journal)
        assertTrue("a document reference, not the row number", first.document.matches(Regex("\\d{6}")))
        assertEquals("Bank Receipt", first.type)
        val types = ledger.rows.map { it.type }.toSet()
        assertTrue(
            "every posting carries one of the export's own types",
            types.all { it in setOf("Bank Receipt", "Bank Payment", "Journal Entry") }
        )
        assertTrue("and an entry number of its own", ledger.rows.all { it.journal.matches(Regex("\\d{8}")) })
        assertTrue("a posting keeps its date", first.date.startsWith("2026-0"))
        assertTrue("a posting keeps its description", first.description.isNotBlank())
        // What holds for every posting, not just the first: one side of the money columns is
        // filled, and the signed amount follows the side it is on.
        ledger.rows.forEach { row ->
            assertTrue(
                "a posting is on one side only: ${row.description}",
                (row.debit > 0) != (row.credit > 0)
            )
            assertEquals(
                "the signed amount follows the side it is on: ${row.description}",
                if (row.debit > 0) row.debit else -row.credit,
                row.signed,
                0.005
            )
        }
    }

    private fun sheet(rows: List<List<String>>): ExtractionResult {
        val cells = ArrayList<Cell>()
        rows.forEachIndexed { rowIndex, row ->
            row.forEachIndexed { columnIndex, text ->
                val kind = when {
                    text.isEmpty() -> CellKind.EMPTY
                    Dates.iso(text) != null && text.count { it == '-' } == 2 -> CellKind.DATE
                    Money.parse(text) != null -> CellKind.NUMBER
                    else -> CellKind.TEXT
                }
                cells += Cell(
                    address = Cell.addressOf(rowIndex, columnIndex),
                    row = rowIndex,
                    column = columnIndex,
                    kind = kind,
                    text = text,
                    number = if (kind == CellKind.NUMBER) Money.parse(text) else null
                )
            }
        }
        val width = rows.maxOf { it.size }
        return ExtractionResult(
            type = dev.musaed.app.data.extract.DocumentType.XLSX,
            status = ExtractionStatus.OK,
            text = "",
            blocks = listOf(
                dev.musaed.app.data.extract.Block.Table(
                    ExtractionTable("Sheet1", rows.size, width, cells)
                )
            ),
            pageCount = 1
        )
    }

    @Test
    fun `the columns are found by what they hold, not by where they sit`() {
        val ledger = LedgerTableBuilder.build(
            sheet(
                listOf(
                    listOf("الوصف", "دائن", "مدين", "التاريخ"),
                    listOf("رصيد افتتاحي", "0", "1000.00", ""),
                    listOf("حوالة واردة من شركة", "0", "500.00", "2026-09-02"),
                    listOf("دفعة لمورد", "200.00", "0", "2026-09-03")
                )
            )
        )

        assertEquals(2, ledger.rows.size)
        val layout = ledger.layout!!
        assertEquals(3, layout.dateColumn)
        assertEquals(0, layout.descriptionColumn)
        assertEquals(2, layout.debitColumn)
        assertEquals(1, layout.creditColumn)
        assertEquals(1000.00, ledger.opening!!, 0.005)
        assertEquals(1300.00, ledger.closing!!, 0.005)
        assertEquals("حوالة واردة من شركة", ledger.rows[0].description)
        assertEquals(-200.00, ledger.rows[1].signed, 0.005)
    }

    @Test
    fun `a workbook with no date column is refused with a reason`() {
        val ledger = LedgerTableBuilder.build(
            sheet(
                listOf(
                    listOf("الوصف", "مدين", "دائن"),
                    listOf("حوالة", "500.00", "0"),
                    listOf("دفعة", "0", "200.00")
                )
            )
        )

        assertEquals(0, ledger.rows.size)
        assertEquals(null, ledger.layout)
        assertTrue(ledger.problems.isNotEmpty())
        assertTrue(ledger.problems.first().contains("date"))
    }
}
