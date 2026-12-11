package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddOnParsingTest {

    @Test
    fun `manifest fields are read`() {
        val manifest = AddOnParser.parseManifest(
            """{"name":"Weekly review","description":"Turns notes into a plan",
               "type":"skill","version":"1.2.0","verified":true}"""
        )
        assertEquals("Weekly review", manifest?.name)
        assertEquals("skill", manifest?.type)
        assertEquals("1.2.0", manifest?.version)
        assertTrue(manifest?.verified == true)
    }

    @Test
    fun `manifest endpoint is read for connectors`() {
        val manifest = AddOnParser.parseManifest("""{"name":"Notes","type":"connector","endpoint":"https://mcp.example.com"}""")
        assertEquals("https://mcp.example.com", manifest?.endpoint)
        assertEquals("connector", manifest?.type)
    }

    @Test
    fun `broken manifest returns null instead of throwing`() {
        assertNull(AddOnParser.parseManifest("not json"))
    }

    @Test
    fun `manifest without verified is not verified`() {
        val manifest = AddOnParser.parseManifest("""{"name":"x"}""")
        assertFalse(manifest?.verified ?: true)
    }

    @Test
    fun `skill front matter is parsed and stripped from the body`() {
        val raw = """
            ---
            name: Daily brief
            description: Five bullets, ordered by consequence
            ---
            # Daily brief

            Keep it under 150 words.
        """.trimIndent()
        val skill = AddOnParser.parseSkill("skills/daily-brief/SKILL.md", raw)
        assertEquals("Daily brief", skill.name)
        assertEquals("Five bullets, ordered by consequence", skill.description)
        assertTrue(skill.body.startsWith("# Daily brief"))
        assertFalse(skill.body.contains("description:"))
    }

    @Test
    fun `skill without front matter uses the folder name`() {
        val skill = AddOnParser.parseSkill("skills/code-review/SKILL.md", "Review the diff for bugs.")
        assertEquals("code-review", skill.name)
        assertEquals("", skill.description)
        assertEquals("Review the diff for bugs.", skill.body)
    }

    @Test
    fun `long skill bodies are capped`() {
        val skill = AddOnParser.parseSkill("SKILL.md", "x".repeat(50_000), maxChars = 12_000)
        assertEquals(12_000, skill.body.length)
    }

    @Test
    fun `root skill paths are detected`() {
        assertEquals(
            listOf("SKILL.md"),
            AddOnParser.skillPaths(listOf("SKILL.md", "README.md"), emptyList())
        )
        assertEquals(
            listOf("skills/SKILL.md"),
            AddOnParser.skillPaths(listOf("README.md"), listOf("skills"))
        )
        assertEquals(emptyList<String>(), AddOnParser.skillPaths(listOf("README.md"), listOf("src")))
    }
}

class SkillMentionTest {

    @Test
    fun `slash skill is split from the question`() {
        val (prompt, token) = SkillMention.split("/daily-brief ملخص النهاردة")
        assertEquals("daily-brief", token)
        assertEquals("ملخص النهاردة", prompt)
    }

    @Test
    fun `plain text has no mention`() {
        val (prompt, token) = SkillMention.split("hello there")
        assertNull(token)
        assertEquals("hello there", prompt)
    }

    @Test
    fun `bare slash is kept as text`() {
        val (prompt, token) = SkillMention.split("/")
        assertNull(token)
        assertEquals("/", prompt)
    }

    @Test
    fun `slash with only a skill leaves an empty prompt`() {
        val (prompt, token) = SkillMention.split("/code-review")
        assertEquals("code-review", token)
        assertEquals("", prompt)
    }
}
