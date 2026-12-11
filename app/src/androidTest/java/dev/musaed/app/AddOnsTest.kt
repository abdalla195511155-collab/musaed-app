package dev.musaed.app

import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.performClick
import dev.musaed.app.data.AddOn
import dev.musaed.app.data.AddOnKind
import dev.musaed.app.data.AddOnSkill
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** An installed add-on: its row, detail screen, switches and buttons, plus the install dialog. */
class AddOnsTest : AppUiTest() {

    override val startRoute: String get() = "addons"

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
        Graph.addOns.install(
            AddOn(
                id = "addon-test",
                kind = AddOnKind.SKILL,
                name = "إضافة تجريبية",
                description = "وصف الإضافة",
                source = "owner/repo",
                verified = true,
                version = "1.0",
                enabled = true,
                endpoint = "https://mcp.example.com/mcp",
                commit = "abc1234",
                skills = listOf(AddOnSkill(name = "مهارة الإضافة", description = "وصف المهارة", body = "نص المهارة الكامل"))
            )
        )
    }

    @Test
    fun addOnDetailEveryControl() {
        waitForText("إضافة تجريبية")
        tap("إضافة تجريبية")

        waitForText("مفعّلة")
        compose.onAllNodes(isToggleable())[0].performClick()
        compose.waitForIdle()
        assertFalse(Graph.addOns.addOns.value.first().enabled)

        // Asking GitHub about the pinned commit: either answer is a real state, but the button
        // must come back out of "checking" and the screen must stay usable.
        tap("تحقق من التحديثات")
        compose.waitUntil(40_000) { !hasText("بيسأل GitHub") }

        tap("صلاحيات أدوات الكونكتور")
        waitForText("ضيف كونكتور")
        back()

        tap("إزالة الإضافة")
        assertTrue(Graph.addOns.addOns.value.isEmpty())
        waitForDesc("ضيف إضافة")
    }

    @Test
    fun installDialogOpensTakesInputAndCancels() {
        tapDesc("ضيف إضافة")
        waitForText("owner/repo")
        typeIntoDialogField(0, "owner/repo")
        tapExact("معاينة")
        // The preview goes to GitHub; whatever comes back, the dialog stays under our control.
        compose.waitForIdle()
        tapExact("إلغاء")
        waitForDesc("ضيف إضافة")
    }
}
