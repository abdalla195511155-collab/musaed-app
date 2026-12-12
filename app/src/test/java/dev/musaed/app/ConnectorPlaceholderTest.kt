package dev.musaed.app

import dev.musaed.app.data.extensions.ConnectorPlaceholders
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.InstallRecord
import dev.musaed.app.data.extensions.PluginSkill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `~~category` is a placeholder the plugin's own table explains, not words for the model.
 *
 * Claude replaces it with whatever the user connected in that category. Musaed handed the files
 * over as they were, so a skill that said "if ~~erp is connected" read as if something was.
 *
 * The tables and the skill text below are copied from the reference repository: `finance` (whose
 * ERP row has no server at all) and `product-management` (whose project-tracker row lists five).
 */
class ConnectorPlaceholderTest {

    private val financeDoc = """# Connectors

| Category | Placeholder | Included servers | Other options |
|----------|-------------|-----------------|---------------|
| Data warehouse | `~~data warehouse` | Snowflake\*, Databricks\*, BigQuery | Redshift, PostgreSQL |
| Email | `~~email` | Microsoft 365 | — |
| Chat | `~~chat` | Slack | Microsoft Teams |
| ERP / Accounting | `~~erp` | — (no supported MCP servers yet) | NetSuite, SAP, QuickBooks, Xero |
| Analytics / BI | `~~analytics` | — (no supported MCP servers yet) | Tableau, Looker, Power BI |
"""

    private val productDoc = """# Connectors

| Category | Placeholder | Included servers | Other options |
|----------|-------------|-----------------|---------------|
| Calendar | `~~calendar` | Google Calendar | Microsoft 365 |
| Chat | `~~chat` | Slack | Microsoft Teams |
| Project tracker | `~~project tracker` | Linear, Asana, monday.com, ClickUp, Atlassian (Jira/Confluence) | Shortcut, Basecamp |
"""

    private val journalEntry = """# Journal entry

If ~~erp or ~~data warehouse is connected:

1. Pull the trial balance for the period.
"""

    private val stakeholderUpdate = """# Stakeholder update

### 3. Pull Context from Connected Tools

If **~~project tracker** is connected:

1. Pull the current sprint.
"""

    private fun record(name: String, path: String, body: String, doc: String): InstallRecord =
        InstallRecord(
            id = "rec-$name",
            name = name,
            description = name,
            type = "plugin",
            runtime = "skills",
            source = "https://github.com/anthropics/knowledge-work-plugins",
            commit = "ac1fedc",
            skills = listOf(
                PluginSkill(
                    name = path.substringAfterLast('/').removeSuffix("/SKILL.md").lowercase(),
                    description = "",
                    folder = path.substringBeforeLast('/'),
                    entryPath = "$name/$path"
                )
            )
        )

    private fun skills(
        record: InstallRecord,
        files: Map<String, String>,
        connected: Set<String>
    ) = ExtensionSkills(
        records = { listOf(record) },
        readFile = { _, path -> files[path] },
        connected = { connected }
    )

    @Test
    fun `the plugin's own table says what each category means`() {
        val finance = ConnectorPlaceholders.table(financeDoc)
        assertEquals(
            "the warehouse row names three servers, and the stars are footnotes",
            listOf("Snowflake", "Databricks", "BigQuery"),
            finance.getValue("data warehouse").included
        )
        assertEquals(
            "the ERP row names no server of its own, and says what it would suggest",
            emptyList<String>(),
            finance.getValue("erp").included
        )
        assertEquals(
            listOf("NetSuite", "SAP", "QuickBooks", "Xero"),
            finance.getValue("erp").others
        )
        assertEquals(listOf("Slack"), finance.getValue("chat").included)

        val product = ConnectorPlaceholders.table(productDoc)
        assertEquals(
            "five trackers, one of them with a slash in its name",
            listOf("Linear", "Asana", "monday.com", "ClickUp", "Atlassian (Jira/Confluence)"),
            product.getValue("project tracker").included
        )
    }

    @Test
    fun `a two-word placeholder is read whole, not as its first word`() {
        assertEquals(
            listOf("erp", "data warehouse"),
            ConnectorPlaceholders.used(journalEntry, ConnectorPlaceholders.table(financeDoc).keys)
        )
        assertEquals(
            listOf("project tracker"),
            ConnectorPlaceholders.used(stakeholderUpdate, ConnectorPlaceholders.table(productDoc).keys)
        )
    }

    @Test
    fun `the model is told what is set up, and what is not`() {
        val finance = record("finance", "skills/journal-entry/SKILL.md", journalEntry, financeDoc)
        val body = skills(
            finance,
            mapOf(
                "finance/skills/journal-entry/SKILL.md" to journalEntry,
                "finance/CONNECTORS.md" to financeDoc
            ),
            connected = setOf("BigQuery")
        ).body(finance.id, "finance/skills/journal-entry/SKILL.md")!!

        assertTrue("the plugin's own words are still there", body.contains("If ~~erp or ~~data warehouse is connected:"))
        assertTrue("the warehouse is named as the one that is set up: $body", body.contains("`~~data warehouse` is BigQuery here"))
        assertTrue(
            "and ERP says plainly that nothing is, and what it would suggest: $body",
            body.contains("`~~erp` has nothing set up") && body.contains("NetSuite, SAP, QuickBooks, Xero")
        )
    }

    @Test
    fun `a second plugin gets its own answer`() {
        val product = record("product-management", "skills/stakeholder-update/SKILL.md", stakeholderUpdate, productDoc)
        val body = skills(
            product,
            mapOf(
                "product-management/skills/stakeholder-update/SKILL.md" to stakeholderUpdate,
                "product-management/CONNECTORS.md" to productDoc
            ),
            connected = setOf("linear")
        ).body(product.id, "product-management/skills/stakeholder-update/SKILL.md")!!

        assertTrue(body.contains("`~~project tracker` is Linear here"), )
        assertFalse("the other categories are not invented", body.contains("~~chat"))
    }

    @Test
    fun `a body with no placeholder is handed over untouched`() {
        val plain = "# Sprint planning\n\nAsk what the goal is.\n"
        val product = record("product-management", "skills/sprint-planning/SKILL.md", plain, productDoc)
        val body = skills(
            product,
            mapOf("product-management/skills/sprint-planning/SKILL.md" to plain),
            connected = setOf("linear")
        ).body(product.id, "product-management/skills/sprint-planning/SKILL.md")!!

        assertEquals("no footer, no rewriting", plain, body)
        assertNull(
            "and nothing is added when the text asks nothing",
            ConnectorPlaceholders.footer(plain, productDoc, setOf("linear"))
        )
    }
}
