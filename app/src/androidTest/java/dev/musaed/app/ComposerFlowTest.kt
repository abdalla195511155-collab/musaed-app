package dev.musaed.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The whole sequence on the real app, through the real navigation: the composer's "+", the
 * add-ons list, one add-on's skills, a picked skill as a `/token` in the composer, the skill in
 * play for the conversation, and clearing it.
 */
class ComposerFlowTest : AppUiTest() {

    private val reconciliationBody = "١. افتح كشف البنك\n٢. طابق كل بند مع دفتر الأستاذ"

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
                        body = reconciliationBody
                    ),
                    AddOnSkill(
                        name = "تحليل الفروق",
                        description = "يفسر الفرق بين المخطط والفعلي",
                        body = "اشرح كل فرق وسببه"
                    )
                )
            )
        )
        // An imported Claude plugin, written through the same store the importer uses.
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

    @Test
    fun theAddOnsPathFromTheComposerToASkillInPlay() {
        waitForText("إيه اللي في دماغك")

        // 1. "+" opens the sheet.
        withManualClock { tapDesc("قائمة الإضافة") }
        waitForText("إرفاق أو إضافة ملفات")

        // 2. The add-ons list, with the installed add-on and its status.
        tap("الإضافات")
        waitForText("أدوات المحاسبة")
        assertTrue(hasText("مفعّل · مهارتين"))

        // 3. That add-on's skills, each with a one-line description.
        tap("أدوات المحاسبة")
        waitForText("تسوية الحسابات")
        assertTrue(hasText("مطابقة الأرصدة مع كشف البنك"))
        assertTrue(hasText("تحليل الفروق"))

        // 4. Picking one returns to the chat with its token in the composer.
        tap("تسوية الحسابات")
        waitForText("المهارة في الرسالة: تسوية الحسابات")
        assertEquals("/تسوية-الحسابات ", composerText())
        assertEquals("تسوية الحسابات", Graph.chat.selectedSkill.value?.name)

        // The skill is what the model is told to use for this conversation.
        assertTrue(Graph.chat.buildSystemPrompt().contains("١. افتح كشف البنك"))

        // 5. Clearing it takes the skill and the token away together.
        tapDesc("شيل المهارة")
        compose.waitUntil(15_000) { Graph.chat.selectedSkill.value == null }
        compose.waitUntil(15_000) { composerText().isBlank() }
        assertFalse(Graph.chat.buildSystemPrompt().contains("١. افتح كشف البنك"))
    }

    @Test
    fun anImportedPluginsSkillsAreListedAndReachTheModel() {
        waitForText("إيه اللي في دماغك")

        withManualClock { tapDesc("قائمة الإضافة") }
        waitForText("الإضافات")
        tap("الإضافات")
        waitForText("finance")
        assertTrue(hasText("مفعّل · مهارة واحدة"))

        tap("finance")
        waitForText("reconciliation")
        assertTrue(hasText("Reconcile accounts against the subledger"))

        tap("reconciliation")
        waitForText("المهارة في الرسالة: reconciliation")
        assertEquals("/reconciliation ", composerText())

        // The body comes from the installed copy on disk, not from GitHub.
        assertTrue(
            Graph.chat.buildSystemPrompt()
                .contains("Reconcile GL balances against the subledger")
        )
    }

    @Test
    fun aSkillNameThatDoesNotExistIsSaidPlainlyAndNothingIsSent() {
        waitForText("إيه اللي في دماغك")

        typeIntoField(0, "/ghost اكتب حاجة")
        tapDesc("إرسال")

        waitForText("مفيش مهارة اسمها")
        // The message stays in the composer so it can be fixed, and nothing went to the model.
        assertEquals("/ghost اكتب حاجة", composerText())
        assertTrue(Graph.chat.messages.value.isEmpty())
        assertNull(Graph.chat.selectedSkill.value)
    }
}
