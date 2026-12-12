package dev.musaed.app.data.scale

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The readers, on the things that actually break them: a comma inside a quoted description, a
 * doubled quote, a CRLF from a Windows export, a byte-order mark, a workbook that keeps its strings
 * in a shared table, a date stored as a serial number, and a cell that is simply not there.
 */
class RowsTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `a quoted comma and a doubled quote stay inside one cell`() {
        val file = File(temp.root, "quirks.csv")
        file.writeText(
            "id,description,amount\r\n" +
                "1,\"Panda Market, Riyadh\",100.00\r\n" +
                "2,\"He said \"\"pay now\"\"\",200.50\r\n" +
                "3,\"line one\nline two\",300\r\n"
        )
        DelimitedSource(file).use { source ->
            assertEquals(listOf("id", "description", "amount"), source.columns)
            val rows = source.rows().toList()
            assertEquals(3, rows.size)
            assertEquals("Panda Market, Riyadh", rows[0].cell(1))
            assertEquals("He said \"pay now\"", rows[1].cell(1))
            assertEquals("line one\nline two", rows[2].cell(1))
            assertEquals("200.50", rows[1].cell(2))
        }
    }

    @Test
    fun `a byte order mark does not become part of the first column name`() {
        val file = File(temp.root, "bom.csv")
        file.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "date,amount\n2026-03-05,10\n".toByteArray())
        DelimitedSource(file).use { source ->
            assertEquals("date", source.columns.first())
        }
    }

    @Test
    fun `a semicolon export is read as semicolon separated`() {
        val file = File(temp.root, "semi.csv")
        file.writeText("date;amount;note\n2026-03-05;1.234,50;x\n")
        DelimitedSource(file).use { source ->
            assertEquals(";", source.detail["delimiter"])
            val row = source.rows().first()
            assertEquals("1.234,50", row.cell(1))
            assertEquals(0, java.math.BigDecimal("1234.50").compareTo(Values.number(row.cell(1))))
        }
    }

    @Test
    fun `a workbook keeps its shared strings and its date serials`() {
        val file = ScaleFixture.sharedStringWorkbook(temp.root, 500)
        XlsxSource(file).use { source ->
            assertEquals(listOf("account", "channel", "amount", "date"), source.columns)
            val rows = source.rows().toList()
            assertEquals(500, rows.size)
            assertEquals("1001", rows[0].cell(0))
            assertEquals("ATM", rows[0].cell(1))
            assertEquals("100", rows[0].cell(2))
            // A date stored as a serial number comes back as a date, not as 46023.
            assertEquals("2026-01-01", rows[0].cell(3))
            assertEquals("2026-01-02", rows[1].cell(3))
        }
    }

    @Test
    fun `a workbook the app wrote reads back with the same values`() {
        val file = ScaleFixture.ledger(temp.root, 314)
        XlsxSource(file).use { source ->
            assertEquals(9, source.columns.size)
            val rows = source.rows().toList()
            assertEquals(314, rows.size)
            assertEquals("1", rows[0].cell(0))
            assertEquals("2026-01-01", rows[0].cell(1))
            assertEquals("500", rows[0].cell(5))
        }
    }

    @Test
    fun `a hundred thousand rows are read one at a time`() {
        val file = ScaleFixture.wide(temp.root, 100_000)
        DelimitedSource(file).use { source ->
            var count = 0L
            var last = ""
            for (row in source.rows()) {
                count++
                last = row.cell(3)
            }
            assertEquals(100_000L, count)
            assertEquals("REF99999", last)
        }
    }

    @Test
    fun `a file that is not a table says which format it is instead of guessing`() {
        val file = File(temp.root, "notes.txt")
        file.writeText("hello")
        // .txt is read as delimited text, so this one is readable; a real refusal is a PDF.
        val pdf = ScaleFixture.pdf(temp.root, pages = 2)
        val refused = runCatching { Sources.open(pdf, "statement.pdf") }.exceptionOrNull()
        assertNotNull(refused)
        assertTrue(refused is Refused)
        assertTrue((refused as Refused).sentence.contains("pdf_pages"))
    }
}
