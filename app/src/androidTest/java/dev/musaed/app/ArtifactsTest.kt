package dev.musaed.app

import dev.musaed.app.data.ArtifactKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The artifacts list, its four filters, the viewer, copy and delete. */
class ArtifactsTest : AppUiTest() {

    override val startRoute: String get() = "artifacts"

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
        Graph.artifacts.save("script.py", ArtifactKind.CODE, "print('hello')\n", language = "python")
            ?: throw AssertionError("Expected output fixture 1 to be saved before launching the artifacts screen")
        Graph.artifacts.save("تقرير.md", ArtifactKind.DOCUMENT, "# تقرير\nنص التقرير\n")
            ?: throw AssertionError("Expected output fixture 2 to be saved before launching the artifacts screen")
        Graph.artifacts.save("صورة.txt", ArtifactKind.IMAGE, "fake image bytes")
            ?: throw AssertionError("Expected output fixture 3 to be saved before launching the artifacts screen")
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
        // Deleting asks first, and the question has to really appear. The viewer branch returns
        // early, and the dialog used to be composed below that return, so it never showed: the tap
        // on حذف set the pending item and nothing happened. Waiting only for "احذف" somewhere on
        // the screen would not catch that, so this waits for the dialog's own title and then for
        // the row to be gone.
        waitForText("تحذف المخرج؟")
        tapExact("احذف")
        waitGone("نص التقرير")
        waitGone("تقرير.md")
        assertEquals(2, Graph.artifacts.artifacts.value.size)
        assertTrue(Graph.artifacts.artifacts.value.none { it.name == "تقرير.md" })

        // Deleting from the list itself, the same confirmation.
        tapDesc("حذف")
        waitForText("تحذف المخرج؟")
        tapExact("احذف")
        assertEquals(1, Graph.artifacts.artifacts.value.size)
    }
}
