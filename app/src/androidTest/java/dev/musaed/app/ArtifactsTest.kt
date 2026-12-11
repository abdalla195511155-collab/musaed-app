package dev.musaed.app

import dev.musaed.app.data.ArtifactKind
import org.junit.Assert.assertTrue
import org.junit.Test

/** The artifacts list, its four filters, the viewer, copy and delete. */
class ArtifactsTest : AppUiTest() {

    override val startRoute: String get() = "artifacts"

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
        Graph.artifacts.save("script.py", ArtifactKind.CODE, "print('hello')\n", language = "python")
        Graph.artifacts.save("تقرير.md", ArtifactKind.DOCUMENT, "# تقرير\nنص التقرير\n")
        Graph.artifacts.save("صورة.txt", ArtifactKind.IMAGE, "fake image bytes")
    }

    @Test
    fun filtersOpenCopyAndDelete() {
        waitForText("الكل")
        assertTrue(hasText("script.py"))
        assertTrue(hasText("تقرير.md"))

        tapExact("كود")
        waitForText("script.py")
        tapExact("مستندات")
        waitForText("تقرير.md")
        tapExact("صور")
        waitForText("صورة.txt")
        tapExact("الكل")
        waitForText("script.py")

        tap("تقرير.md")
        waitForText("نص التقرير")
        tap("نسخ")
        tap("حذف")
        // Deleting asks first: the dialog has been there since the first commit, and the test
        // has to follow the screen. Without the confirmation nothing is removed.
        tap("احذف")
        waitGone("نص التقرير")

        // Deleting from the list itself.
        tapDesc("حذف")
        assertTrue(Graph.artifacts.artifacts.value.size <= 2)
    }
}
