package dev.musaed.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The stated limit is the real limit.
 *
 * An app that says "still working" with no end is lying about the one thing the user cares about
 * when the phone is in his pocket. The limit is a constant the notification quotes, so the words
 * on screen and the behaviour have to be the same number.
 */
class TurnKeepAliveTest {

    @Test
    fun `the notification quotes the limit it enforces`() {
        assertEquals(15 * 60 * 1000L, TurnService.LIMIT_MS)
        assertTrue(
            "the text and the limit are the same fifteen minutes: ${TurnService.LIMIT_TEXT}",
            TurnService.LIMIT_TEXT.contains("15")
        )
    }

    @Test
    fun `the service is started and stopped by the same two actions`() {
        assertEquals("dev.musaed.app.TURN_START", TurnService.ACTION_START)
        assertEquals("dev.musaed.app.TURN_STOP", TurnService.ACTION_STOP)
        assertTrue("they are different actions", TurnService.ACTION_START != TurnService.ACTION_STOP)
    }
}
