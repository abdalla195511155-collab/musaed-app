package dev.musaed.app.data.reconcile

import dev.musaed.app.data.extract.TextExtraction
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ledger workbook the live run is given has to read as a ledger.
 *
 * A live run got past the statements once they could be read, and then stopped here: "No postings
 * could be read from gl.xlsx ... the workbook has 1 numeric column(s) besides the date". The
 * fixture has Debit and Credit columns with 315 postings in it, so whatever the extractor hands the
 * builder is not that shape. The failure message carries the shape it did see.
 */
class LedgerFixtureTest {

    private fun fixture(name: String): ByteArray {
        val candidates = listOf(
            File("src/androidTest/assets/$name"),
            File("app/src/androidTest/assets/$name")
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("fixture $name not found from ${File(".").absolutePath}")
        return file.readBytes()
    }

    @Test
    fun the_ledger_fixture_reads_as_a_ledger() {
        val extraction = TextExtraction.extract(
            fixture("gl-september-2026.xlsx"), "xlsx", "gl.xlsx"
        )
        val table = extraction.tables.firstOrNull()
        val shape = if (table == null) "no table (${extraction.reason})"
        else "${table.rowCount} rows x ${table.columnCount} cols; first cells: " +
            (1..3).joinToString(" | ") { r ->
                (0 until minOf(table.columnCount, 7)).joinToString(",") { c ->
                    table.cell(r, c)?.text ?: "-"
                }
            }

        val built = LedgerTableBuilder.build(extraction)
        assertTrue(
            "the ledger fixture has to read as a ledger: problems=${built.problems}; shape=$shape",
            built.rows.size > 250
        )
    }
}
