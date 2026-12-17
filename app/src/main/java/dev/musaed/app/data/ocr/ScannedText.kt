package dev.musaed.app.data.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The one entry point a caller needs: a stored file in, the text it holds out.
 *
 * This is the seam the file pipeline calls when a PDF turns out to have no text of its own, or
 * when the file is a picture. Everything expensive happens off the caller's thread, and every
 * outcome is stated: a format that is not read, an engine that failed, or a reading that came back
 * empty are three different facts and are reported as three different facts.
 */
object ScannedText {

    /** A phone photo is far bigger than any recognizer needs; this is the long edge it is cut to. */
    const val MAX_IMAGE_EDGE = 2500

    /**
     * Reads [file] when it is a picture or a PDF. Returns [OcrOutcome.Unsupported] for anything
     * else, so a caller can decide without guessing what happened.
     */
    suspend fun read(
        context: Context,
        file: File,
        mime: String,
        maxPages: Int = PdfPages.MAX_PAGES,
        dpi: Int = PdfPages.DEFAULT_DPI
    ): OcrOutcome = withContext(Dispatchers.Default) {
        if (!file.exists() || file.length() == 0L) {
            return@withContext OcrOutcome.Failed("الملف مش موجود أو فاضي، فمفيش حاجة تتقرا منه.")
        }
        val type = mime.lowercase()
        when {
            type.startsWith("image/") -> readImage(context, file)
            type == "application/pdf" || file.name.endsWith(".pdf", ignoreCase = true) ->
                readPdf(context, file, maxPages, dpi)
            else -> OcrOutcome.Unsupported(
                "الملف ده مش صورة ولا PDF، فمفيش صفحات تتقرا بالبصريات."
            )
        }
    }

    private suspend fun readImage(context: Context, file: File): OcrOutcome {
        val bitmap = try {
            decodeBounded(file)
        } catch (error: Throwable) {
            return OcrOutcome.Failed("مقدرتش أفتح الصورة: ${error.message ?: error.javaClass.simpleName}")
        } ?: return OcrOutcome.Failed("الصورة تالفة أو بصيغة مش مدعومة.")
        return try {
            val engine = TesseractOcr.open(context)
            try {
                val page = engine.read(bitmap, 0)
                OcrOutcome.Read(OcrDocument(listOf(page), engine.name))
            } finally {
                engine.close()
            }
        } catch (error: Throwable) {
            OcrOutcome.Failed("مقدرتش أشغّل قارئ النص: ${error.message ?: error.javaClass.simpleName}")
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun readPdf(context: Context, file: File, maxPages: Int, dpi: Int): OcrOutcome {
        val pages = ArrayList<OcrPage>()
        return try {
            val engine = TesseractOcr.open(context)
            try {
                val total = PdfPages.forEachPage(file, dpi = dpi, maxPages = maxPages) { index, bitmap ->
                    pages += engine.read(bitmap, index)
                }
                OcrOutcome.Read(
                    OcrDocument(
                        pages = pages,
                        engine = engine.name,
                        truncated = total > pages.size
                    )
                )
            } finally {
                engine.close()
            }
        } catch (error: Throwable) {
            OcrOutcome.Failed("مقدرتش أقرا صفحات الـPDF: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    /** Decodes a picture at no more than [MAX_IMAGE_EDGE] on its long edge, keeping it upright. */
    fun decodeBounded(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_IMAGE_EDGE) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }
}
