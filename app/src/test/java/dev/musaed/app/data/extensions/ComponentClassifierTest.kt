package dev.musaed.app.data.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComponentClassifierTest {

    private fun files(vararg paths: String) = paths.map { TreeFile(it, 100) }

    @Test
    fun `a skill is a SKILL md`() {
        val detection = ComponentClassifier.classify(
            files("SKILL.md", "references/rules.md")
        )
        assertEquals(ComponentKind.SKILL, detection.kind)
        assertEquals(ComponentRuntime.PROMPT, detection.runtime)
        assertEquals("SKILL.md", detection.entryPath)
        assertTrue(detection.supported)
    }

    @Test
    fun `a skill inside a folder is classified from its folder`() {
        val detection = ComponentClassifier.classify(
            files("skills/bank/SKILL.md", "skills/bank/references/rules.md", "README.md"),
            "skills/bank"
        )
        assertEquals(ComponentKind.SKILL, detection.kind)
        assertEquals("skills/bank", detection.root)
        assertEquals("skills/bank/SKILL.md", detection.entryPath)
    }

    @Test
    fun `a manifest makes it a plugin until the manifest says otherwise`() {
        val detection = ComponentClassifier.classify(
            files("musaed.extension.json", "SKILL.md")
        )
        assertEquals(ComponentKind.PLUGIN, detection.kind)
        assertEquals("musaed.extension.json", detection.manifestPath)
    }

    @Test
    fun `an mcp descriptor is a connector`() {
        val detection = ComponentClassifier.classify(files("mcp.json", "README.md"))
        assertEquals(ComponentKind.CONNECTOR, detection.kind)
        assertEquals(ComponentRuntime.MCP, detection.runtime)
        assertTrue(detection.supported)
    }

    @Test
    fun `an openapi file is an http plugin`() {
        val detection = ComponentClassifier.classify(files("openapi.json"))
        assertEquals(ComponentKind.PLUGIN, detection.kind)
        assertEquals(ComponentRuntime.HTTP, detection.runtime)
    }

    @Test
    fun `a repository of code is refused, not imported`() {
        val detection = ComponentClassifier.classify(
            files("main.py", "requirements.txt", "README.md")
        )
        assertEquals(ComponentKind.CODE, detection.kind)
        assertTrue(!detection.supported)
        val refusal = detection.refusal
        assertNotNull(refusal)
        assertTrue(refusal!!.title.contains("كود"))
        assertTrue(refusal.alternative.contains("MCP"))
    }

    @Test
    fun `a skill that ships scripts is supported, and the scripts are recorded`() {
        val detection = ComponentClassifier.classify(
            files("SKILL.md", "scripts/run.py", "references/rules.md")
        )
        assertEquals(ComponentKind.SKILL, detection.kind)
        assertTrue("a skill with scripts is importable", detection.supported)
        assertTrue(detection.reason.contains("شيفرة"))
        assertTrue(detection.codeFiles.contains("scripts/run.py"))
    }

    @Test
    fun `build folders and node modules are not code evidence`() {
        val detection = ComponentClassifier.classify(
            files("SKILL.md", "node_modules/left-pad/index.js", "build/output.js")
        )
        assertTrue(detection.supported)
        assertTrue(detection.codeFiles.isEmpty())
    }

    @Test
    fun `markdown examples are not code`() {
        val detection = ComponentClassifier.classify(
            files("SKILL.md", "references/example.md", "templates/report.txt")
        )
        assertTrue(detection.supported)
    }

    @Test
    fun `an empty path is unknown and says so`() {
        val detection = ComponentClassifier.classify(files("README.md", "LICENSE"))
        assertEquals(ComponentKind.UNKNOWN, detection.kind)
        assertNotNull(detection.refusal)
    }

    @Test
    fun `discovery lists every component root`() {
        val found = ComponentClassifier.discover(
            files(
                "SKILL.md",
                "skills/bank/SKILL.md",
                "plugins/rates/musaed.extension.json",
                "README.md"
            )
        )
        val roots = found.map { it.root }
        assertTrue(roots.contains(""))
        assertTrue(roots.contains("skills/bank"))
        assertTrue(roots.contains("plugins/rates"))
    }

    @Test
    fun `a path outside the requested folder is not part of the component`() {
        val detection = ComponentClassifier.classify(
            files("skills/bank/SKILL.md", "skills/other/run.py"),
            "skills/bank"
        )
        assertTrue(detection.supported)
        assertTrue(detection.codeFiles.isEmpty())
    }

    @Test
    fun `a repository with nothing recognisable has no kind`() {
        val detection = ComponentClassifier.classify(files("notes.txt"))
        assertEquals(ComponentKind.UNKNOWN, detection.kind)
        assertTrue(detection.manifestPath.isEmpty())
    }
}
