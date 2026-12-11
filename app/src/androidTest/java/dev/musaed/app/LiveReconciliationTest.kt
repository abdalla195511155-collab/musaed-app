package dev.musaed.app

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatStatus
import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The live proof: a real key typed on the real add-key screen, the finance plugin imported from
 * github.com over the real network, a workbook attached from the device's Downloads, one turn
 * sent, and the streamed answer waited for by watching the app's own state.
 *
 * It skips, not fails, when no key is handed to the runner, so an ordinary run of the gate stays
 * green: the workflow maps a repository secret to the `musaedApiKey` runner argument.
 *
 * The skill is invoked by typing its `/reconciliation` token, which is the app's own documented
 * way to call a skill from the keyboard: the composer shows "المهارة في الرسالة: reconciliation"
 * and the send path loads that plugin's SKILL.md from the installed copy. The picker screens are
 * covered by ComposerAddOnsFlowTest and ComposerScreensTest.
 */
class LiveReconciliationTest : AppUiTest() {

    private val apiKey: String? by lazy {
        InstrumentationRegistry.getArguments().getString("musaedApiKey")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private val arg = { name: String, fallback: String ->
        InstrumentationRegistry.getArguments().getString(name)?.trim()
            ?.takeIf { it.isNotEmpty() } ?: fallback
    }

    /** The endpoint and model the supplied key belongs to; the workflow can override both. */
    private val baseUrl: String get() = arg("musaedBaseUrl", "https://integrate.api.nvidia.com/v1")
    private val model: String get() = arg("musaedModel", "nvidia/nemotron-3.5-lightning-30b-a3b")

    // The chat is the real start; settings is reached the way a person reaches it, through the
    // drawer and the account row, so back from settings returns to the chat instead of closing
    // the app (starting on settings made back() kill the activity).
    override val startRoute: String? get() = null

    // The composer, the import screen and the picker all keep animations that Espresso's idle
    // check never sees settle on this emulator, so the clock is the test's.
    override val manualClock: Boolean get() = true

    override fun onBeforeLaunch() {
        skipOnboarding()
    }

    @Test
    fun aLiveTurnThroughTheImportedFinancePlugin() {
        assumeTrue("no musaedApiKey was passed to the runner", apiKey != null)
        val key = apiKey!!

        // 1. The real add-key screen, typed into like a person would.
        step("open settings")
        openSettings()
        tapDesc("ضيف مفتاح")
        waitForText("مفتاح API")
        typeIntoDialogField(0, "مفتاح التجربة")
        typeIntoDialogField(1, baseUrl)
        typeIntoDialogField(2, model)
        typeIntoDialogField(3, key)
        tap("حفظ")
        awaitTrue(30_000) { Graph.settings.settings.value.enabledKeys.any { it.apiKey == key } }

        // 2. The finance plugin, imported from github.com over the real network.
        // Settings is a full screen with a back arrow, not the drawer: back to the chat first.
        back()
        step("import screen")
        drawer("استيراد من GitHub")
        waitForText("github.com/owner/repo")
        typeIntoField(0, "https://github.com/anthropics/knowledge-work-plugins/tree/main/finance")
        step("scan the repository")
        tap("افحص")
        waitForText("تثبيت", 240_000)
        tap("تثبيت")
        awaitTrue(150_000) { Graph.extensions.records.value.any { it.name == "finance" } }

        // 3. Back to the chat with the workbook attached from Downloads, and the skill named.
        step("back to the chat")
        drawer("محادثة جديدة")
        waitForText("إيه اللي في دماغك")
        step("open the file picker")
        tapDesc("مرفق")
        pickWorkbookFromDownloads()
        // The attachment chip carries its own remove action, so it is on screen only once the
        // workbook really is attached.
        var attached = false
        val attachDeadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < attachDeadline && !attached) {
            compose.mainClock.advanceTimeBy(200)
            attached = hasDesc("شيل المرفق")
            if (!attached) Thread.sleep(200)
        }
        assertTrue("the workbook has to be attached to the message", attached)

        typeIntoField(0, "/reconciliation طابق كشف البنك في الملف ده")
        waitForText("المهارة في الرسالة: reconciliation", 20_000)
        step("send the turn")
        tapDesc("إرسال")

        // 4. The answer, waited for by watching the app stop streaming. Not a sleep.
        awaitTrue(180_000) {
            val messages = Graph.chat.messages.value
            messages.isNotEmpty() &&
                messages.none { it.streaming } &&
                Graph.chat.status.value is ChatStatus.Idle
        }
        val answer = Graph.chat.messages.value.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }
        assertNotNull("the model has to answer", answer)
        assertTrue(
            "the answer must have text, got: ${answer?.content?.take(80)}",
            (answer?.content ?: "").isNotBlank()
        )

        // 5. A device screenshot of the answer, saved where the workflow pulls from.
        shoot("live-reconciliation-answer")

        // 6. Whatever the turn wrote as an artifact, copied out so it can be pulled with adb.
        exportArtifacts()
    }

    /** The system file picker is a different app: only the device UI can reach it. */
    private fun step(name: String) = Log.i("MusaedLive", "step: $name")

    private fun pickWorkbookFromDownloads() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val name = "musaed-reconcile.xlsx"
        step("picker: waiting for $name")
        // The picker opens on Recents; the pushed file is there, and in Downloads.
        if (!device.wait(Until.hasObject(By.textContains(name)), 20_000)) {
            val downloads = device.findObject(By.text("Downloads"))
                ?: device.findObject(By.descContains("Show roots"))
            downloads?.click()
            device.wait(Until.hasObject(By.textContains(name)), 20_000)
        }
        val file = device.findObject(By.textContains(name))
        assertNotNull("the workbook has to be offered by the picker", file)
        file.click()
        // The picker is another app: wait until the app is in front again before touching
        // Compose again, or the next query lands while a different window has focus.
        val back = device.wait(Until.hasObject(By.pkg("dev.musaed.app")), 20_000)
        step("picker: closed, app in front = $back")
    }

    private fun exportArtifacts() {
        val source = File(app.filesDir, "artifacts")
        val target = File(app.getExternalFilesDir(null), "exports").apply { mkdirs() }
        source.listFiles()?.filter { it.isFile }?.forEach { file ->
            runCatching { file.copyTo(File(target, file.name), overwrite = true) }
        }
    }
}
