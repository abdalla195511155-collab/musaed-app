package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorTextTest {

    @Test
    fun `a rejected key says what to do`() {
        val text = ErrorText.arabic("Key rejected (401)")
        assertTrue(text.contains("401"))
        assertTrue(text.contains("الإعدادات"))
    }

    @Test
    fun `a dropped stream is not reported as a bad key`() {
        assertEquals("الاتصال اتقطع أثناء الرد.", ErrorText.arabic("Stream dropped: closed"))
    }

    @Test
    fun `provider detail is kept after the arabic line`() {
        val text = ErrorText.arabic("Rate limited (429): slow down")
        assertTrue(text.contains("429"))
        assertTrue(text.contains("slow down"))
    }

    @Test
    fun `a connector that is down says so`() {
        assertEquals("مش قادر أوصل للكونكتور.", ErrorText.arabic("Could not reach this connector: timeout"))
    }

    @Test
    fun `an empty failure still reads as a sentence`() {
        assertTrue(ErrorText.arabic("").isNotBlank())
        assertTrue(ErrorText.arabic(null).isNotBlank())
    }

    @Test
    fun `an unresolvable host is not blamed on the key`() {
        val text = ErrorText.arabic("Network error: Unable to resolve host \"api.example.com\"")
        assertTrue(text.contains("السيرفر") || text.contains("النت"))
    }

    @Test
    fun `a plain http refusal explains itself`() {
        assertEquals("السيرفر رفض اتصال غير مشفر. جرّب رابط https.", ErrorText.arabic("CLEARTEXT communication not permitted"))
    }

    @Test
    fun `a silent server reads as a timeout, not a bad key`() {
        assertEquals("السيرفر خد وقت طويل ومردش. جرّب تاني.", ErrorText.arabic("Request timed out"))
    }
}
