package dev.musaed.app

import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Adding, editing, reordering, enabling and deleting API keys through the settings screen. */
class KeysTest : AppUiTest() {

    override val startRoute: String get() = "settings"

    override fun onBeforeLaunch() {
        skipOnboarding()
    }

    @Test
    fun addAKeyThroughTheDialog() {
        waitForText("المفاتيح والموديل")
        tapDesc("ضيف مفتاح")
        waitForText("ضيف مفتاح API")

        // By label: the dialog gained a field (the price per million tokens), and the indexes
        // below it silently moved, so a key was typed into the model field and the test still
        // passed on the wrong thing.
        typeIntoLabelledField("الاسم", "مفتاحي الأول")
        typeIntoLabelledField("الرابط الأساسي", "https://api.openai.com/v1")
        typeIntoLabelledField("مفتاح API", "sk-instrumented-test")
        tap("حفظ")

        val keys = Graph.settings.settings.value.keys
        assertEquals(1, keys.size)
        assertEquals("مفتاحي الأول", keys[0].label)
        assertEquals("sk-instrumented-test", keys[0].apiKey)
        waitForText("مفتاحي الأول")
    }

    @Test
    fun editAKeyChangesTheModel() {
        seedKey(label = "الأساسي", model = "gpt-4o-mini")
        waitForText("المفاتيح والموديل")
        tapDesc("تعديل")
        waitForText("تعديل المفتاح")

        // The model is chosen from the app's own list, which is the path a person takes.
        tapDesc("اختَر الموديل")
        waitForText("اختَر الموديل")
        // The sheet's search is found by its own placeholder: the dialog's fields are still
        // composed behind it, so "the first field" and "the last field" are both guesses.
        val search = compose.onAllNodes(
            androidx.compose.ui.test.hasSetTextAction() and
                androidx.compose.ui.test.hasText("دوّر على موديل")
        )
        search[0].performTextInput("gpt-4o")
        // The search field now holds "gpt-4o" as well, so the row is the last node with that text.
        val rows = compose.onAllNodesWithText("gpt-4o", substring = false)
        awaitTrue(10_000) { rows.fetchSemanticsNodes().size >= 2 }
        rows[rows.fetchSemanticsNodes().size - 1].performClick()
        tap("حفظ")

        assertEquals("gpt-4o", Graph.settings.settings.value.keys[0].model)
    }

    @Test
    fun reorderKeysWithTheArrows() {
        seedKey(label = "الأول", model = "gpt-4o-mini")
        seedKey(label = "التاني", model = "gpt-4o")
        waitForText("المفاتيح والموديل")
        waitForText("التاني")
        assertEquals(listOf("الأول", "التاني"), Graph.settings.settings.value.keys.map { it.label })

        // The first card's up arrow is disabled; the second card's is the live one.
        compose.onAllNodesWithContentDescription("طلّع فوق")[1].performClick()
        compose.waitForIdle()

        assertEquals(listOf("التاني", "الأول"), Graph.settings.settings.value.keys.map { it.label })
    }

    @Test
    fun disableThenDeleteAKey() {
        val key = seedKey(label = "مؤقت")
        waitForText("المفاتيح والموديل")
        waitForText("مؤقت")

        // The first toggle on the screen belongs to the first key card.
        compose.onAllNodes(androidx.compose.ui.test.isToggleable())[0].performClick()
        compose.waitForIdle()
        assertFalse(Graph.settings.settings.value.keys.first { it.id == key.id }.enabled)

        tapDesc("حذف")
        assertTrue(Graph.settings.settings.value.keys.isEmpty())
        waitForText("مفيش مفاتيح")
    }
}
