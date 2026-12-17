package dev.musaed.app

import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.data.composer.SkillPick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app chooses the skill from the request, and the user can always overrule it.
 *
 * The model reads a skill's SKILL.md to follow it, and that read is the choice. What this decides is
 * who wins when the two disagree: a skill the user picked is his instruction and is never replaced,
 * and a skill the app chose is replaced the moment he picks another - which is what makes a wrong
 * pick correctable without starting the turn over.
 */
class SkillPickTest {

    private fun skill(name: String, auto: Boolean = false) =
        SelectedSkill(id = "plugin:finance:skills/$name/SKILL.md", name = name,
            componentName = "finance", auto = auto)

    @Test
    fun `with nothing chosen, the skill the model read is the one in play`() {
        val taken = SkillPick.fromModel(null, skill("journal-entry-prep"))

        assertEquals("journal-entry-prep", taken?.name)
        assertTrue("and it is marked as the app's choice", taken?.auto == true)
    }

    @Test
    fun `a skill the user picked is never replaced`() {
        val users = skill("reconciliation", auto = false)

        assertNull("his pick stands", SkillPick.fromModel(users, skill("journal-entry-prep")))
    }

    @Test
    fun `the app's own earlier choice is replaced by the next one it makes`() {
        val taken = SkillPick.fromModel(skill("audit-support", auto = true), skill("journal-entry-prep"))

        assertEquals("journal-entry-prep", taken?.name)
        assertTrue(taken?.auto == true)
    }
}
