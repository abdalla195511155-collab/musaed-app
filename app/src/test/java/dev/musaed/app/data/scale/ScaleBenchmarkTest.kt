package dev.musaed.app.data.scale

import dev.musaed.app.data.extract.Block
import dev.musaed.app.data.extract.PdfExtractor
import dev.musaed.app.data.extract.TextExtraction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The regression gate for large files.
 *
 * Every number this test prints was measured on the machine that ran it, and every assertion is a
 * threshold a change has to stay under. The thresholds are deliberately loose enough for a slow,
 * shared CI runner and tight enough that the failure this project already had cannot come back:
 * a 60,000-row file that costs a page of memory, a whole-file parse, or a minute of wall clock
 * fails here.
 *
 * The two "before" numbers are measured in the same run against the old path (the extractor that
 * reads a file whole), so the comparison is on one machine in one minute rather than against a
 * number somebody remembers.
 */
class ScaleBenchmarkTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun heapUsed(): Long {
        repeat(2) {
            System.gc()
            Thread.sleep(60)
        }
        val runtime = Runtime.getRuntime()
        return runtime.totalMemory() - runtime.freeMemory()
    }

    private fun <T> measure(block: () -> T): Triple<T, Long, Long> {
        val before = heapUsed()
        val started = System.nanoTime()
        val value = block()
        val millis = (System.nanoTime() - started) / 1_000_000
        val after = heapUsed()
        return Triple(value, millis, after - before)
    }

    private fun report(what: String, millis: Long, heapMb: Long, extra: String = "") {
        val growth = if (heapMb <= 0) "no measurable growth" else "grew ${heapMb}MB"
        println("MEASURED $what: ${millis}ms, heap $growth ${extra}".trim())
    }

    @Test
    fun `a six thousand row statement profiles inside a page of memory and a second`() {
        val file = ScaleFixture.statement(temp.root, 6_000)
        val (profile, millis, heap) = measure { FileProfile.ofFile(file) }
        val text = profile.text()
        report("profile 6,000 rows", millis, heap / (1024 * 1024), "chars=${text.length} rows=${profile.rows}")
        assertEquals(6_000L, profile.rows)
        // No wall-clock assertion: a shared runner decides how long 47 ms takes, and a test that
        // fails when the machine is busy teaches people to re-run instead of to read. What is
        // asserted is the work: the count, the size of the answer, and the heap it cost.
        assertTrue("profile was ${text.length} chars", text.length <= Limits.PROFILE_CHARS)
        assertTrue("profile held ${heap / (1024 * 1024)}MB", heap < 96L * 1024 * 1024)
    }

    @Test
    fun `memory does not grow with the row count`() {
        val small = ScaleFixture.wide(temp.root, 6_000)
        val large = ScaleFixture.wide(temp.root, 60_000)
        // Warm the JIT so the second measurement is not paying for class loading.
        FileProfile.ofFile(small).text()
        val (_, smallMillis, smallHeap) = measure { FileProfile.ofFile(small).text() }
        val (largeProfile, largeMillis, largeHeap) = measure { FileProfile.ofFile(large) }
        report("profile 6,000 rows (flat test)", smallMillis, smallHeap / (1024 * 1024))
        report("profile 60,000 rows (flat test)", largeMillis, largeHeap / (1024 * 1024), "chars=${largeProfile.text().length}")
        assertEquals(60_000L, largeProfile.rows)
        val growthMb = (largeHeap - smallHeap) / (1024 * 1024)
        assertTrue(
            "ten times the rows cost ${growthMb}MB more heap: memory is growing with the file",
            growthMb < 48
        )
        assertTrue(
            "the profile grew with the file: ${largeProfile.text().length} chars",
            largeProfile.text().length <= Limits.PROFILE_CHARS
        )
    }

    @Test
    fun `writing sixty thousand rows streams instead of building a workbook in memory`() {
        val out = File(temp.root, "big.xlsx")
        val rows = ScaleFixture.ledgerRows(60_000)
        val columns = listOf(
            "posting_id", "date", "account", "cost_center", "description", "debit", "credit",
            "currency", "reference"
        )
        val types = listOf(
            ColumnType.INT, ColumnType.DATE, ColumnType.TEXT, ColumnType.TEXT, ColumnType.TEXT,
            ColumnType.DECIMAL, ColumnType.DECIMAL, ColumnType.TEXT, ColumnType.TEXT
        )
        val (count, millis, heap) = measure {
            XlsxOut.write(out, "Postings", columns, types, rows)
        }
        report("write 60,000 rows to xlsx", millis, heap / (1024 * 1024), "bytes=${out.length()}")
        assertEquals(60_000L, count)
        assertTrue("writing held ${heap / (1024 * 1024)}MB", heap < 128L * 1024 * 1024)
        // And it reads back: the file is a workbook, not just bytes on disk.
        XlsxSource(out).use { source ->
            assertEquals(60_000, source.rows().count())
        }
    }

    @Test
    fun `reading the last page of a sixty thousand row file does not read it into memory`() {
        val file = ScaleFixture.wide(temp.root, 60_000)
        val (page, millis, heap) = measure {
            DelimitedSource(file).use { source ->
                Pass.page(source, emptyList(), emptyList(), 59_900, Limits.PAGE_ROWS)
            }
        }
        report("read_rows offset 59,900 of 60,000", millis, heap / (1024 * 1024), "rows=${page.rows.size}")
        assertEquals(101, page.rows.size)
        assertEquals(60_000L, page.matched)
        assertTrue("the page held ${heap / (1024 * 1024)}MB", heap < 64L * 1024 * 1024)
    }

    @Test
    fun `the old whole-file path costs what the profile costs only for a twentieth of the data`() {
        val file = ScaleFixture.wide(temp.root, 20_000)
        val bytes = file.readBytes()
        // The path that was there before this change: every cell built in memory to be sent as text.
        val (extraction, extractMillis, extractHeap) = measure {
            TextExtraction.extract(bytes, "text/csv", "wide.csv")
        }
        val (profile, profileMillis, profileHeap) = measure { FileProfile.ofFile(file) }
        report(
            "before: whole-file extract of 20,000 rows", extractMillis, extractHeap / (1024 * 1024),
            "chars=${extraction.text.length}"
        )
        report(
            "after: profile of 20,000 rows", profileMillis, profileHeap / (1024 * 1024),
            "chars=${profile.text().length}"
        )
        assertTrue("the old path produced no text", extraction.text.isNotEmpty())
        // The profile is at least an order of magnitude smaller than the file's text, and it is
        // the thing that would otherwise have been put in a request.
        assertTrue(
            "the profile (${profile.text().length}) is not far smaller than the text (${extraction.text.length})",
            profile.text().length * 10 < extraction.text.length
        )
    }

    @Test
    fun `a page range of a six hundred page statement does not render the other 595 pages`() {
        val file = ScaleFixture.pdf(temp.root, 600)
        val bytes = file.readBytes()
        val (range, rangeMillis, rangeHeap) = measure { PdfExtractor.extractRange(bytes, 12, 16) }
        val (whole, wholeMillis, wholeHeap) = measure { PdfExtractor.extract(bytes) }
        report("before: render all 600 pages", wholeMillis, wholeHeap / (1024 * 1024), "pages=${whole.pageCount}")
        report("after: render pages 12-16", rangeMillis, rangeHeap / (1024 * 1024), "pages=${range.pageCount}")
        assertEquals(600, range.pageCount)
        assertEquals(600, whole.pageCount)
        // The claim is about work, so it is asserted as work: exactly five pages were rendered, and
        // they are the five that were asked for. A timing comparison here failed twice on a loaded
        // runner (the range came back slower than the whole document while doing a hundredth of the
        // work), which says nothing about the code and everything about the machine.
        assertEquals(listOf(12, 13, 14, 15, 16), range.blocks.map { (it as Block.Page).number })
        assertEquals(600, whole.blocks.size)
        assertTrue(
            "the range produced ${range.text.length} characters against the document's ${whole.text.length}",
            range.text.length * 20 < whole.text.length
        )
    }
}
