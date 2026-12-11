package dev.musaed.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Create a project, open it, edit its instructions, start a chat in it, delete it. */
class ProjectsTest : AppUiTest() {

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
    }

    @Test
    fun createEditAndDeleteAProject() {
        drawer("المشاريع")
        waitForText("مشروع جديد")

        tapDesc("مشروع جديد")
        waitForText("اسم المشروع")
        typeIntoDialogField(0, "مشروع الكتاب")
        tapExact("إنشاء")

        waitForText("مشروع الكتاب")
        assertEquals(1, Graph.projects.projects.value.size)

        tap("مشروع الكتاب")
        waitForText("تعليمات المشروع")
        typeIntoField(0, "كل الردود بالعربي")
        tapExact("حفظ")
        assertEquals("كل الردود بالعربي", Graph.projects.projects.value.first().instructions)

        tap("محادثة جديدة في المشروع")
        waitForText("إيه اللي في دماغك")

        drawer("المشاريع")
        waitForText("مشروع الكتاب")
        tapDesc("حذف")
        waitForText("تحذف المشروع؟")
        tapExact("احذف")
        assertTrue(Graph.projects.projects.value.isEmpty())
    }
}
