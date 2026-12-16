package dev.musaed.app

import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import org.junit.Test

/**
 * The scanned statement, read on the device and found again by a search.
 *
 * This is the picture of the OCR path that is worth showing: not "the recognizer ran", but a file
 * with no text layer at all that became searchable, and a word from inside it coming back with its
 * snippet. The file is the two-page scan from the accuracy run, so what is on screen is the same
 * document the numbers in that test are measured against.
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
        awaitTrue(180_000) { Graph.fileWorkspace.status.value.indexed >= 1 }
        waitForText("كشف-ممسوح", 30_000)

        // A word that only exists inside the page, never in the file's name.
        typeIntoField(0, "الراجحي")

        waitForText("نتايج", 60_000)
        shoot("scan-read")
    }
}
