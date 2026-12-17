package dev.musaed.app.data.python

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The build's package list and the words the model reads must be the same set.
 *
 * The list of what ships lives in app/build.gradle.kts, because that is what pip installs and the
 * only place a package can actually be added or removed. The one-line purpose for each name lives
 * in [PythonLibraries], because that is model-facing text. Two sources, one set: these two tests
 * are the join, so a package cannot ship undescribed and a description cannot outlive its package.
 */
class PythonLibrariesTest {

    private fun buildScript(): File {
        val candidates = listOf(File("build.gradle.kts"), File("app/build.gradle.kts"))
        return candidates.firstOrNull { it.isFile }
            ?: error("no build script found from ${File(".").absolutePath}")
    }

    /** Every package name in the build's `pythonLibraries` list, without its version. */
    private fun declaredPackages(): List<String> {
        val text = buildScript().readText()
        val start = text.indexOf("val pythonLibraries = listOf(")
        assertTrue("the build script no longer declares pythonLibraries", start >= 0)
        val block = text.substring(start).substringAfter('(').substringBefore(')')
        return Regex("\"([^\"]+)\"").findAll(block)
            .map { it.groupValues[1].substringBefore("==") }
            .toList()
    }

    @Test
    fun `every package the build installs has a line the model can read`() {
        val declared = declaredPackages()
        assertTrue("the package list came back empty, so this test proves nothing", declared.size >= 10)
        val missing = declared.filter { PythonLibraries.purpose(it) == null }
        assertTrue("these ship but are not described to the model: $missing", missing.isEmpty())
    }

    @Test
    fun `nothing is described that the build does not install`() {
        // pypdfium2 is installed by a separate line because it is phone-only, so it is allowed to
        // be described without being in the main list.
        val installed = declaredPackages().toSet() + "pypdfium2"
        val stale = PythonLibraries.purposes.keys.filterNot { it in installed }
        assertTrue("these are described but no longer ship: $stale", stale.isEmpty())
    }

    @Test
    fun `the manifest reads as lines a model can use`() {
        val text = PythonLibraries.render(
            listOf("openpyxl" to "3.1.5", "pypdfium2" to "")
        )
        assertTrue("the manifest must name the import and its version", text.contains("- openpyxl 3.1.5: "))
        assertTrue("a package without a version still gets a line", text.contains("- pypdfium2: "))
        assertTrue("the manifest must say there is no pip", text.contains("no pip"))
        assertTrue("an empty list renders nothing rather than a header", PythonLibraries.render(emptyList()).isEmpty())
    }
}
