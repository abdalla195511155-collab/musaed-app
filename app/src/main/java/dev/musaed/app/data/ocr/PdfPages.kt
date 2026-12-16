package dev.musaed.app.data.ocr

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * The pages of a PDF, as pictures.
 *
 * A scanned statement is a PDF whose pages are images: the app's own PDF reader finds no text in
 * it, correctly, and the only way in is to draw each page and read the pixels. Android's
 * [PdfRenderer] does the drawing, so this costs no dependency and no network.
 *
 * Pages are handed over one at a time and recycled by the caller's callback: a page at
 * [DEFAULT_DPI] is about 15 MB as a bitmap, and a statement has dozens of them.
 */
object PdfPages {

    /**
     * 200 dpi. Measured, not guessed: `docs/OCR.md` carries the same page rendered at several
     * densities, and this is the lowest one that loses nothing.
     */
    const val DEFAULT_DPI = 200

    /** More pages than this is a job for the background queue, not a turn of the screen. */
    const val MAX_PAGES = 60

    fun pageCount(file: File): Int = withRenderer(file) { it.pageCount }

    /**
     * Draws up to [maxPages] pages and hands each one to [onPage] together with its index.
     * Returns how many pages the file actually holds, so a caller can say it stopped early.
     */
    fun forEachPage(
        file: File,
        dpi: Int = DEFAULT_DPI,
        maxPages: Int = MAX_PAGES,
        onPage: (Int, Bitmap) -> Unit
    ): Int = withRenderer(file) { renderer ->
        val total = renderer.pageCount
        val pages = minOf(total, maxPages)
        for (index in 0 until pages) {
            val page = renderer.openPage(index)
            try {
                val scale = dpi / 72f
                val width = maxOf(1, (page.width * scale).toInt())
                val height = maxOf(1, (page.height * scale).toInt())
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                // A page with nothing behind its text renders as transparent, which reads as a
                // black page to anything that flattens it. The paper is white.
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                try {
                    onPage(index, bitmap)
                } finally {
                    bitmap.recycle()
                }
            } finally {
                page.close()
            }
        }
        total
    }

    private fun <T> withRenderer(file: File, block: (PdfRenderer) -> T): T {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(descriptor)
        try {
            return block(renderer)
        } finally {
            runCatching { renderer.close() }
            runCatching { descriptor.close() }
        }
    }
}
