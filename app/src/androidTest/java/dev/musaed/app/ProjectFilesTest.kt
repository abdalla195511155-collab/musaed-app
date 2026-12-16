package dev.musaed.app

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.musaed.app.testing.TestFilesProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A project holds files, and a set of those files can be sent to the chat from the Files screen.
 *
 * The two things this has to prove, because neither is visible from the store: that a file added
 * from the project's own screen is listed on that project (not only filed in an index), and that
 * a ticked set actually arrives in the chat as attachments rather than as a number in a header.
 */
class ProjectFilesTest : AppUiTest() {

    override val startRoute: String get() = "projects"

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
        TestFilesProvider.reset()
    }

    /** Real fixtures from the test APK, so the chips in the picture are files the app can read. */
    private fun asset(name: String): ByteArray =
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).readBytes()

    private fun createProjectAndOpenIt(name: String): String {
        waitForText("مفيش مشاريع لسه")
        tapDesc("مشروع جديد")
        waitForText("اسم المشروع")
        typeIntoDialogField(0, name)
        tapExact("إنشاء")
        // Creating a project opens it, so the project's own screen is where we land.
        waitForText("تعليمات المشروع")
        return Graph.projects.projects.value.first { it.name == name }.id
    }

    private fun addFilesToProject(projectId: String, vararg files: Pair<String, ByteArray>) {
        val uris = files.map { (name, bytes) ->
            TestFilesProvider.publish(name, name, mimeOf(name), bytes)
        }
        runBlocking { Graph.ingest.ingestAll(app, uris, projectId = projectId) }
    }

    private fun mimeOf(name: String): String = when (name.substringAfterLast('.')) {
        "pdf" -> "application/pdf"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        else -> "application/octet-stream"
    }

    /**
     * A row is a card, and a tap on the card's own text does not always reach the card's click
     * handler, so the tap is sent to the screen where the text actually is.
     */
    private fun tapRowText(text: String) {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val node = device.wait(Until.findObject(By.text(text)), 10_000)
            ?: throw AssertionError("no row showing «$text»")
        node.click()
        settle()
    }

    @Test
    fun filesFiledInAProjectAreListedThereAndASetOfThemReachesTheChat() {
        val projectId = createProjectAndOpenIt("مشروع الفواتير")
        waitForText("ملفات المشروع (0)")

        addFilesToProject(
            projectId,
            "كشف الحساب.pdf" to asset("statement-august-september-2026.pdf"),
            "الدفتر.xlsx" to asset("gl-september-2026.xlsx")
        )

        // The project screen lists what the project's picker filed, by the name the user sees.
        waitForText("ملفات المشروع (2)")
        waitForText("كشف الحساب")
        waitForText("الدفتر")
        assertEquals(2, Graph.fileRecords.inProject(projectId).size)
        shoot("01-project-with-files")

        // The set is picked on the Files screen, where every file of the app is listed. The
        // project screen is a screen of its own with a back arrow and no drawer, so the way out is
        // back to the project list and back to the chat, which is where the drawer lives.
        back()
        back()
        drawer("الملفات")
        waitForText("ملفاتك")
        tapExact("اختار")
        waitForText("مختار · 0")
        tapRowText("كشف الحساب")
        waitForText("مختار · 1")
        tapRowText("الدفتر")
        waitForText("ابعتهم للشات · 2")
        shoot("02-set-picked")

        tapExact("ابعتهم للشات · 2")

        // And the chat holds the two files, not a count of them.
        waitForText("إيه اللي في دماغك")
        waitForText("كشف الحساب")
        waitForText("الدفتر")
        shoot("03-set-in-the-composer")
    }

    @Test
    fun aSetSentWithASkillOpensTheSkillSheetOnTheFilesAlreadyAttached() {
        val projectId = createProjectAndOpenIt("مشروع التقارير")
        addFilesToProject(projectId, "كشف الحساب.pdf" to asset("statement-august-september-2026.pdf"))
        waitForText("ملفات المشروع (1)")

        back()
        back()
        drawer("الملفات")
        waitForText("ملفاتك")
        tapExact("اختار")
        tapRowText("كشف الحساب")
        waitForText("ابعتهم للشات · 1")
        tapExact("مع مهارة")

        // The sheet is the point: the files are already in the message, and the skill is chosen
        // for them rather than the other way round.
        waitForText("المهارات")
        assertTrue(
            "the files have to be attached before the sheet asks for a skill",
            hasText("كشف الحساب")
        )
        shoot("04-set-with-skill-sheet")
    }
}
