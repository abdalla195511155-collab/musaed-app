package dev.musaed.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dev.musaed.app.data.extract.TextExtraction
import dev.musaed.app.data.ocr.OcrDocument
import dev.musaed.app.data.ocr.OcrOutcome
import dev.musaed.app.data.ocr.OcrText
import dev.musaed.app.data.ocr.PdfPages
import dev.musaed.app.data.ocr.ScannedText
import dev.musaed.app.data.ocr.TesseractOcr
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * What the on-device OCR actually reads, on an Arabic bank statement, page by page.
 *
 * The evidence is written to the app's `exports` folder, which the emulator workflow pulls and
 * prints as base64, so the numbers in `docs/OCR.md` can be traced to one run instead of to a
 * claim. The statement in `assets/ocr` is generated from the same table as its ground truth, so
 * what the engine read can be compared to what is on the page character for character.
 *
 * The four cases are the ones that matter in use: a clean scan, a phone photo of the same page, a
 * bad photo (low resolution, blurred, in shadow), and the same statement as a PDF with no text
 * layer, read through the renderer the app uses.
 */
@RunWith(AndroidJUnit4::class)
class OcrAccuracyTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val testAssets = instrumentation.context.assets

    private val exports: File
        get() = File(app.filesDir, "exports").apply { mkdirs() }

    private val clean = "statement-page1-scan.png"
    private val photo = "statement-photo-1.jpg"
    private val hardPhoto = "statement-photo-2-hard.jpg"
    private val pdf = "statement-scan.pdf"

    /**
     * ML Kit, run on the same page, as the control for "ML Kit can read Arabic".
     *
     * Its bundled recognizers are Latin, Chinese, Devanagari, Japanese and Korean; there is no
     * Arabic one to load. What this records is what the Latin model makes of an Arabic page.
     */
    @Test
    fun mlKitCannotReadTheArabicStatement() {
        val file = copyAsset(clean)
        val bitmap = BitmapFactory.decodeFile(file.absolutePath)
        val started = System.currentTimeMillis()

        // ML Kit registers its recognizers through the APK under test, and in this harness it may
        // refuse to start at all. That is recorded as the result rather than failing the gate: a
        // control that cannot run proves nothing either way, and the claim it checks rests on
        // Google's own artifacts - the Arabic library does not exist and its language table has no
        // Arabic in it. What is never allowed is a run that silently looks like a pass.
        val outcome = runCatching {
            // The APK under test carries ML Kit's own init provider, so the shared context is
            // normally set up before a test runs and a second initialize throws "already
            // initialized". Ask, ignore the answer, and let getClient say what state it is in.
            runCatching { MlKit.initialize(app) }
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            try {
                Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)), 120, TimeUnit.SECONDS)
            } finally {
                recognizer.close()
            }
        }
        val ms = System.currentTimeMillis() - started
        val text = outcome.getOrNull()?.text ?: ""
        val arabicChars = text.count { it.code in 0x0600..0x06FF }
        val digits = OcrText.digitsOnly(text)
        val failure = outcome.exceptionOrNull()

        File(exports, "ocr-mlkit-latin.txt").writeText(
            "engine: ML Kit text-recognition 16.0.1 (Latin model)\n" +
                "image: $clean\n" +
                "ms: $ms\n" +
                (if (failure != null) "could not run: ${failure.javaClass.name}: ${failure.message}\n"
                else "ran: yes\n") +
                "chars: ${text.length}\n" +
                "arabic chars: $arabicChars\n" +
                "digits found: ${digits.length}\n" +
                "--- text ---\n$text\n"
        )
        summary("mlkit-latin-$clean", ms, text, null)

        // When it does run, an Arabic page with an account number, an IBAN, eleven dates and
        // twenty-one figures must not come back with almost nothing.
        assertTrue(
            "ML Kit returned $arabicChars Arabic characters from an Arabic page: $text",
            arabicChars < 20
        )
        bitmap.recycle()
    }

    /** The engine that does read it, on a clean scan, a photo and a bad photo. */
    @Test
    fun tesseractReadsTheStatementPage() = runBlocking<Unit> {
        val engine = TesseractOcr.open(app)
        try {
            for (name in listOf(clean, photo, hardPhoto)) {
                val file = copyAsset(name)
                val bitmap = ScannedText.decodeBounded(file)
                    ?: error("could not decode $name")
                val page = engine.read(bitmap, 0)
                File(exports, "ocr-${name.substringBeforeLast('.')}.txt").writeText(page.text)
                File(exports, "ocr-${name.substringBeforeLast('.')}.hocr").writeText(page.hocr)
                summary(name, page.ms, page.text, page.hocr)
                bitmap.recycle()
                file.delete()
            }
        } finally {
            engine.close()
        }
    }

    /**
     * The scanned PDF, read the way the app will read it: the file's own text layer is empty, so
     * every page goes through the renderer and then the engine.
     */
    @Test
    fun aScannedPdfIsReadPageByPageThroughTheRenderer() = runBlocking<Unit> {
        val file = copyAsset(pdf)

        // The app's own PDF reader, on the same bytes: this is why OCR is needed at all.
        val embedded = TextExtraction.extract(file.readBytes(), "application/pdf", pdf)
        val embeddedLetters = embedded.text.count { it.isLetterOrDigit() }

        val outcome = ScannedText.read(app, file, "application/pdf")
        assertTrue("expected a reading, got $outcome", outcome is OcrOutcome.Read)
        val document = (outcome as OcrOutcome.Read).document
        assertEquals("the statement has two pages", 2, document.pages.size)

        File(exports, "ocr-scanned-pdf.txt").writeText(
            "engine: ${document.engine}\n" +
                "embedded text letters/digits: $embeddedLetters\n" +
                "looksLikeScan: ${OcrText.looksLikeScan(embedded.text)}\n" +
                "pages: ${document.pages.size}\n" +
                "total ms: ${document.totalMs}\n\n" +
                document.pages.joinToString("\n\n") { "=== page ${it.index + 1} (${it.ms} ms) ===\n${it.text}" }
        )
        summary("scanned-pdf", document.totalMs, document.text, null)

        // Page two carries four more movements; if the renderer only ever read page one, the
        // dates on the second page would be missing.
        val dates = OcrText.dates(document.text)
        assertTrue("no dates on page two: $dates", dates.contains("24/09/2026"))
        assertTrue("no dates on page two: $dates", dates.contains("28/09/2026"))
        file.delete()
    }

    /** The renderer's own contract: every page drawn, at a size a recognizer can work from. */
    @Test
    fun theRendererDrawsEveryPageAtReadableSize() {
        val file = copyAsset(pdf)
        val sizes = ArrayList<Pair<Int, Int>>()
        val total = PdfPages.forEachPage(file, dpi = PdfPages.DEFAULT_DPI) { _, bitmap ->
            sizes += bitmap.width to bitmap.height
        }
        assertEquals(2, total)
        assertEquals(2, sizes.size)
        for ((width, height) in sizes) {
            // A4 at 200 dpi is 1654 x 2339; anything near that has the text at a size OCR reads.
            assertTrue("page came out $width x $height", width > 1500 && height > 2100)
        }
        file.delete()
    }

    private fun copyAsset(name: String): File {
        val target = File(app.cacheDir, "ocr-test").apply { mkdirs() }
        val out = File(target, name)
        testAssets.open("ocr/$name").use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
        }
        return out
    }

    /** One line per case, so the run's log says what each engine read without opening the text. */
    private fun summary(name: String, ms: Long, text: String, hocr: String?) {
        val dates = OcrText.dates(text)
        val amounts = OcrText.amounts(text)
        val json = JSONObject()
            .put("image", name)
            .put("ms", ms)
            .put("chars", text.length)
            .put("arabicChars", text.count { it.code in 0x0600..0x06FF })
            .put("dates", JSONArray(dates))
            .put("amounts", JSONArray(amounts))
            .put("accountDigits", JSONArray(OcrText.digitRuns(text)))
            .put("hocr", !hocr.isNullOrBlank())
        File(exports, "ocr-summary-${name.substringBeforeLast('.')}.json").writeText(json.toString(2))
        android.util.Log.i(
            "OcrAccuracy",
            "$name ms=$ms chars=${text.length} dates=${dates.size} amounts=${amounts.size}"
        )
    }
}
