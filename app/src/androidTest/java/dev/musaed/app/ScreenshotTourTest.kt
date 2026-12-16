package dev.musaed.app

import dev.musaed.app.data.AddOn
import dev.musaed.app.data.AddOnKind
import dev.musaed.app.data.AddOnSkill
import dev.musaed.app.data.ArtifactKind
import org.junit.Test

/**
 * Walks the app and saves a PNG of each screen to the device, so the CI run leaves pictures of
 * what the tests actually saw, not only pass/fail lines.
 */
class ScreenshotTourTest : AppUiTest() {

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey(label = "OpenAI أساسي")
        Graph.projects.create("مشروع العرض", "كل الردود بالعربي")
        Graph.artifacts.save("مثال.py", ArtifactKind.CODE, "print('hi')\n", language = "python")
            ?: throw AssertionError("Expected the مثال.py test fixture to be saved")
        Graph.addOns.install(
            AddOn(
                id = "tour-addon",
                kind = AddOnKind.SKILL,
                name = "إضافة العرض",
                description = "وصف قصير",
                source = "owner/repo",
                verified = true,
                version = "1.0",
                skills = listOf(AddOnSkill(name = "مهارة العرض", description = "وصف", body = "نص"))
            )
        )
    }

    /**
     * A drawer row is not a navigation guarantee: if the click is swallowed the app stays where it
     * was, the tour photographs the wrong screen, and the next system back finishes the activity
     * instead of popping. Every move is checked before the picture is taken.
     */
    private fun goTo(label: String) {
        drawer(label)
        waitGone(CHAT_PLACEHOLDER)
    }

    private fun backToChat() {
        back()
        waitForText(CHAT_PLACEHOLDER)
    }

    @Test
    fun walkEveryScreen() {
        waitForText(CHAT_PLACEHOLDER)
        shoot("01-chat-home")

        openDrawer()
        shoot("02-drawer")
        tap("المشاريع")
        waitGone(CHAT_PLACEHOLDER)
        shoot("03-projects")
        tap("مشروع العرض")
        waitForText("تعليمات المشروع")
        shoot("04-project-detail")
        back()
        waitForText("مشروع العرض")
        backToChat()

        goTo("المخرجات")
        shoot("05-artifacts")
        backToChat()

        goTo("الإضافات")
        shoot("06-addons")
        tap("إضافة العرض")
        waitForText("مهارة العرض")
        shoot("07-addon-detail")
        back()
        backToChat()

        goTo("المهارات")
        shoot("08-skills")
        backToChat()

        goTo("استكشف (بيتا)")
        shoot("09-explore")
        backToChat()

        openSettings()
        shoot("10-settings")
        tap("الكونكتورز")
        waitForText("ضيف كونكتور")
        shoot("11-connectors")
        back()
        backToChat()

        Graph.settings.update { it.copy(themeMode = "dark") }
        compose.waitForIdle()
        shoot("12-chat-dark")
    }

    private companion object {
        /** The chat's empty state: only the chat screen has it, so it says where the app is. */
        const val CHAT_PLACEHOLDER = "إيه اللي في دماغك"
    }
}
