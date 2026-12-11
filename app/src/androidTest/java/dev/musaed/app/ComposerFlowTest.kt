package dev.musaed.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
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
import java.io.File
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

    /**
     * These screens open a bottom sheet, and a sheet can leave Espresso waiting for an idle that
     * never arrives, so the whole class drives the Compose clock by hand: [awaitText] moves it
     * while it looks, and every wait returns immediately instead of blocking on an idle.
     */
    override val manualClock: Boolean get() = true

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

    /** Moves the clock while it looks, so a sheet animation finishes without an Espresso idle. */
    private fun awaitText(text: String, timeoutMs: Long = 20_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            compose.mainClock.advanceTimeBy(200)
            if (hasText(text)) return
            Thread.sleep(50)
        }
        throw AssertionError("text never appeared: $text")
    }

    /** Waits for the composer to be empty again, moving the clock while it looks. */
    private fun awaitEmptyComposer(timeoutMs: Long = 10_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            compose.mainClock.advanceTimeBy(200)
            if (composerText().isBlank()) return
            Thread.sleep(50)
        }
        throw AssertionError("the composer still holds: ${composerText()}")
    }

    private fun tapWhenShown(text: String) {
        awaitText(text)
        tap(text)
    }

    /**
     * A picture of what is on screen. A sheet is its own window, so there can be more than one
     * root; the last one is the window on top, which is the thing worth photographing.
     */
    private fun shoot(name: String) {
        compose.mainClock.advanceTimeBy(400)
        val roots = compose.onAllNodes(isRoot())
        val count = roots.fetchSemanticsNodes().size
        val node = if (count > 1) roots[count - 1] else roots[0]
        val bitmap = node.captureToImage().asAndroidBitmap()
        val dir = File(app.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun composerText(): String =
        compose.onAllNodes(hasSetTextAction())[0].fetchSemanticsNode()
            .config[SemanticsProperties.EditableText].text

    @Test
    fun theAddOnsPathFromTheComposerToASkillInPlay() {
        awaitText("إيه اللي في دماغك")
        shoot("20-chat-with-plus")

        // 1. "+" opens the sheet.
        tapDesc("قائمة الإضافة")
        awaitText("إرفاق أو إضافة ملفات")
        shoot("21-plus-sheet")

        // 2. The add-ons list, with the installed add-ons and their status.
        tapWhenShown("الإضافات")
        awaitText("أدوات المحاسبة")
        assertTrue(hasText("مفعّل · مهارتين"))
        shoot("22-installed-add-ons")

        // 3. That add-on's skills, each with a one-line description.
        tapWhenShown("أدوات المحاسبة")
        awaitText("تسوية الحسابات")
        assertTrue(hasText("مطابقة الأرصدة مع كشف البنك"))
        assertTrue(hasText("تحليل الفروق"))
        shoot("23-add-on-skills")

        // 4. Picking one returns to the chat with its token in the composer.
        tapWhenShown("تسوية الحسابات")
        awaitText("المهارة في الرسالة: تسوية الحسابات")
        assertEquals("/تسوية-الحسابات ", composerText())
        assertEquals("تسوية الحسابات", Graph.chat.selectedSkill.value?.name)
        shoot("24-skill-token-in-composer")

        // The skill in play is the one he picked, not the other add-on's skill of the same name.
        val prompt = Graph.chat.buildSystemPrompt()
        assertTrue(prompt.contains("١. افتح كشف البنك"))
        assertFalse(prompt.contains("١. ابدأ من ميزان المراجعة"))

        // 5. Clearing it takes the skill and the token away together.
        tapDesc("شيل المهارة")
        awaitEmptyComposer()
        assertNull(Graph.chat.selectedSkill.value)
        assertFalse(Graph.chat.buildSystemPrompt().contains("١. افتح كشف البنك"))
        shoot("25-skill-cleared")
    }

    @Test
    fun theOtherAddOnsSkillOfTheSameNameIsTheOneThatRuns() {
        awaitText("إيه اللي في دماغك")

        tapDesc("قائمة الإضافة")
        awaitText("إرفاق أو إضافة ملفات")
        tapWhenShown("الإضافات")
        tapWhenShown("أدوات المراجعة")

        awaitText("تسوية من ميزان المراجعة")
        tapWhenShown("تسوية الحسابات")

        awaitText("المهارة في الرسالة: تسوية الحسابات")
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
        awaitText("إيه اللي في دماغك")

        tapDesc("قائمة الإضافة")
        awaitText("إرفاق أو إضافة ملفات")
        tapWhenShown("الإضافات")
        awaitText("finance")
        assertTrue(hasText("مفعّل · مهارة واحدة"))
        shoot("26-plugin-in-the-list")

        tapWhenShown("finance")
        awaitText("reconciliation")
        assertTrue(hasText("Reconcile accounts against the subledger"))
        shoot("27-plugin-skills")

        tapWhenShown("reconciliation")
        awaitText("المهارة في الرسالة: reconciliation")
        assertEquals("/reconciliation ", composerText())

        // The body comes from the installed copy on disk, not from GitHub.
        assertTrue(
            Graph.chat.buildSystemPrompt()
                .contains("Reconcile GL balances against the subledger")
        )
    }

    @Test
    fun aSkillNameThatDoesNotExistIsSaidPlainlyAndNothingIsSent() {
        awaitText("إيه اللي في دماغك")

        typeIntoField(0, "/ghost اكتب حاجة")
        tapDesc("إرسال")

        awaitText("مفيش مهارة اسمها")
        // The message stays in the composer so it can be fixed, and nothing went to the model.
        assertEquals("/ghost اكتب حاجة", composerText())
        assertTrue(Graph.chat.messages.value.isEmpty())
        assertNull(Graph.chat.selectedSkill.value)
        shoot("28-unknown-skill")
    }

    @Test
    fun aTypedTokenThatNamesTwoSkillsAsksWhichOneInsteadOfTakingTheFirst() {
        awaitText("إيه اللي في دماغك")

        typeIntoField(0, "/تسوية-الحسابات اكتب")
        tapDesc("إرسال")

        awaitText("أكتر من مهارة اسمها")
        assertEquals("/تسوية-الحسابات اكتب", composerText())
        assertTrue(Graph.chat.messages.value.isEmpty())
        assertNull(Graph.chat.selectedSkill.value)
        shoot("29-ambiguous-skill")
    }
}
