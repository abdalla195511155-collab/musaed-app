package dev.musaed.app

import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The scanned statement, read on the device and found again by a search.
 *
 * This is the picture of the OCR path that is worth showing: not "the recognizer ran", but a file
 * with no text layer at all that became searchable, and a word from inside it coming back with its
 * snippet. The file is the two-page scan from the accuracy run, so what is on screen is the same
 * document the numbers in that test are measured against.
 *
 * The first version of this test searched for the bank's name and passed on a screen that said
 * "0 results": it waited for the results header, which is drawn for an empty answer too. So the
 * query is no longer a guess - the word is taken from what the app itself says it read - and the
 * test waits for a result row before it takes the picture.
 */
class ScanSearchShotsTest : AppUiTest() {

    override val startRoute: String get() = "files"

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
    }

    @Test
    fun aScannedStatementIsReadAndFoundByASearch() {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets
            .open("ocr/statement-scan.pdf").use { it.readBytes() }

        Graph.ingest.ingest("كشف-ممسوح.pdf") { ByteArrayInputStream(bytes) }

        // The recognizer runs in the background pass on the phone itself: two pages of Arabic and
        // figures, which is not instant on an emulator.
        awaitTrue(180_000) {
            val status = Graph.fileWorkspace.status.value
            status.indexed >= 1 && !status.busy
        }
        waitForText("كشف-ممسوح", 30_000)

        val record = Graph.fileRecords.all().first { it.originalName.contains("كشف-ممسوح") }
        val read = Graph.fileWorkspace.content(record.id)?.searchableText().orEmpty()
        assertTrue("the scan was not read, so there is nothing to search", read.isNotBlank())

        // A word the app says it read, most frequent first: the search cannot be a lucky guess, and
        // a word that repeats is a word the recognizer was sure about.
        val words = read.split(Regex("[^\\p{L}]+")).filter { it.length >= 5 }
        assertTrue("no word long enough to search in the reading", words.isNotEmpty())
        val word = words.groupingBy { it }.eachCount().entries.maxByOrNull { it.value }!!.key

        typeIntoField(0, word)

        awaitTrue(60_000) { !hasText("مفيش نتايج") && hasText("كشف-ممسوح") }
        shoot("scan-read")
    }
}
