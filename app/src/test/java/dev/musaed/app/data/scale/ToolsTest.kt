package dev.musaed.app.data.scale

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The tool surface, called the way the model calls it: a name, a file, and arguments as JSON.
 *
 * The point of these tests is not that a function works, it is that the answer is the right *size*:
 * a profile, a page, a count, a path. Anything that would put rows into the model's context fails
 * here.
 */
class ToolsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var statement: File
    private lateinit var ledger: File

    private fun lookup(name: String): SourceFile? = when {
        name == "statement.csv" -> SourceFile("statement.csv", statement)
        name == "ledger.xlsx" -> SourceFile("ledger.xlsx", ledger)
        else -> null
    }

    private val artifacts: (String, File, String) -> String = { name, file, mime ->
        val extension = if (mime == "text/csv") "csv" else "xlsx"
        val stored = if (name.endsWith(".$extension")) name else "$name.$extension"
        file.copyTo(File(temp.root, stored), overwrite = true)
        stored
    }

    private fun call(tool: String, json: String): Answer =
        ScaleTools.run(tool, json, ::lookup, artifacts)

    private fun prepare() {
        statement = ScaleFixture.statement(temp.root, 6_000)
        ledger = ScaleFixture.ledger(temp.root, 3_140)
    }

    @Test
    fun `profile_file describes the file and carries no rows`() {
        prepare()
        val answer = call(ScaleTools.PROFILE, """{"file":"statement.csv"}""")
        assertFalse(answer.isError)
        assertTrue(answer.text.contains("6,000"))
        assertTrue(answer.text.contains("account"))
        assertTrue(answer.text.contains("decimal"))
        // A profile is a description: five sample rows at most, and well under the page budget.
        assertTrue(answer.text.length < Limits.PROFILE_CHARS)
        assertTrue(answer.text.lines().size < 40)
    }

    @Test
    fun `read_rows is a range and says which range it is`() {
        prepare()
        val answer = call(ScaleTools.READ_ROWS, """{"file":"statement.csv","offset":2401,"limit":3}""")
        assertFalse(answer.isError)
        assertTrue(answer.text.contains("rows 2,401-2,403 of 6,000"))
        assertTrue(answer.text.contains("next page: offset 2404"))
        // Three rows, not three thousand.
        assertEquals(3, answer.text.lines().count { it.firstOrNull()?.isDigit() == true })
    }

    @Test
    fun `read_rows past the end refuses and says how many rows there are`() {
        prepare()
        val answer = call(ScaleTools.READ_ROWS, """{"file":"statement.csv","offset":9000}""")
        assertTrue(answer.isError)
        assertTrue(answer.text.contains("6,000"))
        assertTrue(answer.text.contains("Offset 9000 is past the last row"))
    }

    @Test
    fun `read_rows never returns more than the page limit`() {
        prepare()
        val answer = call(ScaleTools.READ_ROWS, """{"file":"statement.csv","limit":5000}""")
        assertFalse(answer.isError)
        val rows = answer.text.lines().count { it.firstOrNull()?.isDigit() == true }
        assertTrue("a page returned $rows rows", rows <= Limits.PAGE_ROWS)
        // The answer is bounded by the transcript ceiling as well, and says where it stopped.
        assertTrue(answer.text.length <= Limits.RESULT_CHARS)
    }

    @Test
    fun `a full page keeps its continuation after the transcript ceiling cuts the rows`() {
        prepare()
        // The live emulator run in 48973220397 failed here: a 200-row page is longer than the
        // 20,000-character ceiling, the answer was cut, and the "next page" line was at the end of
        // it, so the model was told to page but not how.
        val answer = call(ScaleTools.READ_ROWS, """{"file":"statement.csv","offset":2401,"limit":200}""")
        assertFalse(answer.isError)
        assertTrue(answer.text.length <= Limits.RESULT_CHARS)
        assertTrue(
            "the way to the next page has to survive the cut: ${answer.text.take(200)}",
            answer.text.contains("next page: offset 2601")
        )
    }

    @Test
    fun `query_rows answers with the exact count`() {
        prepare()
        val answer = call(
            ScaleTools.QUERY_ROWS,
            """{"file":"statement.csv","where":"debit > 0 and account = 1001","limit":5}"""
        )
        assertFalse(answer.isError)
        assertTrue(answer.text.contains("6,000 rows read"))
        val expected = (0 until 6_000).count { it % 3 == 0 && it % 4 == 0 }
        assertTrue(answer.text.contains("$expected matched") || answer.text.contains(String.format("%,d", expected) + " matched"))
    }

    @Test
    fun `aggregate_rows totals a column without the model adding anything up`() {
        prepare()
        val answer = call(
            ScaleTools.AGGREGATE,
            """{"file":"statement.csv","group_by":"account","measure":"count, sum credit"}"""
        )
        assertFalse(answer.isError)
        assertTrue(answer.text.contains("4 groups"))
        assertTrue(answer.text.contains("1001"))
    }

    @Test
    fun `join_rows reports both sides`() {
        prepare()
        val answer = call(
            ScaleTools.JOIN,
            """{"left":"statement.csv","right":"ledger.xlsx","on_left":"reference","on_right":"reference"}"""
        )
        assertFalse(answer.isError)
        assertTrue(answer.text.contains("left 6,000 rows"))
        assertTrue(answer.text.contains("right 3,140 rows"))
        assertTrue(answer.text.contains("matched 3,140"))
    }

    @Test
    fun `write_query writes the file and answers with a path, not rows`() {
        prepare()
        val answer = call(
            ScaleTools.WRITE_QUERY,
            """{"file":"statement.csv","name":"account-1001","format":"xlsx","where":"account = 1001"}"""
        )
        assertFalse(answer.isError)
        assertTrue(answer.text.contains("1,500 rows"))
        assertTrue(answer.text.contains("account-1001.xlsx"))
        val written = File(temp.root, "account-1001.xlsx")
        assertTrue(written.isFile)
        XlsxSource(written).use { assertEquals(1_500, it.rows().count()) }
    }

    @Test
    fun `write_query with nothing matching refuses instead of writing an empty file`() {
        prepare()
        val answer = call(
            ScaleTools.WRITE_QUERY,
            """{"file":"statement.csv","name":"nothing","where":"account = 9999"}"""
        )
        assertTrue(answer.isError)
        assertTrue(answer.text.contains("Nothing was written"))
    }

    @Test
    fun `pdf_pages reads a range of a six hundred page statement`() {
        prepare()
        val pdf = ScaleFixture.pdf(temp.root, 600)
        val answer = ScaleTools.run(
            ScaleTools.PDF_PAGES,
            """{"file":"big.pdf","from":12,"to":16}""",
            { name -> SourceFile(name, pdf) },
            artifacts
        )
        assertFalse(answer.isError)
        assertTrue(answer.text.contains("600 pages"))
        assertTrue(answer.text.contains("showing 12-16"))
        assertTrue(answer.text.contains("--- page 12 ---"))
        assertTrue(answer.text.contains("--- page 16 ---"))
        assertFalse(answer.text.contains("--- page 17 ---"))
        assertTrue(answer.text.contains("next page range: from 17"))
    }

    @Test
    fun `a file that is not there is named as missing, not as empty`() {
        prepare()
        val answer = call(ScaleTools.PROFILE, """{"file":"march.pdf"}""")
        assertTrue(answer.isError)
        assertTrue(answer.text.contains("There is no file called"))
    }

    @Test
    fun `every refusal names the limit and the way round it`() {
        prepare()
        val refusals = listOf(
            call(ScaleTools.QUERY_ROWS, """{"file":"statement.csv","where":"nonsense ~ 5"}"""),
            call(ScaleTools.AGGREGATE, """{"file":"statement.csv","group_by":"nope"}"""),
            call(ScaleTools.WRITE_QUERY, """{"file":"statement.csv","name":"x","format":"docx"}""")
        )
        refusals.forEach { answer ->
            assertTrue(answer.isError)
            assertTrue(answer.text.isNotBlank())
        }
        assertTrue(refusals[0].text.contains("Refused"))
        assertTrue(refusals[1].text.contains("The columns are"))
        assertTrue(refusals[2].text.contains("csv or xlsx"))
    }

    @Test
    fun `a tool answer never enters the transcript above the ceiling`() {
        val huge = "x".repeat(Limits.RESULT_CHARS + 5_000)
        val capped = ScaleTools.capped(huge)
        assertTrue(capped.length <= Limits.RESULT_CHARS)
        assertTrue(capped.contains("cut at"))
    }
}
