package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SkillFolderTest {

    @Test
    fun `folder is taken from the asset path, whichever shape it arrives in`() {
        // How a normal build reports it, and how some builds report a flat listing.
        assertEquals("arabic-style", skillFolderFor("skills/arabic-style/SKILL.md"))
        assertEquals("arabic-style", skillFolderFor("skills/arabic-style/SKILL.md/SKILL.md"))
        assertEquals("code-review", skillFolderFor("skills/code-review/SKILL.md"))
    }
}
