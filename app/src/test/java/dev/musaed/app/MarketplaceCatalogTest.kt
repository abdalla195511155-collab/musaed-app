package dev.musaed.app

import dev.musaed.app.data.extensions.ClaudePluginReader
import dev.musaed.app.data.extensions.MARKETPLACE_CATALOG
import dev.musaed.app.data.extensions.TreeFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `.claude-plugin/marketplace.json` is the repository's own list of the plugins it publishes.
 *
 * The picker used to be folder names counted from the tree. That is honest about what is here and
 * silent about everything else: the catalog carries the display name and description the
 * repository intends, and, for some entries, a source in a different repository at a pinned sha.
 * A picker that offers those as if they were folders here sends the person to a name that leads
 * nowhere.
 */
class MarketplaceCatalogTest {

    private val catalog = """{
      "name": "knowledge-work-plugins",
      "owner": {"name": "Anthropic"},
      "plugins": [
        {
          "name": "noibu",
          "displayName": "Noibu",
          "description": "Store session and conversion data.",
          "source": {
            "source": "git-subdir",
            "url": "https://github.com/Noibu/ai-plugin.git",
            "path": "src",
            "ref": "main",
            "sha": "9fa2eddc3a86937b7956dedfaab32fac6cabf868"
          }
        },
        {"name": "finance", "displayName": "Finance", "source": "./finance", "description": "Books and close."},
        {"name": "legal", "source": "./legal"}
      ]
    }"""

    private fun tree(vararg paths: String) = paths.map { TreeFile(it, 10L, "sha-$it") }

    @Test
    fun `the catalog's own words are used, and its paths are the folders`() {
        val marketplace = ClaudePluginReader.parseMarketplace(catalog)!!
        val files = tree(
            "finance/.claude-plugin/plugin.json",
            "finance/skills/report/SKILL.md",
            "legal/.claude-plugin/plugin.json"
        )
        val choices = ClaudePluginReader.catalog(files, marketplace)

        val finance = choices.first { it.name == "finance" }
        assertEquals("Finance", finance.shownName)
        assertEquals("Books and close.", finance.description)
        assertEquals("finance", finance.root)
        assertEquals(1, finance.skills)
        assertTrue("its files are here, so it can be imported", finance.installable)
    }

    @Test
    fun `an entry that lives in another repository is named as such and is not offered`() {
        val marketplace = ClaudePluginReader.parseMarketplace(catalog)!!
        val choices = ClaudePluginReader.catalog(tree("finance/.claude-plugin/plugin.json"), marketplace)

        val noibu = choices.first { it.name == "noibu" }
        assertFalse("not importable from here", noibu.installable)
        assertTrue("the repository is named: ${noibu.elsewhere}", noibu.elsewhere.contains("Noibu/ai-plugin"))
        assertTrue("and the sha it is pinned to: ${noibu.elsewhere}", noibu.elsewhere.contains("9fa2eddc"))
    }

    @Test
    fun `a folder the catalog never mentions is still offered, because it is still here`() {
        val marketplace = ClaudePluginReader.parseMarketplace(catalog)!!
        val files = tree(
            "finance/.claude-plugin/plugin.json",
            "marketing/.claude-plugin/plugin.json",
            "marketing/skills/plan/SKILL.md"
        )
        val choices = ClaudePluginReader.catalog(files, marketplace)

        assertTrue("the catalog's entries are there", choices.any { it.name == "finance" })
        assertTrue("and so is the folder it forgot", choices.any { it.name == "marketing" })
    }

    @Test
    fun `a repository with no catalog keeps the folder list it had`() {
        val files = tree("a/.claude-plugin/plugin.json", "a/skills/x/SKILL.md", "b/.claude-plugin/plugin.json")
        val fromTree = ClaudePluginReader.choices(files)
        assertEquals(fromTree, ClaudePluginReader.catalog(files, null))
        assertTrue("nothing is claimed about where they live", fromTree.all { it.elsewhere.isBlank() })
    }

    @Test
    fun `the catalog is looked for where Claude keeps it`() {
        assertEquals(".claude-plugin/marketplace.json", MARKETPLACE_CATALOG)
    }

    @Test
    fun `a broken catalog is not a crash, it is simply no catalog`() {
        assertNull(ClaudePluginReader.parseMarketplace("{not json"))
        assertNull(ClaudePluginReader.parseMarketplace("[]"))
    }
}
