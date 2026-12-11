package dev.musaed.app.data.composer

import dev.musaed.app.data.AddOn
import dev.musaed.app.data.AddOnKind
import dev.musaed.app.data.AddOnSkill
import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.InstallRecord
import dev.musaed.app.data.extensions.StoredVersion
import dev.musaed.app.data.extensions.TreeFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * The add-ons list is built from what is installed. The plugin case uses the real Anthropic
 * finance plugin captured from anthropics/knowledge-work-plugins (the same fixture the importer
 * tests use), so the names and descriptions below are the ones its SKILL.md files declare.
 */
class AddOnComponentsTest {

    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/fixtures/github/$name")!!
            .bufferedReader()
            .use { it.readText() }

    private fun contents(): Map<String, String> =
        Json.parseToJsonElement(fixture("finance-contents.json")).jsonObject
            .mapValues { (_, value) ->
                val obj = value as JsonObject
                String(
                    Base64.getMimeDecoder().decode(obj["content"]!!.jsonPrimitive.content),
                    Charsets.UTF_8
                )
            }

    private fun tree(): List<TreeFile> =
        (Json.parseToJsonElement(fixture("tree-finance.json")).jsonObject["tree"]!! as JsonArray)
            .mapNotNull { it as? JsonObject }
            .map {
                TreeFile(
                    path = it["path"]!!.jsonPrimitive.content,
                    bytes = it["size"]!!.jsonPrimitive.content.toLong(),
                    sha = it["sha"]!!.jsonPrimitive.content
                )
            }

    /** The record the importer writes for the finance plugin: same scan, same refinement. */
    private fun financeRecord(): InstallRecord {
        val files = contents()
        val plugin = ClaudePluginReader.parsePlugin(
            files["finance/.claude-plugin/plugin.json"]!!
        )!!
        val connectors = ClaudePluginReader.parseMcpServers(files["finance/.mcp.json"]!!)
        val scan = ClaudePluginReader.scan(tree(), "finance", plugin, connectors)
        return InstallRecord(
            id = "anthropics/knowledge-work-plugins/finance",
            name = plugin.name,
            description = plugin.description,
            type = "plugin",
            runtime = "prompt",
            source = "anthropics/knowledge-work-plugins",
            sourcePath = "finance",
            ref = "main",
            commit = "ac1fedc80c3113d3e2dee55b7c5a17ff887d0c25",
            enabled = true,
            skills = ClaudePluginReader.refineSkills(scan.skills, files),
            versions = listOf(
                StoredVersion(version = plugin.version, commit = "ac1fedc", dir = "finance")
            )
        )
    }

    @Test
    fun `an imported plugin lists exactly the skills its declaration has`() {
        val component = AddOnComponents.fromRecord(financeRecord())

        assertEquals(
            listOf(
                "audit-support",
                "close-management",
                "financial-statements",
                "journal-entry",
                "journal-entry-prep",
                "reconciliation",
                "sox-testing",
                "variance-analysis"
            ),
            component.skills.map { it.name }.sorted()
        )
        assertTrue(component.skills.all { it.description.isNotBlank() })
        assertTrue(
            component.skills.first { it.name == "reconciliation" }
                .description.startsWith("Reconcile accounts by comparing GL balances")
        )
        assertTrue(component.skills.all { it.entryPath.endsWith("/SKILL.md") })
        assertEquals(ComponentKind.PLUGIN, component.kind)
        assertEquals("finance", component.name)
        assertEquals("مفعّل · 8 مهارات", component.status)
        assertEquals("1.3.0", component.version)
        assertFalse(component.verified)
    }

    @Test
    fun `a plugin skill id carries the record and the file it came from`() {
        val record = financeRecord()
        val skill = AddOnComponents.fromRecord(record).skills.first { it.name == "sox-testing" }

        assertEquals(
            "plugin:anthropics/knowledge-work-plugins/finance:finance/skills/sox-testing/SKILL.md",
            skill.id
        )
        // The id is what a conversation stores, so it must not change between reads.
        assertEquals(skill.id, AddOnComponents.fromRecord(record).skills
            .first { it.name == "sox-testing" }.id)
    }

