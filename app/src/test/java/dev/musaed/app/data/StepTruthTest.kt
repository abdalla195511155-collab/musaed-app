package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a step is allowed to say once the turn is over.
 *
 * The failure this pins down is the one the owner actually saw: a turn that died mid-call, and a
 * panel that drew its unfinished rows as finished. Three states are not enough for that - a step
 * that ran and found nothing, and a step that never came back, are neither done nor failed - and
 * the state has to survive being written into the transcript, or a reopened chat tells a different
 * story from the one the person watched.
 */
class StepTruthTest {

    private val now = 1_000L

    @Test
    fun `a step the turn ended on is neither done nor failed`() {
        val steps = listOf(
            TurnStep(title = "اقرا الملف", status = StepStatus.RUNNING, startedAt = 10L),
            TurnStep(title = "طابق الصفوف", status = StepStatus.DONE, startedAt = 10L, endedAt = 20L)
        )

        val settled = TurnSteps.abandon(steps)

        assertEquals(StepStatus.UNREPORTED, settled[0].status)
        assertEquals("nothing measured its end, so it has no end time", 0L, settled[0].endedAt)
        assertEquals("a step that did report keeps its state", StepStatus.DONE, settled[1].status)
    }

    @Test
    fun `a call that found nothing is its own state, not a tick`() {
        val open = TurnSteps.begin(emptyList(), "ابحث في الكشف", now).first
        val id = open.single().id

        val closed = TurnSteps.finish(
            open,
            id,
            ok = true,
            resultText = "No row matched, so there is nothing to show.",
            now = now + 5,
            failure = McpFailureKind.EMPTY
        )

        assertEquals(StepStatus.EMPTY, closed.single().status)
        assertEquals("لا نتائج", TurnSteps.valueOf(closed.single()))
    }

    @Test
    fun `a failure keeps its reason and the kind it was`() {
        val open = TurnSteps.begin(emptyList(), "اقرا الملف", now).first
        val id = open.single().id

        val closed = TurnSteps.finish(
            open,
            id,
            ok = false,
            resultText = "The file could not be read, and nothing was changed.",
            now = now + 5,
            failure = McpFailureKind.INTERNAL
        )

        assertEquals(StepStatus.FAILED, closed.single().status)
        assertEquals(McpFailureKind.INTERNAL, closed.single().failure)
        assertEquals("the reason is kept for the row that opens", "The file could not be read, and nothing was changed.", closed.single().detail)
    }

    @Test
    fun `a step that never came back says so in words, and a plan step says it differently`() {
        val tool = TurnStep(title = "اقرا الملف", status = StepStatus.UNREPORTED, source = StepSource.TOOL)
        val plan = TurnStep(title = "راجع الأرقام", status = StepStatus.UNREPORTED, source = StepSource.PLAN)

        assertEquals("بلا رد", TurnSteps.valueOf(tool))
        assertEquals("لم تتأكد", TurnSteps.valueOf(plan))
    }

    @Test
    fun `a call that names its nothing draws as nothing, whatever it says about erroring`() {
        val open = TurnSteps.begin(emptyList(), "اكتب الملف", now).first
        val id = open.single().id

        // isError true, because the model has to change the filter. The row is drawn from the
        // kind, and the kind says nothing matched.
        val closed = TurnSteps.finish(
            open,
            id,
            ok = false,
            resultText = "Nothing was written: no row of statement.csv matched `account = 999999`.",
            now = now + 5,
            failure = McpFailureKind.EMPTY
        )

        assertEquals(StepStatus.EMPTY, closed.single().status)
        assertEquals("لا نتائج", TurnSteps.valueOf(closed.single()))
        assertEquals(McpFailureKind.EMPTY, closed.single().failure)
        // And it is stored as EMPTY, so a reopened chat draws the same thing and not red.
        assertEquals("EMPTY", TurnSteps.settle(closed).single().status)
    }

    @Test
    fun `the settled line counts the three outcomes apart`() {
        val progress = TurnProgress(
            steps = listOf(
                TurnStep(title = "a", status = StepStatus.DONE),
                TurnStep(title = "b", status = StepStatus.FAILED),
                TurnStep(title = "c", status = StepStatus.EMPTY),
                TurnStep(title = "d", status = StepStatus.UNREPORTED)
            ),
            running = false,
            startedAt = 1L,
            endedAt = 61_000L
        )

        val line = TurnSteps.summary(progress, 61_000L)

        assertTrue(line, line.contains("1 فشل"))
        assertTrue(line, line.contains("1 بلا نتائج"))
        assertTrue(line, line.contains("1 بلا رد"))
        assertEquals(1, progress.failed)
        assertEquals(1, progress.empty)
        assertEquals(1, progress.unreported)
    }

    @Test
    fun `the third state is written into the transcript and read back unchanged`() {
        val steps = listOf(
            TurnStep(title = "اقرا", status = StepStatus.UNREPORTED, callId = "call-1"),
            TurnStep(title = "اكتب", status = StepStatus.EMPTY, callId = "call-2"),
            TurnStep(title = "طابق", status = StepStatus.FAILED, callId = "call-3", failure = McpFailureKind.SAVE_FAILED)
        )

        val stored = TurnSteps.settle(steps)

        // The name is what travels, so a transcript read by a later build decodes rather than throws.
        assertEquals("UNREPORTED", stored[0].status)
        assertEquals("EMPTY", stored[1].status)
        assertEquals("FAILED", stored[2].status)
        assertEquals("call-2", stored[1].callId)
        assertNotEquals("a step that never came back is not stored as done", StepStatus.DONE.name, stored[0].status)
        // And the live state is the same state, not a second opinion about it.
        assertEquals(StepStatus.UNREPORTED, StepStatus.valueOf(stored[0].status))
        assertEquals(StepStatus.EMPTY, StepStatus.valueOf(stored[1].status))
    }
}
