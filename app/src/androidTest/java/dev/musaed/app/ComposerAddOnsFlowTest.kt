package dev.musaed.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import dev.musaed.app.data.AddOn
import dev.musaed.app.data.AddOnKind
import dev.musaed.app.data.AddOnSkill
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.ComponentRuntime
import dev.musaed.app.data.extensions.ExtensionSource
import dev.musaed.app.data.extensions.Hashing
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.PlannedFile
import dev.musaed.app.data.extensions.PluginSkill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The add-ons path on the device, from the list the composer's "+" leads to: one component, its
 * skills, a picked skill as a removable chip in the composer, the skill in play for the conversation,
 * and clearing it. Each step is photographed, so the CI run leaves pictures of these screens.
 *
 * It starts on the list's own route rather than tapping through the bottom sheet: a
 * ModalBottomSheet leaves Espresso waiting for an idle that never arrives, which turns the rest
 * of the test into a five minute timeout instead of an assertion. The sheet's own contents are
 * covered by ComposerScreensTest, and the composer end of the path by ComposerFlowTest.
 *
 * Two of the add-ons declare a skill with the same name and different instructions: that is how
 * the test proves the picker runs the skill he chose, not the first one with that name.
 */
class ComposerAddOnsFlowTest : AppUiTest() {

    override val startRoute: String get() = "composer-addons"

