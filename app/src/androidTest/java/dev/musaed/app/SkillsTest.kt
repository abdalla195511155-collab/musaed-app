package dev.musaed.app

import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The skills list, its switches, importing a SKILL.md and deleting one. */
class SkillsTest : AppUiTest() {

    override val startRoute: String get() = "skills"

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
    }

    @Test
    fun toggleImportAndDeleteASkill() {
        waitForDesc("ضيف مهارة")

        val builtIn = Graph.skills.all().first()
        assertTrue(Graph.skills.isEnabled(builtIn))
        compose.onAllNodes(isToggleable())[0].performClick()
        compose.waitForIdle()
        assertFalse(Graph.skills.isEnabled(builtIn))

        tapDesc("ضيف مهارة")
        waitForText("اسم الفولدر")
        typeIntoDialogField(0, "test-skill")
        typeIntoDialogField(1, "---\nname: مهارة تجريبية\ndescription: للاختبار\n---\n\nاتبع الخطوات.")
        tapExact("حفظ")

        val imported = Graph.skills.all().firstOrNull { !it.builtIn }
        assertTrue("the imported skill should exist", imported != null)

        tap("مهارة تجريبية")
        waitForText("اتبع الخطوات")
        tapExact("حذف")
        assertTrue(Graph.skills.all().none { !it.builtIn })
    }
}
