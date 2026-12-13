package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The step list's rules, on their own: what a step is called, what a row says, and what the panel
 * settles to. No provider, no Android, so a mistake here is a plain unit test failure.
 */
class TurnStepsTest {

    @Test
    fun `the app's own tools are named by what they do`() {
        assertEquals("كتابة الملف · matched.csv", TurnSteps.label("musaed__write_file", """{"name":"matched.csv"}"""))
        assertEquals("قراءة ملف المهارة · SKILL.md", TurnSteps.label("musaed__read_skill_file", """{"path":"SKILL.md"}"""))
        assertEquals(
            "مطابقة الكشف مع دفتر الأستاذ · statement.pdf + gl.xlsx",
            TurnSteps.label(
                "musaed__reconcile_files",
                """{"bank_file":"statement.pdf","ledger_file":"gl.xlsx"}"""
            )
        )
    }

    @Test
    fun `the approval card says what will happen without the tool's wire name`() {
        // A tool the app knows is spoken about in words, with the files it will touch.
        assertEquals(
            "مطابقة الكشف مع دفتر الأستاذ · statement.pdf + gl.xlsx",
            TurnSteps.approval(
                "musaed",
                "reconcile_files",
                """{"bank_file":"statement.pdf","ledger_file":"gl.xlsx"}"""
            )
        )
        // A tool the app knows is spoken about by name, and write_file is one of them: it says what
        // it does rather than falling through to the generic sentence.
        assertEquals(
            "كتابة الملف",
            TurnSteps.approval("musaed", "write_file", """{"path":"notes.md"}""")
        )
        // Anything else says that it will work on the files in the card, and never prints the
        // tool's own name or the server it came from.
        val unknown = TurnSteps.approval("srv", "frobnicate", """{"path":"notes.md"}""")
        assertEquals("أداة هتشتغل على notes.md", unknown)
        val nameless = TurnSteps.approval("srv", "sync", "{}")
        assertEquals("أداة هتشتغل على الملفات اللي تحت", nameless)
        assertTrue(!nameless.contains("sync") && !nameless.contains("srv"))
    }

    @Test
    fun `a connector's tool is named as the tool it is`() {
        assertEquals("تشغيل search على srv", TurnSteps.label("srv__search", "{}"))
        assertEquals("search", TurnSteps.label("search", "{}"))
    }

    @Test
    fun `the plan call is not itself a step of the work`() {
        assertTrue(TurnSteps.isPlanCall("musaed__plan_steps"))
        assertTrue(TurnSteps.isPlanCall("plan_steps"))
        assertTrue(!TurnSteps.isPlanCall("musaed__write_file"))
    }

    @Test
    fun `a row closes with the first line of what the tool answered`() {
        val (opened, step) = TurnSteps.begin(emptyList(), "كتابة الملف", now = 1_000L)
        assertEquals(StepStatus.RUNNING, step.status)
        val closed = TurnSteps.finish(
            opened,
            step.id,
            ok = true,
            resultText = "\n\nwrote matched.csv (12 rows)\nand more\n",
            now = 2_500L
        )
        assertEquals(StepStatus.DONE, closed.single().status)
        assertEquals("wrote matched.csv (12 rows)", closed.single().detail)
        assertEquals(1_500L, closed.single().endedAt - closed.single().startedAt)
    }

    @Test
    fun `a long answer is cut to one short line, and a failure keeps its own row`() {
        val (opened, step) = TurnSteps.begin(emptyList(), "مطابقة", now = 0L)
        val long = "x".repeat(400)
        val closed = TurnSteps.finish(opened, step.id, ok = false, resultText = long, now = 10L)
        assertEquals(StepStatus.FAILED, closed.single().status)
        assertEquals(TurnSteps.DETAIL_CHARS, closed.single().detail.length)
        assertTrue(closed.single().detail.endsWith("…"))
    }

    @Test
    fun `the model's plan replaces the previous plan and keeps the tool rows`() {
        val (opened, step) = TurnSteps.begin(emptyList(), "كتابة الملف", now = 0L)
        val withPlan = TurnSteps.applyPlan(
            opened,
            listOf(
                TurnStep(title = "اقرا", status = StepStatus.DONE),
                TurnStep(title = "طابق", status = StepStatus.RUNNING)
            ),
            now = 5L
        )
        assertEquals(listOf("اقرا", "طابق"), withPlan.filter { it.source == StepSource.PLAN }.map { it.title })
        assertEquals(1, withPlan.count { it.source == StepSource.TOOL && it.id == step.id })

        val replaced = TurnSteps.applyPlan(withPlan, listOf(TurnStep(title = "اكتب", status = StepStatus.RUNNING)), now = 9L)
        assertEquals(listOf("اكتب"), replaced.filter { it.source == StepSource.PLAN }.map { it.title })
        assertEquals("the tool row is the record of what ran", 1, replaced.count { it.source == StepSource.TOOL })
    }

    @Test
    fun `the summary says how much ran, how long, and why it stopped`() {
        val progress = TurnProgress(
            steps = listOf(
                TurnStep(title = "اقرا", status = StepStatus.DONE),
                TurnStep(title = "طابق", status = StepStatus.FAILED)
            ),
            running = false,
            startedAt = 1_000L,
            endedAt = 73_000L,
            stoppedBy = "وقفت عند حد 40 جولة أدوات"
        )
        val summary = TurnSteps.summary(progress, now = 73_000L)
        assertEquals("2 خطوات · 1:12 · 1 فشل · وقفت عند حد 40 جولة أدوات", summary)
    }

    @Test
    fun `an empty plan is refused rather than emptying the panel`() {
        assertNull(PlanSteps.parse("""{"steps":[]}"""))
        assertNull(PlanSteps.parse("""{"steps":"not a list"}"""))
        assertNull(PlanSteps.parse("not json"))
    }

    @Test
    fun `a plan is read as the model wrote it, and an unknown status still shows`() {
        val items = PlanSteps.parse(
            """{"steps":[{"title":"اقرا الكشف","status":"done","detail":"600 صف"},""" +
                """{"title":"طابق","status":"running"},{"title":"تحقق","status":"weird"}]}"""
        )!!
        assertEquals(3, items.size)
        assertEquals(StepStatus.DONE, items[0].status)
        assertEquals("600 صف", items[0].detail)
        assertEquals(StepStatus.RUNNING, items[1].status)
        assertEquals("a status the app does not know is still a step, not a hole", StepStatus.RUNNING, items[2].status)
        assertTrue(PlanSteps.report(items).contains("3 step(s), 1 done"))
    }
}