    /**
     * This screen never settles under Espresso's idle check on the emulator: after a pick, the
     * wait for the composer's status line sat in Espresso.onIdle until the five minute ceiling,
     * with nothing happening in the app (the logcat is quiet for the whole 300 seconds). The
     * clock is driven by hand for the whole run instead, so every wait is the test's own.
     */
    override val manualClock: Boolean get() = true

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
        Graph.addOns.install(
            AddOn(
                id = "owner/finance-tools",
                kind = AddOnKind.SKILL,
                name = "أدوات المحاسبة",
                description = "حزمة مهارات مالية",
                source = "owner/finance-tools",
                version = "1.0",
                commit = "abc1234",
                skills = listOf(
                    AddOnSkill(
                        name = "تسوية الحسابات",
                        description = "مطابقة الأرصدة مع كشف البنك",
                        body = "١. افتح كشف البنك\n٢. طابق كل بند مع دفتر الأستاذ"
                    ),
                    AddOnSkill(
                        name = "تحليل الفروق",
                        description = "يفسر الفرق بين المخطط والفعلي",
                        body = "اشرح كل فرق وسببه"
                    )
                )
            )
        )
        Graph.addOns.install(
            AddOn(
                id = "owner/audit-tools",
                kind = AddOnKind.SKILL,
                name = "أدوات المراجعة",
                description = "حزمة مراجعة",
                source = "owner/audit-tools",
                version = "1.0",
                commit = "def5678",
                skills = listOf(
                    AddOnSkill(
                        name = "تسوية الحسابات",
                        description = "تسوية من ميزان المراجعة",
                        body = "١. ابدأ من ميزان المراجعة\n٢. راجع كل حساب لوحده"
                    )
                )
            )
        )
        val pluginBody = "Reconcile GL balances against the subledger, then classify the items."
        Graph.extensions.install(
            InstallPlan(
                source = ExtensionSource("anthropics", "knowledge-work-plugins", "main", "finance"),
                commit = "ac1fedc80c3113d3e2dee55b7c5a17ff887d0c25",
                kind = ComponentKind.PLUGIN,
                runtime = ComponentRuntime.PROMPT,
                name = "finance",
                description = "Financial workflows",
                version = "1.3.0",
                componentId = "anthropics/knowledge-work-plugins/finance",
                files = listOf(
                    PlannedFile(
                        path = "finance/skills/reconciliation/SKILL.md",
                        bytes = pluginBody.toByteArray(Charsets.UTF_8).size.toLong(),
                        sha256 = Hashing.sha256(pluginBody),
                        text = pluginBody,
                        role = "skill"
                    )
                ),
                skills = listOf(
                    PluginSkill(
                        name = "reconciliation",
                        description = "Reconcile accounts against the subledger",
                        folder = "finance/skills/reconciliation",
                        entryPath = "finance/skills/reconciliation/SKILL.md"
                    )
                )
            )
        )
    }

    private fun composerText(): String =
        compose.onAllNodes(hasSetTextAction())[0].fetchSemanticsNode()
            .config[SemanticsProperties.EditableText].text

    /**
     * A skill is not picked by tapping its name. The row is an accordion: the name opens it and
     * the pick is the button inside ("استخدمها في المحادثة"). Tapping the name alone left the app
     * on the same screen with nothing selected, which is exactly what these tests used to do.
     */
    private fun pickSkill(name: String) {
        tap(name)
        // The clock is hand-driven in this test, so the frame that lays the opened row out does not
        // happen on its own: without it the button is composed but not where the touch lands.
        if (manualClock) compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        tapExact("استخدم المهارة")
    }

    /**
     * The pick has to land on the chat with the skill named in the composer. When it does not,
     * say where the app actually is and what the pick did, instead of only that a line never
     * appeared: those are three different defects with the same symptom.
     */
    private fun awaitSkillLine(expected: String) {
        val ok = runCatching { awaitTrue(20_000) { hasText(expected) } }.isSuccess
        if (ok) return
        compose.onRoot().printToLog("ComposerAddOnsFlow")
        val where = when {
            hasText("اختار مهارة") -> "the chat"
            hasText("مطابقة الأرصدة مع كشف البنك") || hasText("تسوية من ميزان المراجعة") ||
                hasText("Reconcile accounts against the subledger") -> "the add-on's skill list"
            hasText("أدوات المحاسبة") || hasText("أدوات المراجعة") || hasText("finance") ->
                "the add-on list"
            else -> "some other screen"
        }
        val composer = runCatching { composerText() }.getOrElse { "<no field>" }
        throw AssertionError(
            "the picked skill never reached the composer. The app is on $where." +
                " selectedSkill=" + Graph.chat.selectedSkill.value?.id +
                " composer=" + composer +
                " conversationLine=" + hasText("مفيش مهارة مختارة") +
                " wanted=" + expected
        )
    }

    @Test
    fun theAddOnsPathFromTheComposerToASkillInPlay() {
        // 1. The list the "+" leads to: the installed add-ons and their status.
        waitForText("أدوات المحاسبة")
        // The row says the add-on's own one line under its name, the way the map draws it.
        assertTrue(hasText("حزمة مهارات مالية"))
        shoot("22-installed-add-ons")

        // 2. That add-on's skills, each with a one-line description.
        tap("أدوات المحاسبة")
        waitForText("تسوية الحسابات")
        assertTrue(hasText("مطابقة الأرصدة مع كشف البنك"))
        assertTrue(hasText("تحليل الفروق"))
        shoot("23-add-on-skills")

        // Picking one returns to the chat with a removable chip, not an inserted slash command.
        pickSkill("تسوية الحسابات")
        awaitSkillLine("تسوية الحسابات")
        waitForDesc("شيل المهارة")
        assertEquals("Picking a skill does not insert text", "", composerText())
        assertEquals("addon:owner/finance-tools:تسوية الحسابات", Graph.chat.selectedSkill.value?.id)
        assertEquals("تسوية الحسابات", Graph.chat.selectedSkill.value?.name)
        shoot("24-skill-chip-in-composer")

        // The skill in play is the one he picked, not the other add-on's skill of the same name.
        val prompt = Graph.chat.buildSystemPrompt()
        assertTrue(prompt.contains("١. افتح كشف البنك"))
        assertFalse(prompt.contains("١. ابدأ من ميزان المراجعة"))

        // Clearing the chip removes the skill from the conversation.
        tapDesc("شيل المهارة")
        compose.waitUntil(15_000) { Graph.chat.selectedSkill.value == null }
        compose.waitUntil(15_000) { composerText().isBlank() }
        assertFalse(Graph.chat.buildSystemPrompt().contains("١. افتح كشف البنك"))
        shoot("25-skill-cleared")
    }

    @Test
    fun theOtherAddOnsSkillOfTheSameNameIsTheOneThatRuns() {
        waitForText("أدوات المراجعة")
        tap("أدوات المراجعة")

        waitForText("تسوية من ميزان المراجعة")
        pickSkill("تسوية الحسابات")

        awaitSkillLine("تسوية الحسابات")
        waitForDesc("شيل المهارة")
        assertEquals("Picking a skill does not insert text", "", composerText())
        assertEquals(
            "addon:owner/audit-tools:تسوية الحسابات",
            Graph.chat.selectedSkill.value?.id
        )

        val prompt = Graph.chat.buildSystemPrompt()
        assertTrue(prompt.contains("١. ابدأ من ميزان المراجعة"))
        assertFalse(prompt.contains("١. افتح كشف البنك"))
    }

    @Test
    fun anImportedPluginsSkillsAreListedAndReachTheModel() {
        // The list names the plugin the way the map does, and the skill row is Arabic too: the
        // declared name is still what the conversation stores, it is only not what is printed.
        waitForText("التمويل")
        assertTrue(hasText("مفعّل · مهارة واحدة"))
        shoot("26-plugin-in-the-list")

        tap("التمويل")
        waitForText("مطابقة كشف البنك")
        assertTrue(hasText("طابق الكشف مع دفتر اليومية"))
        shoot("27-plugin-skills")

        pickSkill("مطابقة كشف البنك")
        awaitSkillLine("مطابقة كشف البنك")
        waitForDesc("شيل المهارة")
        assertEquals("Picking a skill does not insert text", "", composerText())
        assertEquals(
            "plugin:anthropics/knowledge-work-plugins/finance:finance/skills/reconciliation/SKILL.md",
            Graph.chat.selectedSkill.value?.id
        )

        // The body comes from the installed copy on disk, not from GitHub.
        assertTrue(
            Graph.chat.buildSystemPrompt()
                .contains("Reconcile GL balances against the subledger")
        )
    }

}
