package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The guard that notices a failing call coming back.
 *
 * The numbers in these tests are the ones from the measured turn: the same script written twelve,
 * seven and four times, each failure handed to the model as one more result, until the round cap
 * ended the turn. Nothing here decides what the model should have done; it decides when the app
 * stops being silent about a repeat.
 */
class RepeatGuardTest {

    private val script = """{"code":"import pandas\nprint('x')"}"""

    @Test
    fun `one failure is just a failure`() {
        val guard = RepeatGuard()

        assertEquals(
            RepeatGuard.Decision.CarryOn,
            guard.record("run_python", script, failed = true)
        )
    }

    @Test
    fun `the second identical failure is said out loud`() {
        val guard = RepeatGuard()
        guard.record("run_python", script, failed = true)

        val second = guard.record("run_python", script, failed = true)

        assertEquals(RepeatGuard.Decision.Warn(2), second)
    }

    @Test
    fun `the third identical failure ends the tool work`() {
        val guard = RepeatGuard()
        guard.record("run_python", script, failed = true)
        guard.record("run_python", script, failed = true)

        assertEquals(RepeatGuard.Decision.Stop(3), guard.record("run_python", script, failed = true))
    }

    @Test
    fun `a call that worked clears its own record`() {
        val guard = RepeatGuard()
        guard.record("run_python", script, failed = true)
        guard.record("run_python", script, failed = false)

        assertEquals(
            "after a success the same call failing again starts at one",
            RepeatGuard.Decision.CarryOn,
            guard.record("run_python", script, failed = true)
        )
    }

    @Test
    fun `a script that differs by whitespace is the same script`() {
        val guard = RepeatGuard()
        guard.record("run_python", """{"code":"import pandas\nprint('x')"}""", failed = true)

        val same = guard.record("run_python", """{"code":"import  pandas print('x')"}""", failed = true)

        assertEquals(RepeatGuard.Decision.Warn(2), same)
    }

    @Test
    fun `a different argument is a different attempt`() {
        val guard = RepeatGuard()
        guard.record("run_python", """{"code":"open('a.xlsx')"}""", failed = true)

        assertEquals(
            "a model that changed the path is doing what was asked",
            RepeatGuard.Decision.CarryOn,
            guard.record("run_python", """{"code":"open('b.xlsx')"}""", failed = true)
        )
    }

    @Test
    fun `another tool failing the same way is not the same call`() {
        val guard = RepeatGuard()
        guard.record("run_python", script, failed = true)

        assertEquals(
            RepeatGuard.Decision.CarryOn,
            guard.record("read_rows", script, failed = true)
        )
        assertNotEquals(
            RepeatGuard.fingerprint("run_python", script),
            RepeatGuard.fingerprint("read_rows", script)
        )
    }

    @Test
    fun `the note tells the model what to change, not only that it failed`() {
        assertTrue(RepeatGuard.NOTE.contains("musaed.path"))
        assertTrue(RepeatGuard.NOTE.contains("header"))
    }
}
