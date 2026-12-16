package dev.musaed.app.data.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Arabic the search has to see through.
 *
 * The break this covers: the same word is written several ways in the files people actually have,
 * so a search for «فاتورة» found nothing in a document that says «فأتورة», and «شركة» found
 * nothing in one that says «شركه». Every rule below is one of those spellings.
 */
class ArabicSearchTextTest {

    @Test
    fun `the alef is the same alef however it was typed`() {
        assertEquals(ArabicSearchText.normalise("أحمد"), ArabicSearchText.normalise("احمد"))
        assertEquals(ArabicSearchText.normalise("إبراهيم"), ArabicSearchText.normalise("ابراهيم"))
        assertEquals(ArabicSearchText.normalise("آمنة"), ArabicSearchText.normalise("امنه"))
        assertEquals(ArabicSearchText.normalise("فاتورة"), ArabicSearchText.normalise("فأتورة"))
    }

    @Test
    fun `taa marbuta and alef maqsura match the letters a keyboard writes`() {
        assertEquals(ArabicSearchText.normalise("شركة"), ArabicSearchText.normalise("شركه"))
        assertEquals(ArabicSearchText.normalise("مصطفى"), ArabicSearchText.normalise("مصطفي"))
        assertEquals(ArabicSearchText.normalise("مستشفى"), ArabicSearchText.normalise("مستشفي"))
    }

    @Test
    fun `the short vowels and the tatweel are not part of the word`() {
        assertEquals("كشف", ArabicSearchText.normalise("كَشْف"))
        assertEquals("ملف", ArabicSearchText.normalise("مـــلف"))
        assertEquals("الحساب", ArabicSearchText.normalise("الحِسَاب"))
    }

    @Test
    fun `arabic digits are the digits on the keyboard`() {
        assertEquals("2026", ArabicSearchText.normalise("٢٠٢٦"))
        assertEquals("1450", ArabicSearchText.normalise("۱۴۵۰"))
    }

    @Test
    fun `punctuation breaks words instead of joining them`() {
        assertEquals("كشف حساب", ArabicSearchText.normalise("كشف، حساب."))
        assertEquals("a b", ArabicSearchText.normalise("a,b"))
    }

    @Test
    fun `a query is its words, once each, and never full-text syntax`() {
        val tokens = ArabicSearchText.tokens("  الفاتورة، الفاتورة فاتورة ")
        assertEquals("the article is not part of what the user is looking for", listOf("فاتوره"), tokens)
        assertEquals("فاتوره*", ArabicSearchText.matchExpression(tokens))
        assertEquals("", ArabicSearchText.matchExpression(emptyList()))
    }

    @Test
    fun `the article is not part of the word`() {
        assertEquals("فاتوره", ArabicSearchText.withoutArticle("الفاتوره"))
        assertEquals("فاتوره", ArabicSearchText.withoutArticle("والفاتوره"))
        assertEquals("حساب", ArabicSearchText.withoutArticle("للحساب"))
        assertEquals("a two letter remainder is not a word, so the ك stays", "كلب", ArabicSearchText.withoutArticle("كلب"))
        assertEquals("فاتوره", ArabicSearchText.withoutArticle("فاتوره"))
    }

    @Test
    fun `the index also strips the one letter particles, which the query does not`() {
        assertEquals("ملف", ArabicSearchText.stem("بملف"))
        assertEquals("ملف", ArabicSearchText.stem("وملف"))
        assertEquals(
            "the query side must not strip a ف that is part of the word itself",
            "فاتوره",
            ArabicSearchText.withoutArticle("فاتوره")
        )
    }

    @Test
    fun `the index holds the word both as written and without its prefix`() {
        val indexed = ArabicSearchText.indexText("إجمالي الفاتورة 1450")

        assertTrue(indexed.contains("الفاتوره"))
        assertTrue("the bare word has to be there too: $indexed", indexed.contains("فاتوره"))
    }

    @Test
    fun `a query of more than eight words is cut, not refused`() {
        val tokens = ArabicSearchText.tokens((1..20).joinToString(" ") { "كلمة$it" })
        assertEquals(ArabicSearchText.MAX_TOKENS, tokens.size)
    }

    @Test
    fun `a document that says the invoice is found by the word without its article`() {
        val document = ArabicSearchText.indexText("إجمالي الفاتورة 1450.75 جنيه")

        assertTrue(ArabicSearchText.matches(document, ArabicSearchText.tokens("فاتورة")))
        assertTrue(
            "and the other way round",
            ArabicSearchText.matches(ArabicSearchText.indexText("فاتورة 1450"), ArabicSearchText.tokens("الفاتورة"))
        )
    }

    @Test
    fun `every word of the query has to be in the file`() {
        val tokens = ArabicSearchText.tokens("كشف حساب")
        assertTrue(ArabicSearchText.matches("كشف حساب سبتمبر", tokens))
        assertFalse(ArabicSearchText.matches("كشف سبتمبر", tokens))
        assertFalse("an empty query matches nothing", ArabicSearchText.matches("كشف حساب", emptyList()))
    }

    @Test
    fun `the snippet is the words around the match, not the top of the file`() {
        val text = "بسم الله\n" + "حشو ".repeat(80) + "\nالفاتورة رقم 4021 بتاريخ 9 نوفمبر\n" + "حشو ".repeat(80)
        val snippet = ArabicSearchText.snippet(text, ArabicSearchText.tokens("فاتورة"), width = 80)

        assertTrue("the match has to be inside the snippet: $snippet", snippet.contains("الفاتورة"))
        assertTrue("a cut snippet says so: $snippet", snippet.startsWith("…") || snippet.endsWith("…"))
        assertTrue("a snippet is not the whole file: ${snippet.length}", snippet.length <= 100)
    }

    @Test
    fun `a match found through a different spelling still puts the right words on screen`() {
        val text = "إجمالي المبلغ في الفاتورة 1450.75 جنيه"
        val snippet = ArabicSearchText.snippet(text, ArabicSearchText.tokens("فاتوره"))

        assertTrue("the snippet is the text as written, not the normalised form: $snippet", snippet.contains("الفاتورة"))
        assertFalse(snippet.contains("الفاتوره"))
    }

    @Test
    fun `a name-only match shows the beginning of the file`() {
        val text = "سطر أول\nسطر تاني"
        val snippet = ArabicSearchText.snippet(text, ArabicSearchText.tokens("كشف"))
        assertEquals("سطر أول سطر تاني", snippet)
    }

    @Test
    fun `an empty file has an empty snippet`() {
        assertEquals("", ArabicSearchText.snippet("", ArabicSearchText.tokens("كشف")))
        assertEquals("", ArabicSearchText.snippet("   ", ArabicSearchText.tokens("كشف")))
    }
}
