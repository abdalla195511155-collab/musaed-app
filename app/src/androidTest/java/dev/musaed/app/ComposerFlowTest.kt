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
 * play for the conversation, and clearing it. Each step is photographed, so the CI run leaves
 * pictures of what the screens actually look like.
 *
 * Two of the add-ons declare a skill with the same name and different instructions: that is how
 * the test proves the picker runs the skill he chose, not the first one with that name.
 */
class ComposerFlowTest : AppUiTest() {

    private val reconciliationA = "١. افتح كشف البنك\n٢. طابق كل بند مع دفتر الأستاذ"
    private val reconciliationB = "١. ابدأ من ميزان المراجعة\n٢. راجع كل حساب لوحده"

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
                        body = reconciliationA
                    ),
                    AddOnSkill(
                        name = "تحليل الفروق",
                        description = "يفسر الفرق بين المخطط والفعلي",
                        body = "اشرح كل فرق وسببه"
                    )
                )
            )
        )
        // Same skill name, different instructions, a different add-on.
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
                        body = reconciliationB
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

    /**
     * The same line without the two characters the field draws around a command.
     *
     * A command is Latin text in an Arabic line, so the field draws the command as one left-to-right
     * run and the marks it adds are part of the text anything reading the field sees. What the field
     * holds is still the line the person typed.
     */
    private fun composerPlain(): String =
        composerText().filterNot { it == '\u2066' || it == '\u2069' }

    @Test
    fun aSkillNameThatDoesNotExistIsSaidPlainlyAndNothingIsSent() {
        waitForText("إيه اللي في دماغك")

        typeIntoField(0, "/ghost اكتب حاجة")
        tapDesc("إرسال")

        waitForText("مفيش مهارة اسمها")
        // The message stays in the composer so it can be fixed, and nothing went to the model.
        // What it holds is the line as typed; what is drawn wraps the command in a left-to-right
        // isolate so the slash stays in front of the name, and those two characters are part of the
        // field's own text as far as anything reading it is concerned.
        assertTrue("the command is drawn as its own run: ${composerText()}", composerText().contains('\u2066'))
        assertEquals("/ghost اكتب حاجة", composerPlain())
        assertTrue(Graph.chat.messages.value.isEmpty())
        assertNull(Graph.chat.selectedSkill.value)
        shoot("28-unknown-skill")
    }

    @Test
    fun aTypedTokenThatNamesTwoSkillsAsksWhichOneInsteadOfTakingTheFirst() {
        waitForText("إيه اللي في دماغك")

        typeIntoField(0, "/تسوية-الحسابات اكتب")
        tapDesc("إرسال")

        waitForText("أكتر من مهارة اسمها")
        assertEquals("/تسوية-الحسابات اكتب", composerPlain())
        assertTrue(Graph.chat.messages.value.isEmpty())
        assertNull(Graph.chat.selectedSkill.value)
        shoot("29-ambiguous-skill")
    }
}
