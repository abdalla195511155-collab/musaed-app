package dev.musaed.app.data.composer

import dev.musaed.app.data.AddOn
import dev.musaed.app.data.AddOnKind
import dev.musaed.app.data.AddOnSkill
import dev.musaed.app.data.Conversation
import dev.musaed.app.data.SkillMention
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The state behind a picked skill: it lives on the conversation, it survives a restart, and the
 * body that reaches the model comes from whichever store actually holds it.
 */
class SkillSelectionTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun addOn(name: String, enabled: Boolean = true, skills: List<AddOnSkill>) = AddOn(
        id = "owner/$name",
        kind = AddOnKind.SKILL,
        name = name,
        description = "",
        source = "owner/$name",
        enabled = enabled,
        skills = skills
    )

    @Test
    fun `a skill belongs to one conversation and not to the others`() {
        val first = Conversation(id = "one")
        val second = Conversation(id = "two")
        val chosen = SelectedSkill("addon:owner/tools:تسوية", "تسوية", "أدوات")

        val after = ConversationSkill.with(listOf(first, second), "one", chosen)

        assertEquals(chosen, ConversationSkill.of(after, "one"))
        assertNull(ConversationSkill.of(after, "two"))
        assertNull(ConversationSkill.of(ConversationSkill.with(after, "one", null), "one"))
    }

    @Test
    fun `the choice is written to disk and read back`() {
        val chosen = SelectedSkill("plugin:owner/repo:finance/skills/x/SKILL.md", "x", "finance")
        val saved = json.encodeToString(
            ListSerializer(Conversation.serializer()),
            listOf(Conversation(id = "one", skill = chosen))
        )

        val read = json.decodeFromString(ListSerializer(Conversation.serializer()), saved)

        assertEquals(chosen, read.single().skill)
    }

    @Test
    fun `a conversation written before skills existed still opens`() {
        val old = """[{"id":"one","title":"محادثة","messages":[],"updatedAt":1}]"""

        val read = json.decodeFromString(ListSerializer(Conversation.serializer()), old)

        assertEquals("one", read.single().id)
        assertNull(read.single().skill)
    }

    @Test
    fun `an add-on skill resolves from the add-on that holds it`() {
        val skill = SelectedSkill("addon:owner/tools:تسوية", "تسوية", "أدوات")
        val addOns = listOf(addOn("tools", skills = listOf(AddOnSkill("تسوية", "", "خطوات التسوية"))))

        assertEquals("خطوات التسوية", SkillResolution.body(skill, addOns) { _, _ -> null })
    }

    @Test
    fun `a switched-off add-on loads nothing`() {
        val skill = SelectedSkill("addon:owner/tools:تسوية", "تسوية", "أدوات")
        val addOns = listOf(
            addOn("tools", enabled = false, skills = listOf(AddOnSkill("تسوية", "", "خطوات")))
        )

        assertNull(SkillResolution.body(skill, addOns) { _, _ -> null })
    }

    @Test
    fun `a plugin skill is read from the installed copy, by record and path`() {
        val skill = SelectedSkill(
            "plugin:anthropics/knowledge-work-plugins/finance:finance/skills/sox-testing/SKILL.md",
            "sox-testing",
            "finance"
        )
        var asked: Pair<String, String>? = null

        val body = SkillResolution.body(skill, emptyList()) { recordId, path ->
            asked = recordId to path
            "محتوى المهارة"
        }

        assertEquals("محتوى المهارة", body)
        assertEquals("anthropics/knowledge-work-plugins/finance" to "finance/skills/sox-testing/SKILL.md", asked)
    }

    @Test
    fun `a skill that cannot be found resolves to nothing instead of a guess`() {
        assertNull(SkillResolution.body(SelectedSkill("addon:owner/x:gone", "gone"), emptyList()) { _, _ -> null })
        assertNull(SkillResolution.body(SelectedSkill("plugin:r:p", "p"), emptyList()) { _, _ -> null })
        assertNull(SkillResolution.body(SelectedSkill("nonsense", "n"), emptyList()) { _, _ -> null })
    }

    @Test
    fun `two add-ons can hold a skill with the same name and stay separate`() {
        val one = SelectedSkill("addon:owner/one:تسوية", "تسوية", "one")
        val two = SelectedSkill("addon:owner/two:تسوية", "تسوية", "two")
        val addOns = listOf(
            addOn("one", skills = listOf(AddOnSkill("تسوية", "", "نص الأول"))),
            addOn("two", skills = listOf(AddOnSkill("تسوية", "", "نص التاني")))
        )

        assertEquals("نص الأول", SkillResolution.body(one, addOns) { _, _ -> null })
        assertEquals("نص التاني", SkillResolution.body(two, addOns) { _, _ -> null })
        assertTrue(one.id != two.id)
    }

    @Test
    fun `the body that reaches the prompt is the one that was picked`() {
        val picked = SelectedSkill("addon:owner/two:تسوية", "تسوية", "two")
        val addOns = listOf(
            addOn("one", skills = listOf(AddOnSkill("تسوية", "", "نص الأول"))),
            addOn("two", skills = listOf(AddOnSkill("تسوية", "", "نص التاني")))
        )

        val body = SkillResolution.body(picked, addOns) { _, _ -> null }!!
        val block = SkillInPlay.block(picked, body)

        assertTrue(block.contains("نص التاني"))
        assertFalse(block.contains("نص الأول"))
        assertTrue(block.contains("«two»"))
    }

    @Test
    fun `the prompt says the skill is in play and carries its body`() {
        val skill = SelectedSkill("addon:owner/tools:تسوية", "تسوية", "أدوات")

        val block = SkillInPlay.block(skill, "  ١. افتح كشف البنك  ")

        assertTrue(block.startsWith(SkillInPlay.HEADER))
        assertTrue(block.contains("«تسوية»"))
        assertTrue(block.contains("«أدوات»"))
        assertTrue(block.contains("## Skill: تسوية"))
        assertTrue(block.contains("١. افتح كشف البنك"))
    }

    @Test
    fun `a missing skill says so instead of loading an empty body`() {
        val skill = SelectedSkill("addon:owner/tools:تسوية", "تسوية", "أدوات")

        val missing = SkillInPlay.missing(skill)

        assertTrue(missing.startsWith(SkillInPlay.HEADER))
        assertTrue(missing.contains("not"))
        assertFalse(missing.contains("## Skill:"))
        assertFalse(SkillInPlay.available(null))
        assertFalse(SkillInPlay.available("  "))
        assertTrue(SkillInPlay.available("نص"))
    }

    @Test
    fun `the token a pick inserts is the token the send path reads`() {
        assertEquals("تسوية-الحسابات", SkillSelection.token("تسوية الحسابات"))
        assertEquals("sox-testing", SkillSelection.token("  SOX Testing "))
        assertTrue(SkillSelection.matches("تسوية الحسابات", "تسوية-الحسابات"))
        assertTrue(SkillSelection.matches("sox-testing", "/sox-testing"))
        assertFalse(SkillSelection.matches("sox-testing", "reconciliation"))
    }

    @Test
    fun `a leading token is found even when no skill has that name`() {
        val (text, token) = SkillMention.find("/ghost اكتب حاجة", emptySet())

        assertEquals("اكتب حاجة", text)
        assertEquals("ghost", token)
    }

    @Test
    fun `a token in the middle counts only when it names a real skill`() {
        val known = setOf("sox-testing")

        val (cleaned, token) = SkillMention.find("لخّص ده /sox-testing بسرعة", known)
        assertEquals("لخّص ده بسرعة", cleaned)
        assertEquals("sox-testing", token)

        val (untouched, none) = SkillMention.find("شوف الرابط https://example.com/a", known)
        assertEquals("شوف الرابط https://example.com/a", untouched)
        assertNull(none)
    }

    @Test
    fun `a message without a token is left exactly as written`() {
        val (text, token) = SkillMention.find("راجع الكود ده", setOf("sox-testing"))

        assertEquals("راجع الكود ده", text)
        assertNull(token)
    }
}
