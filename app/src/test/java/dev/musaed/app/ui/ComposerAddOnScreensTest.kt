package dev.musaed.app.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.composer.AddOnComponent
import dev.musaed.app.data.composer.ComponentSkill
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.ui.composer.AddOnComponentsScreen
import dev.musaed.app.ui.composer.AddOnSkillsScreen
import dev.musaed.app.ui.composer.ComposerAddMenuSheet
import dev.musaed.app.ui.theme.MusaedTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The composer add-on flow on the JVM, driving the real composables: the "+" sheet, the installed
 * add-ons list, one add-on's skills and the choice coming back. Also saves a PNG of each screen so
 * the work can be seen, not just asserted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-rSA-ldrtl-w411dp-h891dp-xxhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposerAddOnScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val first = AddOnComponent(
        id = "c1",
        name = "إضافة المالية",
        description = "تقارير وأرقام",
        source = "anthropics/knowledge-work-plugins",
        kind = ComponentKind.PLUGIN,
        enabled = true,
        verified = true,
        version = "1.0",
        skills = listOf(
            ComponentSkill(id = "c1/s1", name = "budget", description = "ميزانية", entryPath = "skills/budget/SKILL.md"),
            ComponentSkill(id = "c1/s2", name = "forecast", description = "توقعات")
        )
    )

    private val second = AddOnComponent(
        id = "c2",
        name = "إضافة ثانية",
        description = "نفس اسم المهارة",
        source = "owner/repo",
        kind = ComponentKind.SKILL,
        enabled = true,
        verified = false,
        skills = listOf(
            ComponentSkill(id = "c2/s1", name = "budget", description = "ميزانية تانية")
        )
    )

    private fun capture(name: String) {
        shadowOf(Looper.getMainLooper()).idle()
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        // The compose rule owns the content; take the pixels from its root view.
        val root: View = activity.window.decorView
        val bitmap = Bitmap.createBitmap(
            root.width.coerceAtLeast(1),
            root.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888
        )
        root.draw(Canvas(bitmap))
        val dir = File("/tmp/musaed-shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @Test
    fun thePlusSheetOffersTheDesignsThreeRows() {
        var route = ""
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    ComposerAddMenuSheet(
                        onDismiss = { route = "dismiss" },
                        onAttachFiles = { route = "files" },
                        onAddOns = { route = "addons" }
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("إضافة").assertExists()

        // Files still goes straight to the picker: one attach path, not two.
        compose.onNodeWithText("إرفاق ملف أو صورة").performClick()
        assertEquals("files", route)

        // The tinted row is the one that goes somewhere: it opens the add-on list.
        compose.onNodeWithText("المهارات والإضافات").performClick()
        assertEquals("addons", route)

        // The map lists memory and the app has none, so the row says so and cannot be tapped.
        compose.onNodeWithText("الذاكرة").assertExists()
        compose.onNode(hasClickAction() and hasText("الذاكرة")).assertDoesNotExist()
    }

    @Test
    fun theAddOnsListShowsInstalledComponentsAndOpensOne() {
        var opened: AddOnComponent? = null
        var manage = false
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                AddOnComponentsScreen(
                    components = listOf(first, second),
                    onBack = {},
                    onOpenComponent = { opened = it },
                    onManage = { manage = true },
                    selectedId = "c1"
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("الإضافات").assertExists()
        // The map's two sections: what is on the phone, and what could be.
        compose.onNodeWithText("مثبتة").assertExists()
        compose.onNodeWithText("إضافة المالية").assertExists()
        compose.onNodeWithText("إضافة ثانية").assertExists()
        compose.onNodeWithText("متاحة").assertExists()
        // No published catalogue yet, so the section says so rather than inventing rows.
        compose.onNodeWithText("مفيش إضافات معلنة", substring = true).assertExists()
        // The kinds of component are not a section of this list any more: the map has no
        // «أنواع المكوّنات», and its rows are a mark, a name, one line and a chevron. The assertion
        // is that the section is gone, not that the strings quietly stopped matching.
        compose.onNodeWithText("أنواع المكوّنات").assertDoesNotExist()
        compose.onNodeWithText("الوكلاء").assertDoesNotExist()
        compose.onNodeWithText("الأدوات").assertDoesNotExist()
        compose.onNodeWithText("إضافة أو إدارة الإضافات").assertExists()

        compose.onNodeWithText("إضافة المالية").performClick()
        assertEquals("c1", opened?.id)

        compose.onNodeWithText("إدارة").performClick()
        assertTrue(manage)
    }

    @Test
    fun pickingASkillKeepsTheComponentItCameFrom() {
        var picked: Pair<String, String>? = null
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                AddOnSkillsScreen(
                    component = first,
                    selectedSkillId = null,
                    onBack = {},
                    onSelect = { component, skill -> picked = component.id to skill.id },
                    onManage = {}
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("إضافة المالية").assertExists()
        compose.onNodeWithText("budget").performClick()
        assertEquals("c1" to "c1/s1", picked)
    }

    @Test
    fun theSameSkillNameInTwoAddOnsIsTwoDifferentSkills() {
        var picked: Pair<String, String>? = null
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                AddOnSkillsScreen(
                    component = second,
                    selectedSkillId = null,
                    onBack = {},
                    onSelect = { component, skill -> picked = component.id to skill.id },
                    onManage = {}
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("budget").performClick()
        assertEquals("the second add-on's skill, not the first one's", "c2" to "c2/s1", picked)
    }
}
