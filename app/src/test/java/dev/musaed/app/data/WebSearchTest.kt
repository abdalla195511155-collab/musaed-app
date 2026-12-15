package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reading a search page, without a network.
 *
 * The parsing is the part that breaks quietly: DuckDuckGo wraps every result in a redirect, and a
 * parser that hands the redirect back gives the model a URL it cannot cite.
 */
class WebSearchTest {

    @Test
    fun `a duckduckgo result keeps its real target, not the redirect`() {
        val html = """
            <div class="result results_links">
              <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fpage%3Fa%3D1&amp;rut=abc">Example page</a>
              <a class="result__snippet" href="x">A snippet about the page.</a>
            </div>
        """.trimIndent()

        val hits = WebSearch.parseDuckDuckGo(html)

        assertEquals(1, hits.size)
        assertEquals("https://example.com/page?a=1", hits[0].url)
        assertEquals("Example page", hits[0].title)
        assertEquals("A snippet about the page.", hits[0].snippet)
    }

    @Test
    fun `a page's text is readable and carries no markup`() {
        val html = "<html><head><style>p{}</style></head><body>" +
            "<script>var x=1</script><p>First line</p><p>Second &amp; last</p></body></html>"

        val text = WebSearch.pageText(html)

        assertTrue("the script is not text: $text", !text.contains("var x"))
        assertTrue("nor is the style: $text", !text.contains("p{}"))
        assertTrue("the words survive: $text", text.contains("First line"))
        assertTrue("and the entity is decoded: $text", text.contains("Second & last"))
    }

    @Test
    fun `an empty page yields no results rather than a made up one`() {
        assertTrue(WebSearch.parseDuckDuckGo("").isEmpty())
        assertTrue(WebSearch.parseDuckDuckGo("<html><body>no results</body></html>").isEmpty())
    }
}
