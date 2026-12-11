package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossCheckTest {

    @Test
    fun `numbers are extracted regardless of separators`() {
        assertEquals(setOf("1200", "45"), CrossCheck.numbers("سعر 1,200 و 45 جنيه"))
    }

    @Test
    fun `a number only one answer states is a disagreement`() {
        val note = CrossCheck.summary("الرحلة 3 ساعات بـ 1200 ريال", "الرحلة 4 ساعات بـ 1200 ريال")
        assertTrue(note.contains("3"))
        assertTrue(note.contains("4"))
    }

    @Test
    fun `matching answers report no disagreement`() {
        assertEquals(
            "مفيش أرقام مختلفة بين الإجابتين.",
            CrossCheck.summary("النتيجة 42", "النتيجة 42 برضه")
        )
    }

    @Test
    fun `many differences are summarised instead of listed forever`() {
        val note = CrossCheck.summary("1 2 3 4 5 6 7", "8 9 10 11 12 13 14")
        assertTrue(note.contains("وغيرها"))
    }
}
