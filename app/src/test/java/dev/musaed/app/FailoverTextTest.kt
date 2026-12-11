package dev.musaed.app

import dev.musaed.app.data.ErrorText
import dev.musaed.app.data.FailoverText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FailoverTextTest {

    @Test
    fun oneKeyUsesItsOwnArabicReason() {
        val line = FailoverText.summary(listOf("OpenAI" to "Rate limited (429)"), "Rate limited (429)")
        assertEquals(ErrorText.arabic("Rate limited (429)"), line)
        assertTrue(line.contains("429"))
    }

    @Test
    fun severalKeysNameEachOne() {
        val line = FailoverText.summary(
            listOf("OpenAI" to "Key rejected (401)", "Groq" to "Rate limited (429)"),
            "Rate limited (429)"
        )
        assertTrue(line.startsWith("جربت 2 مفاتيح"))
        assertTrue(line.contains("OpenAI"))
        assertTrue(line.contains("Groq"))
        assertTrue(line.contains("401"))
        assertTrue(line.contains("429"))
    }

    @Test
    fun emptyAttemptsFallBackToTheLastError() {
        assertTrue(FailoverText.summary(emptyList(), "Network error").contains("النت"))
        assertEquals("حصل خطأ مش متوقع.", FailoverText.summary(emptyList(), null))
    }

    @Test
    fun arabicTextIsNeverRemapped() {
        val already = "جربت 2 مفاتيح: OpenAI — المفتاح مرفوض (401)."
        assertEquals(already, ErrorText.arabic(already))
    }

    @Test
    fun technicalTextStillMaps() {
        assertTrue(ErrorText.arabic("Key rejected (401)").startsWith("المفتاح مرفوض"))
    }
}
