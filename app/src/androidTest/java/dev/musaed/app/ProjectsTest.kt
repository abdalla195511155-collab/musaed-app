package dev.musaed.app

import android.util.Log
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Create a project, open it, edit its instructions, start a chat in it, delete it. */
class ProjectsTest : AppUiTest() {

    override val startRoute: String get() = "projects"

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
    }

    /** Names the step in logcat, so a hang says where instead of only saying it timed out. */
    private fun step(name: String) = Log.i("MusaedUi", "step: $name")

    @Test
    fun createEditAndDeleteAProject() {
        step("the empty list")
        waitForText("مفيش مشاريع لسه")

        step("open the create dialog")
        tapDesc("مشروع جديد")
        waitForText("اسم المشروع")
        step("name it")
        typeIntoDialogField(0, "مشروع الكتاب")
        tapExact("إنشاء")

        step("it is in the list")
        waitForText("مشروع الكتاب")
        assertEquals(1, Graph.projects.projects.value.size)

        step("open it")
        tap("مشروع الكتاب")
        waitForText("تعليمات المشروع")
        step("write its instructions")
        typeIntoField(0, "كل الردود بالعربي")
        tapExact("حفظ")
        assertEquals("كل الردود بالعربي", Graph.projects.projects.value.first().instructions)

        step("start a chat in it")
        tap("محادثة جديدة في المشروع")
        waitForText("إيه اللي في دماغك")

        step("back to the list")
        // "محادثة جديدة في المشروع" pops the whole stack back to the chat, so the project list is
        // no longer underneath and a system back would finish the app instead of returning to it.
        // Go back to the list the way a person does.
        drawer("المشاريع")
        // The chat screen carries the project's name on a chip, so waiting for the name alone can
        // pass while the app is still on the chat; the delete icon then matched something else and
        // no dialog ever appeared. Wait for the chat to be gone first.
        waitGone("إيه اللي في دماغك")
        waitForText("مشروع الكتاب")
        step("delete it")
        // The row's delete icon is exactly "حذف", and a substring match also matches "احذف" and
        // any longer label containing it, so the tap could land on something that leaves the
        // screen - the run ended on the chat with no dialog. Ask for the exact description.
        tapDescExact("حذف")
        waitForText("تحذف المشروع؟")
        tapExact("احذف")
        assertTrue(Graph.projects.projects.value.isEmpty())
    }
}
