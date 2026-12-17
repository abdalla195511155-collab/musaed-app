package dev.musaed.app

import dev.musaed.app.data.SkillFiles
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillFilesTest {

    private fun root(): File {
        val dir = File.createTempFile("skills", "").let { f ->
            f.delete(); f.mkdirs(); f
        }
        File(dir, "arabic-style/references").mkdirs()
        File(dir, "arabic-style/references/words.md").writeText("كلمات بديلة")
        File(dir, "arabic-style/SKILL.md").writeText("body")
        return dir
    }

    @Test
    fun readsAFileInsideASkill() {
        val dir = root()
        assertEquals("كلمات بديلة", SkillFiles.read(dir, "arabic-style/references/words.md"))
    }

    @Test
    fun aFolderListsWhatTheSkillShips() {
        val dir = root()

        val listing = SkillFiles.list(dir, "arabic-style")

        assertNotNull("a folder is listed, not refused: $listing", listing)
        assertTrue(listing!!, listing.contains("arabic-style/SKILL.md"))
        assertTrue("a nested reference is in the listing too: $listing",
            listing.contains("arabic-style/references/words.md"))
    }

    @Test
    fun aFolderCannotBeUsedToWalkTheFilesystem() {
        val dir = root()
        assertNull(SkillFiles.list(dir, ".."))
        assertNull(SkillFiles.list(dir, "arabic-style/../.."))
    }

    @Test
    fun leadingSlashIsAccepted() {
        val dir = root()
        assertNotNull(SkillFiles.resolve(dir, "/arabic-style/SKILL.md"))
    }

    @Test
    fun refusesToEscapeTheSkillsFolder() {
        val dir = root()
        assertNull(SkillFiles.resolve(dir, "../../etc/passwd"))
        assertNull(SkillFiles.resolve(dir, "arabic-style/../../../etc/passwd"))
        assertNull(SkillFiles.read(dir, "../secret.txt"))
    }

    @Test
    fun missingFileIsNull() {
        val dir = root()
        assertNull(SkillFiles.read(dir, "arabic-style/references/missing.md"))
        assertNull(SkillFiles.read(dir, ""))
    }

    @Test
    fun longFilesAreCut() {
        val dir = root()
        val text = SkillFiles.read(dir, "arabic-style/references/words.md", maxChars = 4)!!
        assertTrue("the file's own text comes first", text.startsWith("كلمات".take(4)))
        assertTrue(
            "and the cut is said out loud, so a part is never read as the whole: $text",
            text.contains("The file is longer than one read")
        )
    }

    @Test
    fun theToolIsNamedSoItCannotClashWithAConnector() {
        assertEquals("musaed__read_skill_file", SkillFiles.qualifiedName())
        assertTrue(SkillFiles.declaration.readOnly)
    }
}
