package dev.musaed.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import dev.musaed.app.data.Conversation
import dev.musaed.app.ui.theme.MusaedTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The drawer itself: every destination row, the search box, opening a conversation and the delete
 * confirmation. Drawn with the real composable, the same one MainActivity puts behind the menu.
 */
class DrawerContentTest {

    @get:Rule
    val compose = createComposeRule()

    private val opened = mutableListOf<String>()
    private val deleted = mutableListOf<String>()

    private fun show() {
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                DrawerContent(
                    conversations = listOf(
                        Conversation(id = "c1", title = "محادثة أولى"),
                        Conversation(id = "c2", title = "محادثة تانية")
                    ),
                    currentId = "c1",
                    onNewChat = { opened += "new" },
                    onOpenChat = { opened += "open:$it" },
                    onDeleteChat = { deleted += it },
                    onNavigate = { opened += "nav:$it" },
                    onAccount = { opened += "account" }
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun everyDestinationRowNavigates() {
        show()

        compose.onNodeWithText("محادثة جديدة").performClick()
        assertEquals("new", opened.last())

        for ((label, route) in listOf(
            "المشاريع" to "projects",
            "الملفات" to "files",
            "المخرجات" to "artifacts",
            "استكشف (بيتا)" to "explore",
            "الإضافات" to "addons",
            "استيراد من GitHub" to "extensions-import",
            "مكتبة المكوّنات" to "extensions",
            "المهارات" to "skills"
        )) {
            compose.onNodeWithText(label).performClick()
            assertEquals("nav:$route", opened.last())
        }

        // The row's text is "على الجهاز · مجاناً", so an exact match finds nothing.
        compose.onNodeWithText("على الجهاز", substring = true).performClick()
        assertEquals("account", opened.last())
    }

    @Test
    fun searchFiltersAndAConversationOpensAndDeletes() {
        show()

        compose.onAllNodes(hasSetTextAction())[0].performTextInput("تانية")
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithText("محادثة تانية").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("محادثة أولى").fetchSemanticsNodes().size)

        // The semantics tree goes to logcat before the click: this test has failed since it was
        // written with an empty `opened`, and the tree is what says whether the row carries the
        // click action, whether the label is its own node, and where the bounds are.
        compose.onRoot().printToLog("DrawerTree")
        compose.onNodeWithText("محادثة تانية").performClick()
        assertEquals("open:c2 after clicking the row; opened=$opened", "open:c2", opened.last())

        compose.onNodeWithContentDescription("حذف المحادثة", substring = true).performClick()
        compose.onNodeWithText("تحذف المحادثة؟").assertExists()
        compose.onNodeWithText("احذف").performClick()
        assertEquals(listOf("c2"), deleted)
    }
}
