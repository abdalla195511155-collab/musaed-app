package dev.musaed.app.ui.artifacts

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * The first pages of a PDF, drawn as the pages they are.
 *
 * A report is laid out on a page, and its preview used to be the text read back out of it: the
 * lines were right but the page was not, and a date came out with its parts swapped because the
 * text view laid the sentence out again its own way. Drawing the page removes the question - what
 * is on screen is what is in the file - and it shows a table as a table.
 *
 * Android's own [PdfRenderer] does the drawing, so this costs no dependency and no network. The
 * bitmaps are kept, not recycled, because the screen holds them until it is closed; [MAX_PAGES]
 * pages at [WIDTH_PX] is a few megabytes, and the rest of the document is a tap away in the app
 * that opens PDFs.
 */
internal object PdfPreviewImages {

    /** A phone screen is about this wide, so this is as sharp as the preview can show. */
    const val WIDTH_PX = 900

    /** The first pages, not the whole statement: a preview is not a reading session. */
    const val MAX_PAGES = 2

    data class Pages(val images: List<Bitmap>, val total: Int)

    /** Null when the file cannot be drawn, which is the caller's cue to fall back to its text. */
    fun render(file: File, maxPages: Int = MAX_PAGES, widthPx: Int = WIDTH_PX): Pages? =
        runCatching {
            if (!file.isFile) return null
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(descriptor)
            try {
                val total = renderer.pageCount
                val images = ArrayList<Bitmap>(minOf(total, maxPages))
                for (index in 0 until minOf(total, maxPages)) {
                    val page = renderer.openPage(index)
                    try {
                        val scale = widthPx.toFloat() / page.width
                        val width = maxOf(1, (page.width * scale).toInt())
                        val height = maxOf(1, (page.height * scale).toInt())
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        // A page with nothing behind its text draws as transparent, which reads as
                        // a black page. The paper is white.
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        images += bitmap
                    } finally {
                        page.close()
                    }
                }
                Pages(images, total)
            } finally {
                runCatching { renderer.close() }
                runCatching { descriptor.close() }
            }
        }.getOrNull()
}
