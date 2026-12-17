package dev.musaed.app

import dev.musaed.app.data.search.ArabicSearchText
import dev.musaed.app.data.search.FileIndex
import dev.musaed.app.data.search.SearchFilesTool
import dev.musaed.app.data.search.StoredContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the model sees when it searches the user's files.
 *
 * The answer has to do three things at once: place the match (file and line), stay small enough to
 * be worth calling instead of reading the file, and say the difference between "your files do not
 * hold it" and "that file was never read" - the second is not about his files at all.
 */
class SearchFilesToolTest {

    private fun hit(
        name: String,
        fileId: String = name,
        state: String = FileIndex.STATE_INDEXED,
        reason: String = "",
        snippet: String = "…كشف البنك…",
        source: String = FileIndex.SOURCE_FILE
    ) = FileIndex.Hit(
        fileId = fileId,
        source = source,
        name = name,
        mime = "application/pdf",
        state = state,
        reason = reason,
        snippet = snippet
    )

    private fun content(text: String): StoredContent =
        StoredContent(kind = StoredContent.Kind.TEXT, text = text, full = text)

    @Test
    fun `a match is reported with its file and its line`() {
        val body = (1..40).joinToString("\n") { "سطر $it عادي" } +
            "\nكشف البنك لشهر سبتمبر 2026\n" + (42..60).joinToString("\n") { "سطر $it عادي" }
        val result = SearchFilesTool.answer(
            ask = SearchFilesTool.Ask("كشف البنك", "", 6),
            hits = listOf(hit("sep.pdf")),
            content = { content(body) }
        )
        assertFalse(result.isError)
        assertTrue("the file is named: ${result.text}", result.text.contains("sep.pdf"))
        assertTrue("the line is given: ${result.text}", result.text.contains("line 41"))
        assertTrue("and the words around it: ${result.text}", result.text.contains("كشف البنك"))
    }

    @Test
    fun `three passages at most, so the answer stays smaller than the file`() {
        val body = (1..200).joinToString("\n") { if (it % 10 == 0) "كشف البنك هنا $it" else "سطر $it" }
        val result = SearchFilesTool.answer(
            ask = SearchFilesTool.Ask("كشف البنك", "", 6),
            hits = listOf(hit("long.pdf")),
            content = { content(body) }
        )
        val lines = result.text.lines().count { it.trimStart().startsWith("line ") }
        assertEquals(SearchFilesTool.PASSAGES_PER_FILE, lines)
        assertTrue("the answer is a passage, not the file: ${result.text.length}", result.text.length < 2_000)
    }

    @Test
    fun `a file with no text is named with its reason instead of looking empty`() {
        val result = SearchFilesTool.answer(
            ask = SearchFilesTool.Ask("كشف البنك", "", 6),
            hits = listOf(
                hit("scan.png", state = FileIndex.STATE_NO_TEXT, reason = "an image with no text")
            ),
            content = { null }
        )
        assertTrue(
            "the reason is in the answer: ${result.text}",
            result.text.contains("no text") && result.text.contains("an image with no text")
        )
    }

    @Test
    fun `a name-only match says the words are in the name`() {
        val result = SearchFilesTool.answer(
            ask = SearchFilesTool.Ask("كشف البنك", "", 6),
            hits = listOf(hit("كشف البنك.pdf", snippet = "")),
            content = { content("نص مختلف تماماً") }
        )
        assertTrue(
            "the answer says where the words are: ${result.text}",
            result.text.contains("in its name")
        )
    }

    @Test
    fun `a file that holds neither the name nor the text is not called a name match`() {
        val result = SearchFilesTool.answer(
            ask = SearchFilesTool.Ask("كشف البنك", "", 6),
            hits = listOf(hit("sep.pdf", snippet = "")),
            content = { content("نص مختلف تماماً") }
        )
        assertTrue(
            "it says the file has nothing to search: ${result.text}",
            result.text.contains("no text to search")
        )
    }

    @Test
    fun `nothing found says so, and says whether a file was still being read`() {
        val waiting = SearchFilesTool.answer(
            ask = SearchFilesTool.Ask("كشف البنك", "", 6),
            hits = emptyList(),
            content = { null },
            waiting = 2
        )
        assertFalse(waiting.isError)
        assertTrue("it says nothing holds it: ${waiting.text}", waiting.text.contains("No file holds"))
        assertTrue("and that two are still being read: ${waiting.text}", waiting.text.contains("still being read"))

        val done = SearchFilesTool.answer(
            ask = SearchFilesTool.Ask("كشف البنك", "", 6),
            hits = emptyList(),
            content = { null },
            waiting = 0
        )
        assertTrue(
            "with nothing waiting it says the read files do not contain it: ${done.text}",
            done.text.contains("do not contain it")
        )
    }

    @Test
    fun `a broken index is an error, not an empty answer`() {
        val result = SearchFilesTool.answer(
            ask = SearchFilesTool.Ask("كشف البنك", "", 6),
            hits = emptyList(),
            content = { null },
            broken = true
        )
        assertTrue("a broken index must not read as no results", result.isError)
    }

    @Test
    fun `the name filter narrows the files and the limit caps them`() {
        val hits = listOf(hit("sep.pdf"), hit("ledger.xlsx"), hit("sep-2.pdf"))
        val filtered = SearchFilesTool.answer(
            ask = SearchFilesTool.Ask("كشف البنك", "sep", 6),
            hits = hits,
            content = { content("كشف البنك") }
        )
        assertFalse(filtered.text.contains("ledger.xlsx"))
        assertTrue(filtered.text.contains("sep.pdf") && filtered.text.contains("sep-2.pdf"))

        val capped = SearchFilesTool.answer(
            ask = SearchFilesTool.Ask("كشف البنك", "", 1),
            hits = hits,
            content = { content("كشف البنك") }
        )
        assertTrue("only the first file is reported: ${capped.text}", capped.text.contains("1 of 3"))
    }

    @Test
    fun `an empty query is refused instead of answered`() {
        val result = SearchFilesTool.answer(
            ask = SearchFilesTool.Ask("   ", "", 6),
            hits = emptyList(),
            content = { null }
        )
        assertTrue(result.isError)
    }

    @Test
    fun `the arguments are read the way a model writes them`() {
        val ask = SearchFilesTool.ask("""{"query":"كشف البنك","file":"sep","limit":2}""")
        assertEquals("كشف البنك", ask?.query)
        assertEquals("sep", ask?.file)
        assertEquals(2, ask?.limit)

        assertEquals(SearchFilesTool.DEFAULT_LIMIT, SearchFilesTool.ask("""{"query":"x"}""")?.limit)
        assertEquals(SearchFilesTool.MAX_LIMIT, SearchFilesTool.ask("""{"query":"x","limit":99}""")?.limit)
        assertEquals(null, SearchFilesTool.ask("""{"file":"sep"}"""))
    }

    @Test
    fun `the passages put a match on the line it is really on`() {
        val text = "أول سطر\nثاني سطر\nكشف البنك هنا\nرابع سطر"
        val passages = ArabicSearchText.passages(text, ArabicSearchText.tokens("كشف البنك"))
        assertEquals(1, passages.size)
        assertEquals(3, passages.single().line)
        assertTrue(passages.single().text.contains("كشف البنك"))
    }
}
