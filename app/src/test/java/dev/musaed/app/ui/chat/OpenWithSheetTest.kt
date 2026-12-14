package dev.musaed.app.ui.chat

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.Artifact
import dev.musaed.app.data.ArtifactKind
import dev.musaed.app.ui.theme.MusaedTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The open-with sheet as the device would draw it, with the list of viewers handed in: what the
 * sheet shows for a phone with two of the design's four, and for one that has none.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-rSA-ldrtl-w411dp-h891dp-xxhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpenWithSheetTest {

    @get:Rule
    val compose = createComposeRule()

    private val artifact = Artifact(
        id = "a1",
        name = "تقرير المطابقة يناير 2026.xlsx",
        kind = ArtifactKind.DOCUMENT,
        mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        sizeBytes = 24_576
    )

    @Test
    fun theSheetListsWhatThePhoneHasAndMarksTheBestOne() {
        var opened: String? = null
        var other = false
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    OpenWithContent(
                        artifact = artifact,
                        viewers = listOf(
                            Viewer("com.google.android.apps.docs", "Drive"),
                            Viewer("com.microsoft.office.excel", "Excel")
                        ),
                        onOpenWith = { opened = it.packageName },
                        onOtherApp = { other = true }
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("فتح باستخدام").assertExists()
        compose.onNodeWithText("تقرير المطابقة يناير 2026.xlsx · XLSX").assertExists()
        // The brand's own name, not whatever the device translated it to.
        compose.onNodeWithText("Microsoft Excel").assertExists()
        compose.onNodeWithText("Drive").assertExists()
        // One badge, on the row the rank puts first.
        compose.onNodeWithText("الأفضل").assertExists()
        compose.onNodeWithText("صلاحية قراءة مؤقتة للملف — بيتقفل بعد الفتح").assertExists()

        compose.onNodeWithText("Microsoft Excel").performClick()
        assertEquals("com.microsoft.office.excel", opened)

        compose.onNodeWithText("فتح باستخدام تطبيق آخر").performClick()
        assertEquals(true, other)
    }

    @Test
    fun aPhoneWithNothingThatOpensItSaysSoAndStillOffersTheChooser() {
        var other = false
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    OpenWithContent(
                        artifact = artifact,
                        viewers = emptyList(),
                        onOpenWith = {},
                        onOtherApp = { other = true }
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("مفيش تطبيق على الجهاز قال إنه بيفتح النوع ده", substring = true).assertExists()
        compose.onNodeWithText("الأفضل").assertDoesNotExist()
        compose.onNodeWithText("فتح باستخدام تطبيق آخر").performClick()
        assertEquals(true, other)
    }
}
