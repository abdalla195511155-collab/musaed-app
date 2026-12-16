package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An HTML artifact is a page, not code.
 *
 * Showing it as text shows the recipe instead of the dish: a sorting table or a chart arrived as a
 * wall of markup. It is previewed as a page, and a page with no bytes is still a file with nothing
 * in it rather than an empty webview.
 */
class ArtifactPagePreviewTest {

    private fun bytes(text: String) = text.toByteArray(Charsets.UTF_8)

    @Test
    fun `an html file becomes a page`() {
        val html = "<!doctype html><html><body><table id=t></table><script>1</script></body></html>"
        val preview = ArtifactPreviews.of("report.html", "text/html", bytes(html))
        assertTrue("it is a page: $preview", preview is ArtifactPreview.Html)
        assertEquals(html, (preview as ArtifactPreview.Html).html)
    }

    @Test
    fun `a page with no type is still a page`() {
        val preview = ArtifactPreviews.of("chart.htm", "", bytes("<p>hi</p>"))
        assertTrue(preview is ArtifactPreview.Html)
    }

    @Test
    fun `a declared page type is enough without the extension`() {
        val preview = ArtifactPreviews.of("download", "text/html", bytes("<p>hi</p>"))
        assertTrue(preview is ArtifactPreview.Html)
    }

    @Test
    fun `an empty page is still an empty file, not an empty screen`() {
        val preview = ArtifactPreviews.of("blank.html", "text/html", ByteArray(0))
        assertTrue(preview is ArtifactPreview.Binary)
    }

    @Test
    fun `a markdown file is not turned into a page`() {
        val preview = ArtifactPreviews.of("notes.md", "text/markdown", bytes("# عنوان"))
        assertTrue("markdown is text, not a page: $preview", preview is ArtifactPreview.Text)
    }
}
