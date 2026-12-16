package dev.musaed.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import dev.musaed.app.data.composer.AddOnComponent
import dev.musaed.app.data.composer.ComponentSkill
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.ui.composer.AddOnComponentsScreen
import dev.musaed.app.ui.composer.AddOnSkillsScreen
import dev.musaed.app.ui.composer.ComposerAddMenuSheet
import dev.musaed.app.ui.theme.MusaedTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The three screens of the composer's add-ons path, drawn with the real composables and driven
 * by taps: the "+" sheet, the installed list, and one add-on's skills.
 */
class ComposerScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val accounting = AddOnComponent(
        id = "addon:owner/finance-tools",
        name = "أدوات المحاسبة",
        description = "حزمة مهارات مالية",
        source = "owner/finance-tools",
        kind = ComponentKind.SKILL,
        enabled = true,
        verified = false,
        skills = listOf(
            ComponentSkill("addon:owner/finance-tools:تسوية الحسابات", "تسوية الحسابات", "مطابقة الأرصدة مع كشف البنك"),
            ComponentSkill("addon:owner/finance-tools:تحليل الفروق", "تحليل الفروق", "يفسر الفرق بين المخطط والفعلي")
        )
    )

    private val financePlugin = AddOnComponent(
        id = "plugin:anthropics/knowledge-work-plugins/finance",
        name = "finance",
        description = "Financial workflows",
        source = "anthropics/knowledge-work-plugins",
        kind = ComponentKind.PLUGIN,
        enabled = true,
        verified = false,
        skills = listOf(
            ComponentSkill(
                "plugin:anthropics/knowledge-work-plugins/finance:finance/skills/reconciliation/SKILL.md",
                "reconciliation",
                "Reconcile accounts by comparing GL balances to subledgers"
            )
        )
    )

    private val emptyAddOn = AddOnComponent(
        id = "addon:owner/empty",
        name = "إضافة فاضية",
        description = "",
        source = "owner/empty",
        kind = ComponentKind.SKILL,
        enabled = true,
        verified = false
    )

    @Test
    fun theAddMenuListsFourEntriesInOrderAndOnlyTheRealOnesAnswer() {
        var last = ""
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                ComposerAddMenuSheet(
                    onDismiss = { last = "dismiss" },
                    onAttachFiles = { last = "attach" },
                    onAddOns = { last = "addons" }
                )
            }
        }

        val attachY = compose.onNodeWithText("إرفاق ملف أو صورة").fetchSemanticsNode().positionInRoot.y
        val designY = compose.onNodeWithText("نظام التصميم").fetchSemanticsNode().positionInRoot.y
        val addOnsY = compose.onNodeWithText("المهارات والإضافات").fetchSemanticsNode().positionInRoot.y
        val memoryY = compose.onNodeWithText("الذاكرة").fetchSemanticsNode().positionInRoot.y
        assertTrue("files, then design system, then add-ons, then memory",
            attachY < designY && designY < addOnsY && addOnsY < memoryY)

        // Nothing behind these two yet, so they are labelled and cannot be tapped.
        compose.onNode(hasText("نظام التصميم") and hasClickAction()).assertDoesNotExist()
        compose.onNode(hasText("الذاكرة") and hasClickAction()).assertDoesNotExist()
        assertTrue(shows("لسه مش متاح"))

        compose.onNode(hasText("إرفاق ملف أو صورة") and hasClickAction()).performClick()
        assertEquals("attach", last)

        // Add-ons opens in place now; managing and adding is the row at the bottom of it.
        compose.onNode(hasText("المهارات والإضافات") and hasClickAction()).performClick()
        compose.waitForIdle()
        compose.onNode(hasText("إدارة الإضافات وإضافة جديدة") and hasClickAction()).performClick()
        assertEquals("addons", last)
    }

    @Test
    fun theInstalledListShowsNamesAndStatusAndOpensOne() {
        var opened: String? = null
        var managed = false
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                AddOnComponentsScreen(
                    components = listOf(accounting, financePlugin),
                    onBack = {},
                    onOpenComponent = { opened = it.id },
                    onManage = { managed = true }
                )
            }
        }

        compose.onNodeWithText("أدوات المحاسبة").assertIsDisplayed()
        compose.onNodeWithText("مفعّل · مهارتين").assertIsDisplayed()
        compose.onNodeWithText("finance").assertIsDisplayed()
        compose.onNodeWithText("مفعّل · مهارة واحدة").assertIsDisplayed()
        compose.onNodeWithText("إدارة الإضافات وإضافة جديدة").assertIsDisplayed()

        compose.onNodeWithText("أدوات المحاسبة").performClick()
        assertEquals("addon:owner/finance-tools", opened)

        compose.onNodeWithText("إدارة الإضافات وإضافة جديدة").performClick()
        assertTrue(managed)
    }

    @Test
    fun anEmptyInstalledListStillOffersTheWayToAddOne() {
        var managed = false
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                AddOnComponentsScreen(
                    components = emptyList(),
                    onBack = {},
                    onOpenComponent = {},
                    onManage = { managed = true }
                )
            }
        }

        compose.onNodeWithText("مفيش إضافات متثبتة").assertIsDisplayed()
        compose.onNodeWithText("إدارة الإضافات وإضافة جديدة").performClick()
        assertTrue(managed)
    }

    @Test
    fun oneAddOnListsItsSkillsWithADescriptionEach() {
        var picked: Pair<String, String>? = null
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                AddOnSkillsScreen(
                    component = accounting,
                    selectedSkillId = null,
                    onBack = {},
                    onSelect = { component, skill -> picked = component.id to skill.id },
                    onManage = {}
                )
            }
        }

        compose.onNodeWithText("تسوية الحسابات").assertIsDisplayed()
        compose.onNodeWithText("مطابقة الأرصدة مع كشف البنك").assertIsDisplayed()
        compose.onNodeWithText("تحليل الفروق").assertIsDisplayed()
        compose.onNodeWithText("يفسر الفرق بين المخطط والفعلي").assertIsDisplayed()

        compose.onNodeWithText("تسوية الحسابات").performClick()
        assertEquals(
            "addon:owner/finance-tools" to "addon:owner/finance-tools:تسوية الحسابات",
            picked
        )
    }

    @Test
    fun aPluginSkillRowShowsWhatThePluginDeclares() {
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                AddOnSkillsScreen(
                    component = financePlugin,
                    selectedSkillId = "plugin:anthropics/knowledge-work-plugins/finance:finance/skills/reconciliation/SKILL.md",
                    onBack = {},
                    onSelect = { _, _ -> },
                    onManage = {}
                )
            }
        }

        compose.onNodeWithText("reconciliation").assertIsDisplayed()
        compose.onNodeWithText("Reconcile accounts by comparing GL balances to subledgers")
            .assertIsDisplayed()
        // The one in play is marked, so the list agrees with the composer.
        compose.onNodeWithContentDescription("مختارة للمحادثة").assertIsDisplayed()
    }

    @Test
    fun anAddOnWithNoSkillsSaysSoInsteadOfShowingAnEmptyList() {
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                AddOnSkillsScreen(
                    component = emptyAddOn,
                    selectedSkillId = null,
                    onBack = {},
                    onSelect = { _, _ -> },
                    onManage = {}
                )
            }
        }

        compose.onNodeWithText("الإضافة دي مفيهاش مهارات").assertIsDisplayed()
    }

    @Test
    fun anAddOnThatIsGoneSaysSo() {
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                AddOnSkillsScreen(
                    component = null,
                    selectedSkillId = null,
                    onBack = {},
                    onSelect = { _, _ -> },
                    onManage = {}
                )
            }
        }

        compose.onNodeWithText("الإضافة مش موجودة").assertIsDisplayed()
    }

    private fun shows(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
}
