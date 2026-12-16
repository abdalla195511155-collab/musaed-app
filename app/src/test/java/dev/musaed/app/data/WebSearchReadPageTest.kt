package dev.musaed.app.data

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Opening one page, by URL.
 *
 * A research loop is only as good as the page it opens: the text has to be the page's own words
 * without the markup, a non-page has to be refused rather than returned as garbage, and a page that
 * is not text at all must not be read as if it were.
 */
class WebSearchReadPageTest {

    private fun client(status: Int, type: String, body: String): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(status)
                    .message("test")
                    .body(body.toResponseBody(type.toMediaTypeOrNull()))
                    .build()
            }
            .build()

    @Test
    fun `the page's words come back without its markup`() {
        val html = "<html><head><title>t</title><style>p{}</style></head><body>" +
            "<h1>أسعار الشحن</h1><p>الشحن 25 جنيه داخل القاهرة.</p><script>var x=1</script>" +
            "</body></html>"
        // The text of a page is parsed on its own: the network half is the platform's, and a
        // test that fakes HTTP only proves the fake.
        val text = WebSearch.pageText(html)
        assertTrue("the sentence is there: $text", text.contains("الشحن 25 جنيه"))
        assertTrue("no tags survive", !text.contains("<p>") && !text.contains("var x"))
        assertTrue("nor the stylesheet", !text.contains("p{}"))
    }

    @Test
    fun `a non-http address is never opened`() {
        val client = client(200, "text/html", "<p>secret</p>")
        assertNull(WebSearch.readPage("file:///data/data/dev.musaed.app/files/keys.json", client))
        assertNull(WebSearch.readPage("/etc/passwd", client))
    }

    @Test
    fun `a page that is not text is refused`() {
        assertNull(WebSearch.readPage("https://example.com/a.pdf", client(200, "application/pdf", "%PDF-1.4")))
        assertNull(WebSearch.readPage("https://example.com/gone", client(404, "text/html", "<p>no</p>")))
    }

    @Test
    fun `a long page is cut to what one step can read`() {
        val long = "<p>" + "x".repeat(20_000) + "</p>"
        assertEquals(WebSearch.READ_CHARS, WebSearch.pageText(long, WebSearch.READ_CHARS).length)
        assertTrue("a search snippet stays shorter than a page read", WebSearch.PAGE_CHARS < WebSearch.READ_CHARS)
    }

    @Test
    fun `the tool is offered under its own name`() {
        assertEquals("read_page", WebSearch.readDeclaration.name)
        assertEquals("musaed__read_page", WebSearch.qualifiedRead())
        assertTrue(WebSearch.readDeclaration.readOnly)
    }
}
