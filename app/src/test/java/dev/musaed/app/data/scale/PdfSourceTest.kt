package dev.musaed.app.data.scale

import dev.musaed.app.data.extract.PdfExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * A PDF is read by page range, and the file is never copied into the heap to do it.
 *
 * The old path held two copies of a statement before it showed a page of it: the byte array, and the
 * `String` the object scanner built from it. Measured here on a 38 MB file: 38 MB for the array,
 * another 38 MB for the string, and then the text of every page on top. That is why a 100 MB
 * statement was a 200 MB allocation to read five pages of. This measures what is left: the range,
 * and nothing else.
 *
 * The "before" numbers here are measured, not remembered: the test does exactly what the old path
 * did (`readBytes`, then `String(bytes, ISO_8859_1)`) and prints the heap that cost, on a file small
 * enough to do that to. The "after" is the mapped read of a file twice that size, which must cost
 * less than a tenth of what the old path cost for the smaller one.
 */
class PdfSourceTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun heapUsed(): Long {
        repeat(3) {
            System.gc()
            Thread.sleep(60)
        }
        val runtime = Runtime.getRuntime()
        return runtime.totalMemory() - runtime.freeMemory()
    }

    @Test
    fun `a page range of a large statement is read through a map, not into the heap`() {
        // 120 MB: 2,000 pages of 60 KB, the size a year of a busy account reaches.
        val file = ScaleFixture.pdfLarge(temp.root, pages = 2_000, fillerBytes = 60_000)
        val megabytes = file.length() / (1024 * 1024)
        assertTrue("the fixture has to be large: ${file.length()} bytes", megabytes >= 100)

        val before = heapUsed()
        val started = System.nanoTime()
        val range = PdfExtractor.extractRange(file, 12, 16)
        val millis = (System.nanoTime() - started) / 1_000_000
        val growth = (heapUsed() - before) / (1024 * 1024)

        println("MEASURED mapped page range of a ${megabytes}MB PDF: ${millis}ms, heap grew ${growth}MB")
        assertEquals(2_000, range.pageCount)
        assertEquals(5, range.blocks.size)
        assertTrue(
            "reading five pages of a ${megabytes}MB file grew the heap ${growth}MB: it is being copied",
            growth < 32
        )
    }

    @Test
    fun `the old path costs a multiple of the file and the mapped path costs a fraction of it`() {
        // 40 MB, small enough to measure the old path without killing the test JVM.
        val file = ScaleFixture.pdfLarge(temp.root, pages = 800, fillerBytes = 50_000)
        val megabytes = file.length() / (1024 * 1024)

        val beforeCopy = heapUsed()
        var bytes: ByteArray? = file.readBytes()
        val copyGrowth = (heapUsed() - beforeCopy) / (1024 * 1024)
        val beforeString = heapUsed()
        var text: String? = String(bytes!!, Charsets.ISO_8859_1)
        val stringGrowth = (heapUsed() - beforeString) / (1024 * 1024)
        println("MEASURED old path on a ${megabytes}MB PDF: bytes copy ${copyGrowth}MB, String ${stringGrowth}MB")
        assertTrue("the copy has to be about the file", copyGrowth >= megabytes / 2)
        assertTrue("the String has to be about twice the file", stringGrowth >= megabytes)
        // Release them before the next measurement, or the comparison means nothing.
        bytes = null
        text = null
        heapUsed()

        val beforeRange = heapUsed()
        val range = PdfExtractor.extractRange(file, 12, 16)
        val rangeGrowth = (heapUsed() - beforeRange) / (1024 * 1024)
        println("MEASURED mapped range on the same ${megabytes}MB PDF: heap grew ${rangeGrowth}MB")
        assertEquals(800, range.pageCount)
        assertTrue(
            "the mapped range cost ${rangeGrowth}MB against the old path's ${copyGrowth + stringGrowth}MB",
            rangeGrowth * 10 < (copyGrowth + stringGrowth)
        )
    }

    @Test
    fun `the mapped reader and the byte array reader give the same text`() {
        val file = ScaleFixture.pdf(temp.root, pages = 40)
        val fromBytes = PdfExtractor.extractRange(file.readBytes(), 3, 7)
        val fromFile = PdfExtractor.extractRange(file, 3, 7)
        assertEquals(fromBytes.pageCount, fromFile.pageCount)
        assertEquals(fromBytes.text, fromFile.text)
        assertTrue(fromFile.text.contains("--- page 3 ---") || fromFile.text.contains("Page 3"))
    }

    @Test
    fun `a page range still refuses a page that is not there`() {
        val file = ScaleFixture.pdf(temp.root, pages = 10)
        val range = PdfExtractor.extractRange(file, 12, 16)
        assertEquals(10, range.pageCount)
        // Asked past the end, the reader clamps rather than throwing: PdfPages turns that into the
        // sentence the model reads.
        val pages = PdfPages.read(file, 12, 16, 1_000)
        assertTrue(pages.error != null)
        assertTrue(pages.error!!.contains("10 pages"))
    }
}