    @Test
    fun `an add-on lists its skills with a status line`() {
        val addOn = AddOn(
            id = "owner/tools",
            kind = AddOnKind.SKILL,
            name = "أدوات",
            description = "حزمة مهارات",
            source = "owner/tools",
            version = "1.0",
            commit = "abc1234",
            skills = listOf(
                AddOnSkill(name = "تسوية الحسابات", description = "مطابقة الأرصدة", body = "خطوات"),
                AddOnSkill(name = "تحليل الفروق", description = "يفسر الفرق", body = "شرح")
            )
        )

        val component = AddOnComponents.fromAddOn(addOn)

        assertEquals("addon:owner/tools", component.id)
        assertEquals(ComponentKind.SKILL, component.kind)
        assertEquals("مفعّل · مهارتين", component.status)
        assertEquals(
            listOf("addon:owner/tools:تسوية الحسابات", "addon:owner/tools:تحليل الفروق"),
            component.skills.map { it.id }
        )
        assertEquals("مطابقة الأرصدة", component.skills.first().description)
    }

    @Test
    fun `a switched-off add-on says so instead of claiming to be in use`() {
        val addOn = AddOn(
            id = "owner/off",
            kind = AddOnKind.SKILL,
            name = "موقوفة",
            description = "",
            source = "owner/off",
            enabled = false,
            skills = listOf(AddOnSkill(name = "مهارة", description = "", body = "نص"))
        )

        assertEquals("موقوف · مهارة واحدة", AddOnComponents.fromAddOn(addOn).status)
    }

    @Test
    fun `an add-on with no skills and a connector each say what they are`() {
        val empty = AddOn(
            id = "owner/empty",
            kind = AddOnKind.SKILL,
            name = "فاضية",
            description = "",
            source = "owner/empty"
        )
        val connector = AddOn(
            id = "owner/mcp",
            kind = AddOnKind.CONNECTOR,
            name = "كونكتور",
            description = "",
            source = "owner/mcp",
            endpoint = "https://mcp.example.com/mcp"
        )

        assertEquals("مفعّل · مفيهاش مهارات", AddOnComponents.fromAddOn(empty).status)
        assertTrue(AddOnComponents.fromAddOn(empty).skills.isEmpty())
        assertEquals("مفعّل · كونكتور", AddOnComponents.fromAddOn(connector).status)
        assertEquals(ComponentKind.CONNECTOR, AddOnComponents.fromAddOn(connector).kind)
    }

    @Test
    fun `add-ons and plugins are listed together, by name`() {
        val addOn = AddOn(
            id = "owner/zeta",
            kind = AddOnKind.SKILL,
            name = "zeta",
            description = "",
            source = "owner/zeta",
            skills = listOf(AddOnSkill(name = "z", description = "", body = "z"))
        )
        val alpha = AddOn(
            id = "owner/alpha",
            kind = AddOnKind.SKILL,
            name = "alpha",
            description = "",
            source = "owner/alpha",
            skills = listOf(AddOnSkill(name = "a", description = "", body = "a"))
        )

        val listed = AddOnComponents.list(listOf(addOn, alpha), listOf(financeRecord()))

        assertEquals(listOf("alpha", "finance", "zeta"), listed.map { it.name })
        assertEquals(
            "plugin:anthropics/knowledge-work-plugins/finance",
            AddOnComponents.find(
                "plugin:anthropics/knowledge-work-plugins/finance",
                listOf(addOn, alpha),
                listOf(financeRecord())
            )?.id
        )
        assertNull(AddOnComponents.find("plugin:nope", listOf(addOn), emptyList()))
    }

    @Test
    fun `the skill count reads like Arabic, not like a number and a word`() {
        assertEquals("مفيش مهارات", AddOnComponents.arabicSkillCount(0))
        assertEquals("مهارة واحدة", AddOnComponents.arabicSkillCount(1))
        assertEquals("مهارتين", AddOnComponents.arabicSkillCount(2))
        assertEquals("3 مهارات", AddOnComponents.arabicSkillCount(3))
        assertEquals("10 مهارات", AddOnComponents.arabicSkillCount(10))
        assertEquals("11 مهارة", AddOnComponents.arabicSkillCount(11))
    }

    @Test
    fun `a record type that is not known is not shown as a skill`() {
        assertEquals(ComponentKind.UNKNOWN, AddOnComponents.kindOf(""))
        assertEquals(ComponentKind.PLUGIN, AddOnComponents.kindOf("Plugin"))
        assertEquals(ComponentKind.CONNECTOR, AddOnComponents.kindOf("connector"))
        assertEquals(ComponentKind.SKILL, AddOnComponents.kindOf("skill"))
    }
}
