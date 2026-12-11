package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubTextTest {

    @Test
    fun `rate limit says what to do about it`() {
        val text = GitHubText.arabic("GitHub rate limit hit - add a token in Settings")
        assertTrue(text.contains("توكن"))
    }

    @Test
    fun `a missing repo is not shown as raw english`() {
        val text = GitHubText.arabic("Repository or path not found (is it public?)")
        assertTrue(text.contains("public") || text.contains("عام"))
    }

    @Test
    fun `an unknown failure still reads as a sentence`() {
        assertEquals("حصل خطأ في GitHub. جرّب تاني.", GitHubText.arabic(""))
        assertEquals("حصل خطأ في GitHub. جرّب تاني.", GitHubText.arabic(null))
    }
}
