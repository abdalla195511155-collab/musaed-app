package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a step's card shows at its far side. The rule is the same one the panel relies on: only what
 * the app measured, never the tool's name, its arguments or a line of its answer.
 */
class TurnStepValueTest {

    private fun step(
        status: StepStatus = StepStatus.DONE,
        startedAt: Long = 1_000L,
        endedAt: Long = 3_200L
    ) = TurnStep(title = "مطابقة الكشف مع دفتر الأستاذ", status = status, startedAt = startedAt, endedAt = endedAt)

    @Test
    fun aFinishedStepShowsHowLongItTook() {
        assertEquals("2.2 ث", TurnSteps.valueOf(step()))
    }

    @Test
    fun aStepPastAMinuteShowsMinutesAndSeconds() {
        assertEquals("1:12", TurnSteps.valueOf(step(startedAt = 0L + 1_000L, endedAt = 1_000L + 72_000L)))
    }

    @Test
    fun aStepThatNeverRanShowsNothingRatherThanZero() {
        assertEquals("", TurnSteps.valueOf(step(startedAt = 0L, endedAt = 0L)))
        assertEquals("", TurnSteps.duration(0L, 0L))
        assertEquals("", TurnSteps.duration(5_000L, 5_000L))
    }

    @Test
    fun aFailedStepWithNoTimeSaysItFailed() {
        assertEquals("فشلت", TurnSteps.valueOf(step(status = StepStatus.FAILED, startedAt = 0L, endedAt = 0L)))
    }

    @Test
    fun aFailedStepThatRanShowsItsTimeAndTheRowStaysRed() {
        assertEquals("2.2 ث", TurnSteps.valueOf(step(status = StepStatus.FAILED)))
    }

    @Test
    fun theGroupTakesItsSpanFromTheFirstStartToTheLastEnd() {
        val steps = listOf(
            step(startedAt = 1_000L, endedAt = 2_200L),
            step(startedAt = 2_200L, endedAt = 2_800L),
            step(startedAt = 2_800L, endedAt = 4_000L)
        )
        assertEquals("3.0 ث", TurnSteps.spanOf(steps))
    }

    @Test
    fun aGroupWithNoTimesSaysNothing() {
        assertEquals("", TurnSteps.spanOf(listOf(step(startedAt = 0L, endedAt = 0L))))
    }

    /**
     * The rule, tested against the text that actually leaked: a reconcile receipt's own first line.
     * The step keeps that line, and the row still cannot show it.
     */
    @Test
    fun aRowCannotShowTheToolsOwnText() {
        val receipt = "reconcile_files: statement \"sep.pdf\" against ledger \"gl.xlsx\", window ±3 day(s)\n" +
            "statement: 600 rows rebuilt\nledger: 314 posting(s)\nIt holds the four sheets already"
        val (opened, step) = TurnSteps.begin(
            emptyList(),
            "مطابقة الكشف مع دفتر الأستاذ · sep.pdf + gl.xlsx",
            1_000L
        )
        val closed = TurnSteps.finish(opened, step.id, ok = true, resultText = receipt, now = 3_200L)
        val (title, value) = TurnSteps.rowLines(closed.first())
        val drawn = title + "\n" + value

        // The raw line really is in the step - that is where it came from.
        assertTrue(closed.first().detail.contains("reconcile_files"))
        // None of it reaches the row.
        listOf(
            "musaed__reconcile_files",
            "reconcile_files:",
            "statement: 600 rows rebuilt",
            "ledger: 314 posting(s)",
            "It holds the four sheets already",
            "window"
        ).forEach { leak -> assertFalse("the row printed $leak", drawn.contains(leak)) }
        assertEquals("2.2 ث", value)
    }
}
