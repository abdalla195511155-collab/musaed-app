package dev.musaed.app.data.ocr

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * On-device OCR: Tesseract 5 with the Arabic and English models, both inside the app.
 *
 * Why not ML Kit, which the app could otherwise use for free: it has no Arabic model at all. Its
 * bundled libraries are Latin, Chinese, Devanagari, Japanese and Korean, and
 * `com.google.mlkit:text-recognition-arabic` does not exist in Google's Maven repository. The
 * measurement is in `docs/OCR.md`; `OcrAccuracyTest` runs ML Kit's Latin recognizer on the same
 * page so the claim is checked on a device and not only in a document.
 *
 * Both models are needed, and that was measured too: Arabic alone reads 2 of 11 dates on a clean
 * statement page, because the digits on a statement are Latin and the Arabic model does not read
 * them. `ara+eng` reads all of them.
 */
class TesseractOcr private constructor(
    private val api: TessBaseAPI,
    override val name: String
) : OcrEngine {

    override fun read(bitmap: Bitmap, index: Int): OcrPage {
        val started = SystemClock.elapsedRealtime()
        api.setImage(bitmap)
        val text = api.getUTF8Text() ?: ""
        // hOCR carries the word boxes. It is what lets a page be shown with what was read marked
        // on it, and it costs one call. A reading without it is still a reading, never a failure.
        val hocr = runCatching { api.getHOCRText(index) }.getOrDefault("")
        return OcrPage(
            index = index,
            text = text,
            hocr = hocr,
            ms = SystemClock.elapsedRealtime() - started
        )
    }

    override fun close() {
        runCatching { api.recycle() }
    }

    companion object {

        /** The languages a statement needs: the prose is Arabic, the figures are Latin. */
        const val ARABIC_AND_ENGLISH = "ara+eng"

        private val LANGUAGES = listOf("ara", "eng")

        /**
         * Opens the engine with its models copied out of the APK on first use.
         *
         * Tesseract reads its models from a directory, so they have to exist as files; copying
         * them once per install is the price of a model that is there with no download.
         */
        suspend fun open(
            context: Context,
            languages: String = ARABIC_AND_ENGLISH
        ): TesseractOcr = withContext(Dispatchers.Default) {
            val root = tessdataRoot(context)
            val api = TessBaseAPI()
            val ready = api.init(root.absolutePath, languages, TessBaseAPI.OEM_LSTM_ONLY)
            if (!ready) {
                runCatching { api.recycle() }
                throw IllegalStateException(
                    "tesseract could not load $languages from ${root.absolutePath}"
                )
            }
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            // A statement is columns of figures: without this, the gaps that line a column up are
            // collapsed and a balance can be read as if it belonged to the cell next to it.
            api.setVariable("preserve_interword_spaces", "1")
            // The page was rendered at a known density; saying so stops Tesseract guessing.
            api.setVariable("user_defined_dpi", "200")
            TesseractOcr(api, "tesseract 5.5.1 ($languages)")
        }

        /** The directory that contains `tessdata/`, with both models copied out of the APK. */
        fun tessdataRoot(context: Context): File {
            val root = File(context.filesDir, "tesseract")
            val data = File(root, "tessdata")
            if (!data.exists()) data.mkdirs()
            for (language in LANGUAGES) {
                val target = File(data, "$language.traineddata")
                if (target.exists() && target.length() > 0L) continue
                context.assets.open("ocr/tessdata/$language.traineddata").use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            }
            return root
        }
    }
}
