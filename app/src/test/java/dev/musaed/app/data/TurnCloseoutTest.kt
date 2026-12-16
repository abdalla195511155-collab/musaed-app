package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app's own last line, which is the one the person actually reads when the model could not
 * speak. It must name what was produced and never invent a result.
 */
class TurnCloseoutTest {

    @Test
    fun `it names the files the turn wrote and why it stopped`() {
        val text = TurnCloseout.text("وقفت عند حد 40 جولة أدوات", listOf("كشف-البنك.xlsx", "الملخص.xlsx"), 12)
        assertTrue("the reason comes first: $text", text.startsWith("وقفت عند حد 40 جولة أدوات."))
        assertTrue("both files are named: $text", text.contains("كشف-البنك.xlsx") && text.contains("الملخص.xlsx"))
        assertTrue("the steps are counted: $text", text.contains("12 خطوة"))
    }

    @Test
    fun `with nothing produced it says so instead of dressing it up`() {
        val text = TurnCloseout.text("وقفت: نفس النداء فشل 3 مرات", emptyList(), 0)
        assertTrue("it must not claim a file: $text", text.contains("مفيش ملف اتكتب"))
        assertFalse("and must not offer a summary it does not have: $text", text.contains("اللي اتكتب في الملفات"))
    }

    @Test
    fun `steps without files are counted the way Arabic counts them`() {
        assertTrue(TurnCloseout.text("وقفت", emptyList(), 1).contains("خطوة واحدة"))
        assertTrue(TurnCloseout.text("وقفت", emptyList(), 2).contains("خطوتان"))
        assertTrue(TurnCloseout.text("وقفت", emptyList(), 5).contains("5 خطوات"))
    }

    @Test
    fun `the same file written twice is named once`() {
        val text = TurnCloseout.text("وقفت", listOf("a.csv", "a.csv", " "), 3)
        assertEquals("one name, and the blank dropped", 1, Regex("a\\.csv").findAll(text).count())
    }

    @Test
    fun `an empty reason still reads as a sentence`() {
        val text = TurnCloseout.text("   ", listOf("a.csv"), 1)
        assertTrue("a blank reason becomes the app's own words: $text", text.startsWith("الدور وقف."))
    }
}
