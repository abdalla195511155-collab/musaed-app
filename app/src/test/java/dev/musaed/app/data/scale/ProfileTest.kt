package dev.musaed.app.data.scale

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The profile and the passes, on numbers that can be checked by hand.
 *
 * Every assertion here is an exact count: 6,000 rows, four accounts, 1,240 matches. A profile that
 * is off by one row is worse than no profile, because the answer built on it looks right.
 */
class ProfileTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `the profile counts rows, types and distinct values exactly`() {
        val file = ScaleFixture.statement(temp.root, 6_000)
        val profile = FileProfile.ofFile(file)
        assertEquals(6_000L, profile.rows)
        assertEquals(12, profile.columns.size)
        assertEquals(ColumnType.DATE, profile.columns[0].type)
        assertEquals(ColumnType.TEXT, profile.columns[2].type)
        assertEquals(ColumnType.DECIMAL, profile.columns[4].type)
        // Four accounts, and they are listed with their counts because there are few enough.
        assertEquals(4, profile.columns[7].distinct)
        assertEquals(4, profile.columns[7].values.size)
        assertEquals(1_500L, profile.columns[7].values.first().second)
        assertEquals(5, profile.columns[10].distinct)
        // The notes column is blank on most rows, and that is a fact about the data.
        assertTrue(profile.columns[11].blanks > 5_000)
        // 6,000 rows of a 12-column statement, and the sample is five rows of it.
        assertEquals(5, profile.sample.size)
    }

    @Test
    fun `the profile stays inside its budget on a file sixty thousand rows wide`() {
        val file = ScaleFixture.wide(temp.root, 60_000)
        val profile = FileProfile.ofFile(file)
        val text = profile.text()
        assertEquals(60_000L, profile.rows)
        assertTrue("profile was ${text.length} characters", text.length <= Limits.PROFILE_CHARS)
        // The budget is a few hundred tokens, not a few thousand.
        assertTrue("profile was ${text.length} characters", text.length < 4_000)
    }

    @Test
    fun `a filter counts what it matched and a page does not carry the rest`() {
        val file = ScaleFixture.statement(temp.root, 6_000)
        DelimitedSource(file).use { source ->
            val columns = source.columns
            val conditions = Pass.parseWhere("debit > 0 and account = 1001", columns)
            val page = Pass.page(source, conditions, emptyList(), 1, 50)
            // Every third row has a debit, and every fourth row is account 1001.
            val expected = (0 until 6_000).count { it % 3 == 0 && it % 4 == 0 }
            assertEquals(expected.toLong(), page.matched)
            assertEquals(50, page.rows.size)
            assertTrue(page.rows.all { Values.number(it.cell(4))!!.signum() > 0 })
        }
    }

    @Test
    fun `a sorted page is the true first page, not the first page it happened to see`() {
        val file = ScaleFixture.statement(temp.root, 6_000)
        DelimitedSource(file).use { source ->
            val order = Pass.parseOrder("balance desc", source.columns)
            val page = Pass.page(source, emptyList(), order, 1, 10)
            assertEquals(10, page.rows.size)
            val balances = page.rows.map { Values.number(it.cell(6))!! }
            assertEquals(balances.sortedDescending(), balances)
            // The largest balance in the file, wherever it sits in the file.
            val all = source.rows().map { Values.number(it.cell(6))!! }.maxOrNull()
            assertEquals(all, balances.first())
        }
    }

    @Test
    fun `a grouping sums in one pass and its totals add up to the file`() {
        val file = ScaleFixture.statement(temp.root, 6_000)
        DelimitedSource(file).use { source ->
            val groupColumn = Pass.columnIndex(source.columns, "account")!!
            val measures = Pass.parseMeasures("count, sum credit", source.columns)
            val result = Pass.aggregate(source, emptyList(), listOf(groupColumn), measures)
            assertEquals(4L, result.totalGroups)
            assertEquals(6_000L, result.scanned)
            val counts = result.groups.sumOf { it.values.first().toLong() }
            assertEquals(6_000L, counts)
            // The four group sums are the file's total credit, to the fils.
            val total = source.rows().sumOf { Values.number(it.cell(5)) ?: java.math.BigDecimal.ZERO }
            val grouped = result.groups.sumOf { Values.number(it.values[1]) ?: java.math.BigDecimal.ZERO }
            assertEquals(0, total.compareTo(grouped))
        }
    }

    @Test
    fun `a join says how many rows matched on each side`() {
        val left = ScaleFixture.statement(temp.root, 6_000)
        val right = ScaleFixture.ledger(temp.root, 3_140)
        val leftSource = DelimitedSource(left)
        val rightSource = XlsxSource(right)
        leftSource.use { l ->
            rightSource.use { r ->
                val result = Pass.join(
                    l,
                    r,
                    Pass.columnIndex(l.columns, "reference")!!,
                    Pass.columnIndex(r.columns, "reference")!!,
                    keepUnmatchedLeft = true
                )
                assertEquals(6_000L, result.leftRows)
                assertEquals(3_140L, result.rightRows)
                // Every ledger reference is one of the statement's first 6,000 references.
                assertEquals(3_140L, result.matchedLeft)
                assertEquals(2_860L, result.unmatchedLeft)
                assertTrue(result.sample.isNotEmpty())
            }
        }
    }

    @Test
    fun `a write streams every matching row and the workbook reads back`() {
        val file = ScaleFixture.statement(temp.root, 6_000)
        val out = File(temp.root, "filtered.xlsx")
        DelimitedSource(file).use { source ->
            val conditions = Pass.parseWhere("account = 1001", source.columns)
            val written = Pass.write(
                source = source,
                conditions = conditions,
                order = emptyList(),
                out = out,
                sheetName = "Account 1001",
                format = "xlsx",
                columnTypes = source.columns.map { ColumnType.TEXT }
            )
            assertEquals(1_500L, written.rows)
            assertTrue(written.bytes > 1_000)
        }
        XlsxSource(out).use { back ->
            assertEquals(12, back.columns.size)
            assertEquals(1_500, back.rows().count())
            assertTrue(back.rows().all { it.cell(7) == "1001" })
        }
    }

    @Test
    fun `a written workbook holds numbers as numbers and dates as dates`() {
        val file = File(temp.root, "typed.xlsx")
        XlsxOut.write(
            file = file,
            sheetName = "Typed",
            columns = listOf("date", "amount", "count", "note"),
            types = listOf(ColumnType.DATE, ColumnType.DECIMAL, ColumnType.INT, ColumnType.TEXT),
            rows = listOf(
                listOf("2026-03-05", "-1,234.50", "12", "x"),
                listOf("2026-03-06", "99.99", "7", "y")
            ).iterator()
        )
        // Read the sheet XML directly: the number must be a number cell, not text.
        val xml = java.util.zip.ZipFile(file).use { zip ->
            zip.getInputStream(zip.getEntry("xl/worksheets/sheet1.xml")).readBytes().toString(Charsets.UTF_8)
        }
        assertTrue("amount cell: " + xml.take(1) + xml.substringAfter("<row r=\"2\">").take(300),
            xml.contains("""<c r="B2" s="2"><v>-1234.5</v></c>"""))
        assertTrue(xml.contains("""<c r="C2" s="4"><v>12</v></c>"""))
        assertTrue(xml.contains("""<c r="A2" s="3"><v>${XlsxOut.serial(java.time.LocalDate.of(2026, 3, 5))}</v></c>"""))
        assertTrue(xml.contains("""state="frozen""""))
        assertTrue(xml.contains("autoFilter"))
    }

    @Test
    fun `a filter on a date column compares calendar days, not strings`() {
        val file = File(temp.root, "dates.csv")
        file.writeText(
            "date,amount\n05/03/2026,10\n2026-03-06,20\n07/03/2026,30\n"
        )
        DelimitedSource(file).use { source ->
            val conditions = Pass.parseWhere("date >= 2026-03-06", source.columns)
            val counts = Pass.count(source, conditions)
            assertEquals(2L, counts.matched)
            assertFalse(counts.matched == 3L)
        }
    }
}
