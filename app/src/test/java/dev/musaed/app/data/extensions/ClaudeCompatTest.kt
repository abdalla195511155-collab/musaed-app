package dev.musaed.app.data.extensions

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Claude's own skills and plugins, installed as they are.
 *
 * The fixtures are the real files, copied byte for byte from the public repositories and not
 * edited: `skills/pdf` and `skills/academy-guide` from github.com/anthropics/skills (Apache 2.0,
 * their LICENSE.txt is next to them) and the `finance` plugin from
 * github.com/anthropics/knowledge-work-plugins. They are the reason the caps and the refusals
 * changed: a real skill ships scripts, and a real description is often a YAML block scalar.
 */
class ClaudeCompatTest {

    private fun dir(name: String): File {
        val candidates = listOf(
            File("src/test/resources/fixtures/claude/$name"),
            File("app/src/test/resources/fixtures/claude/$name")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("fixture folder not found: $name (looked in ${candidates.map { it.path }})")
    }

    /** The tree GitHub would return for a folder, taken from the fixture on disk. */
    private fun treeOf(root: File, prefix: String = ""): List<TreeFile> =
        root.walkTopDown()
            .filter { it.isFile }
            .map { file ->
                val relative = file.relativeTo(root).path.replace(File.separatorChar, '/')
                TreeFile(
                    path = if (prefix.isEmpty()) relative else "$prefix/$relative",
                    bytes = file.length(),
                    sha = "fixture"
                )
            }
            .sortedBy { it.path }
            .toList()

    @Test
    fun `the real pdf skill's front matter reads its name and its whole description`() {
        val meta = FrontMatter.parse(File(dir("pdf"), "SKILL.md").readText())
        assertEquals("pdf", meta["name"])
        val description = meta["description"].orEmpty()
        assertTrue(
            "the description is the skill's own sentence: $description",
            description.startsWith("Use this skill whenever the user wants to do anything with PDF files")
        )
        assertTrue("and it is the whole paragraph, not its first line", description.length > 400)
        assertTrue(meta["license"].orEmpty().startsWith("Complete terms"))
    }

    @Test
    fun `a folded description comes out as one sentence, not an angle bracket`() {
        val description = FrontMatter.parse(File(dir("academy-guide"), "SKILL.md").readText())
            .get("description").orEmpty()
        assertNotEquals(">", description)
        assertTrue(description.startsWith("Stop and check this skill"))
        assertTrue("folded lines are joined into a sentence: $description", description.length > 400)
        assertFalse("a folded scalar has no line breaks: $description", description.contains("\n"))
    }

    @Test
    fun `the real pdf skill is scanned with its scripts instead of being cut down to text`() {
        val root = dir("pdf")
        val files = treeOf(root, "skills/pdf")

        val scan = ClaudePluginReader.scan(files, "skills/pdf", ClaudePlugin(name = "pdf"), emptyList())

        assertEquals(1, scan.skills.size)
        val skill = scan.skills.single()
        assertEquals("skills/pdf", skill.folder)
        assertEquals("all eight scripts are seen", 8, scan.codeFiles.size)
        assertEquals("the whole folder fits the budget", 12, scan.files.size)
        assertTrue(
            "a script belongs to the skill it sits in",
            skill.resources.any { it.endsWith("scripts/extract_form_field_info.py") }
        )
        assertTrue(
            "so does its reference file",
            skill.resources.any { it.endsWith("FORMS.md") }
        )
    }

    @Test
    fun `the real finance bundle scans as eight skills with their own descriptions`() {
        val root = dir("finance")
        val files = treeOf(root)
        val plugin = ClaudePluginReader.parsePlugin(
            File(root, ".claude-plugin/plugin.json").readText()
        )!!
        val connectors = ClaudePluginReader.parseMcpServers(File(root, ".mcp.json").readText())

        val scan = ClaudePluginReader.scan(files, "", plugin, connectors)
        assertEquals("finance", plugin.name)
        assertEquals(8, scan.skills.size)
        assertTrue("no code in this bundle", scan.codeFiles.isEmpty())

        val refined = ClaudePluginReader.refineSkills(
            scan.skills,
            scan.files.associate { it.path to File(root, it.path).readText() }
        )
        val reconciliation = refined.first { it.name == "reconciliation" }
        assertTrue(
            "the skill's description is what the model chooses by: ${reconciliation.description}",
            reconciliation.description.startsWith("Reconcile accounts")
        )
        assertTrue(
            "the MCP servers the bundle declares are read",
            connectors.any { it.name == "slack" && it.configured }
        )
    }

    @Test
    fun `a marketplace-sized bundle is no longer cut at sixty files`() {
        // small-business in Anthropic's marketplace is 44 skills across 214 files.
        val files = (1..250).map { TreeFile("skills/s$it/SKILL.md", 100, "sha") } +
            (1..50).map { TreeFile("skills/s1/references/r$it.md", 100, "sha") }

        val scan = ClaudePluginReader.scan(files, "", ClaudePlugin(name = "big"), emptyList())

        assertEquals(250, scan.skills.size)
        assertEquals(0, scan.skippedForSize)
    }

    @Test
    fun `files that belong to the bundle, not to one skill, are installed too`() {
        // Anthropic's small-business bundle keeps `shared/` at the plugin root and its skills
        // point into it; before this, those files were never written and the skills broke.
        val files = listOf(
            TreeFile("skills/a/SKILL.md", 100, "s"),
            TreeFile("shared/voice-profile.md", 100, "s"),
            TreeFile(".gitignore", 10, "s")
        )

        val scan = ClaudePluginReader.scan(files, "", ClaudePlugin(name = "p"), emptyList())

        assertTrue(scan.files.any { it.path == "shared/voice-profile.md" })
        assertFalse("a dotfile is not content", scan.files.any { it.path == ".gitignore" })
    }

    /** A real bundle on disk, read the way the installer reads it. */
    private fun bundle(name: String): Triple<File, ClaudePlugin, PluginScan> {
        val root = dir(name)
        val plugin = ClaudePluginReader.parsePlugin(
            File(root, ".claude-plugin/plugin.json").readText()
        )!!
        val connectors = File(root, ".mcp.json").takeIf { it.isFile }
            ?.let { ClaudePluginReader.parseMcpServers(it.readText()) }
            .orEmpty()
        val scan = ClaudePluginReader.scan(treeOf(root), "", plugin, connectors)
        return Triple(root, plugin, scan)
    }

    private fun refined(name: String): List<PluginSkill> {
        val (root, _, scan) = bundle(name)
        return ClaudePluginReader.refineSkills(
            scan.skills,
            scan.files.associate { it.path to File(root, it.path).readText() }
        )
    }

    @Test
    fun `the real data bundle installs as ten skills with every file`() {
        val (_, plugin, scan) = bundle("data")

        assertEquals("data", plugin.name)
        assertEquals(10, scan.skills.size)
        assertEquals("every file in the bundle is installed", 20, scan.files.size)
        assertEquals("one script, and it is Python", 1, scan.codeFiles.size)
        assertTrue(scan.codeFiles.single().endsWith("package_data_skill.py"))
    }

    @Test
    fun `every skill in finance and data is callable by its own name with a real description`() {
        val expected = mapOf(
            "finance" to setOf(
                "audit-support", "close-management", "financial-statements", "journal-entry",
                "journal-entry-prep", "reconciliation", "sox-testing", "variance-analysis"
            ),
            "data" to setOf(
                "analyze", "build-dashboard", "create-viz", "data-context-extractor",
                "data-visualization", "explore-data", "sql-queries", "statistical-analysis",
                "validate-data", "write-query"
            )
        )

        for ((bundleName, skills) in expected) {
            val refined = refined(bundleName)
            assertEquals(
                "the skills of $bundleName are the ones it ships",
                skills,
                refined.map { it.name }.toSet()
            )
            for (skill in refined) {
                assertTrue(
                    "$bundleName/${skill.name} has a description the model can choose by: " +
                        skill.description,
                    skill.description.length > 60
                )
                assertFalse(
                    "$bundleName/${skill.name} still parses as a block scalar",
                    skill.description.trim() in setOf(">", ">-", "|", "|-")
                )
            }
        }
    }

    @Test
    fun `the analysis skills keep their own names and descriptions`() {
        val finance = refined("finance").associateBy { it.name }
        val data = refined("data").associateBy { it.name }

        assertTrue(
            finance.getValue("variance-analysis").description
                .startsWith("Decompose financial variances into drivers")
        )
        assertTrue(
            data.getValue("analyze").description.startsWith("Answer data questions")
        )
        assertTrue(
            data.getValue("statistical-analysis").description
                .startsWith("Apply statistical methods")
        )
    }

    @Test
    fun `the one script in these bundles imports only what the phone already has`() {
        // The app ships CPython 3.12 with openpyxl, pdfplumber, pandas, numpy, Pillow and
        // cryptography. This script needs none of them: it is standard library only, so it runs.
        val script = File(
            dir("data"),
            "skills/data-context-extractor/scripts/package_data_skill.py"
        ).readText()

        val imports = Regex("""(?m)^\s*(?:import|from)\s+([A-Za-z_][A-Za-z0-9_.]*)""")
            .findAll(script)
            .map { it.groupValues[1].substringBefore('.') }
            .toSet()

        assertEquals(setOf("sys", "zipfile", "pathlib"), imports)
    }

    @Test
    fun `every skill in these bundles is callable by name and resolves to its own body`() {
        for (name in listOf("finance", "data")) {
            val (root, _, _) = bundle(name)
            val skills = refined(name)
            val record = InstallRecord(
                id = "fixture/$name",
                name = name,
                type = "plugin",
                runtime = "prompt",
                source = "anthropics/knowledge-work-plugins",
                commit = "fixture",
                skills = skills
            )
            val catalog = ExtensionSkills(
                records = { listOf(record) },
                readFile = { _, path -> File(root, path).readText() }
            )

            // The app's own budget, not a generous one: every skill has to appear at 8,000.
            val listed = catalog.catalog()
            assertEquals("every skill of $name is in the catalog", skills.size, catalog.names().size)
            for (skill in skills) {
                assertTrue(
                    "$name/${skill.name} is listed with its own description: $listed",
                    listed.contains("- ${skill.name}: ${skill.description.take(40)}")
                )
                val body = catalog.resolve(skill.name)
                assertTrue(
                    "$name/${skill.name} resolves to its own SKILL.md",
                    body != null && body.contains("## Skill: ${skill.name}")
                )
            }
        }
    }
}
