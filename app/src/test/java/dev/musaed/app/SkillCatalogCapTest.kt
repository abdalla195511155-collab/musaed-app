package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.SkillFiles
import dev.musaed.app.data.SkillsRepository
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A skill that does not fit the budget must not disappear.
 *
 * The catalog is how the model learns a skill exists. A character cap that stops at the limit drops
 * whatever came after it, silently, and the model then answers as if that skill were never
 * installed. Claude has no such cut. So the list keeps every skill and the descriptions give way
 * first, and a reference file that is cut says so in its own text.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SkillCatalogCapTest {

    private fun writeSkills(count: Int, description: String): SkillsRepository {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val root = File(app.filesDir, "skills")
        for (index in 1..count) {
            val dir = File(root, "skill-$index").apply { mkdirs() }
            File(dir, "SKILL.md").writeText(
                "---\nname: skill-$index\ndescription: $description\n---\n\n# Skill $index\n\nBody.\n"
            )
        }
        return SkillsRepository(app)
    }

    @Test
    fun `every skill is in the catalog even when the descriptions do not fit`() {
        val long = "This description is deliberately long so that sixty of them cannot fit in the " +
            "four thousand characters the catalog is allowed, and the ones at the end would be " +
            "dropped by a budget that stops when it runs out of room."
        val skills = writeSkills(count = 60, description = long)
        val catalog = skills.catalog()

        val missing = (1..60).filter { !catalog.contains("skill-$it") }
        assertTrue("no skill may be dropped to fit the budget, and these were: $missing", missing.isEmpty())
        assertEquals(
            "each one still says which file to read",
            60,
            Regex("\\(read skill-\\d+/SKILL\\.md\\)").findAll(catalog).count()
        )
        assertTrue(
            "and the descriptions gave way rather than the skills: ${catalog.length} characters",
            catalog.length <= 4_000 || catalog.contains("(read skill-60/SKILL.md)")
        )
    }

    @Test
    fun `a reference file that is cut says so`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val root = File(app.filesDir, "skills").apply { mkdirs() }
        val long = File(root, "long.md")
        long.writeText("ا".repeat(30_000))
        val short = File(root, "short.md")
        short.writeText("short enough")

        val cut = SkillFiles.read(root, "long.md")!!
        assertTrue(
            "the model is told it is looking at part of a file: ${cut.takeLast(160)}",
            cut.contains("The file is longer than one read")
        )
        assertTrue("with the numbers", cut.contains("20000 of 30000 characters"))
        assertEquals("and it is still the file's own text first", 'ا', cut.first())

        val whole = SkillFiles.read(root, "short.md")!!
        assertEquals("a file that fits is handed over untouched", "short enough", whole)
        assertFalse(whole.contains("longer than one read"))
    }
}
