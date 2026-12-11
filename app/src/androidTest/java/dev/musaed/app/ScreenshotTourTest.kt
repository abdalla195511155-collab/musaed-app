package dev.musaed.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import dev.musaed.app.data.AddOn
import dev.musaed.app.data.AddOnKind
import dev.musaed.app.data.AddOnSkill
import dev.musaed.app.data.ArtifactKind
import java.io.File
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

    private fun shoot(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = File(app.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @Test
    fun walkEveryScreen() {
        waitForText("إيه اللي في دماغك")
        shoot("01-chat-home")

        openDrawer()
        shoot("02-drawer")
        tap("المشاريع")
        shoot("03-projects")
        tap("مشروع العرض")
        shoot("04-project-detail")
        back()
        back()

        drawer("المخرجات")
        shoot("05-artifacts")
        back()

        drawer("الإضافات")
        shoot("06-addons")
        tap("إضافة العرض")
        shoot("07-addon-detail")
        back()
        back()

        drawer("المهارات")
        shoot("08-skills")
        back()

        drawer("استكشف (بيتا)")
        shoot("09-explore")
        back()
        compose.waitForIdle()

        openSettings()
        shoot("10-settings")
        tap("الكونكتورز")
        shoot("11-connectors")
        back()
        back()

        Graph.settings.update { it.copy(themeMode = "dark") }
        compose.waitForIdle()
        shoot("12-chat-dark")
    }
}
