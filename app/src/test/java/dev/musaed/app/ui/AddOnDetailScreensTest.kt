package dev.musaed.app.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.Attachment
import dev.musaed.app.data.AttachmentKind
import dev.musaed.app.data.extract.TextExtraction
import dev.musaed.app.data.composer.AddOnComponent
import dev.musaed.app.data.composer.ComponentConnector
import dev.musaed.app.data.composer.ComponentFile
import dev.musaed.app.data.composer.ComponentSkill
import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.ui.chat.Composer
import dev.musaed.app.ui.chat.ComposerSkillStatus
import dev.musaed.app.ui.composer.AddOnDetailScreen
import dev.musaed.app.ui.theme.MusaedTheme
import java.io.File
import kotlinx.coroutines.runBlocking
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
 * The plugin page Musaed now shows, driven on the JVM: the Finance add-on's overview with its
 * connectors and its eight skills, the reconciliation skill opened inside it, the Files tab with
 * the installed copy and one file's contents, and the composer carrying an uploaded statement
 * next to the picked skill. Each screen is also saved as a PNG, so it can be looked at.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-rSA-ldrtl-w411dp-h891dp-xxhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddOnDetailScreensTest {

    @get:Rule
    val compose = createComposeRule()

    /** The real shape of anthropics/knowledge-work-plugins' finance plugin, as the page shows it. */
    private val finance = AddOnComponent(
        id = "plugin:finance",
        name = "Finance",
        description = "Streamline finance and accounting workflows, from journal entries and " +
            "reconciliation to financial statements and variance analysis.",
        source = "anthropics/knowledge-work-plugins",
        kind = ComponentKind.PLUGIN,
        enabled = true,
        verified = true,
        version = "1.3.0",
        commit = "ac1fedc80c3113d3e2dee55b7c5a17ff887d0c25",
        skills = listOf(
            ComponentSkill("s1", "audit-support", "Support SOX 404 compliance with control testing.", "skills/audit-support/SKILL.md"),
            ComponentSkill("s2", "close-management", "Manage the month-end close process.", "skills/close-management/SKILL.md"),
            ComponentSkill("s3", "financial-statements", "Generate financial statements.", "skills/financial-statements/SKILL.md"),
            ComponentSkill("s4", "journal-entry-prep", "Prepare journal entries with proper debits and credits.", "skills/journal-entry-prep/SKILL.md"),
            ComponentSkill("s5", "journal-entry", "Prepare journal entries for month-end accruals.", "skills/journal-entry/SKILL.md"),
            ComponentSkill(
                "s6",
                "reconciliation",
                "Reconcile accounts by comparing GL balances to subledgers, bank statements, or " +
                    "third-party data. Use when performing bank reconciliations, GL-to-subledger recs, " +
                    "intercompany reconciliations, or identifying reconciling items.",
                "skills/reconciliation/SKILL.md"
            ),
            ComponentSkill("s7", "sox-testing", "Generate SOX sample selections and testing workpapers.", "skills/sox-testing/SKILL.md"),
            ComponentSkill("s8", "variance-analysis", "Decompose financial variances into drivers.", "skills/variance-analysis/SKILL.md")
        ),
        connectors = listOf(
            ComponentConnector("Snowflake", "snowflake.example.com", configured = false),
            ComponentConnector("Google Cloud BigQuery", "bigquery.googleapis.com", configured = false),
            ComponentConnector("Slack", "mcp.slack.com", configured = false)
        ),
        files = listOf(
            ComponentFile(".claude-plugin/plugin.json", 900),
            ComponentFile("skills/reconciliation/SKILL.md", 8_400),
            ComponentFile(".mcp.json", 1_200),
            ComponentFile("CONNECTORS.md", 2_100)
        )
    )

    private val skillBody = """
        # Reconciliation

        Important: This skill assists with reconciliation workflows but does not provide financial advice.

        ## Bank Reconciliation

        Compare the GL cash balance to the bank statement balance.

        Balance per bank statement:         ${'$'}XX,XXX
        Add: Deposits in transit            ${'$'}X,XXX
        Less: Outstanding checks           (${'$'}X,XXX)
        Adjusted bank balance:              ${'$'}XX,XXX
    """.trimIndent()

    private fun render(name: String, content: @Composable () -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        activity.setContent {
            MusaedTheme(darkTheme = false) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Top) {
                        content()
                    }
                }
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
        val metrics = activity.resources.displayMetrics
        val root: View = activity.window.decorView
        root.measure(
            View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
        shadowOf(Looper.getMainLooper()).idle()
        val bitmap = Bitmap.createBitmap(metrics.widthPixels, metrics.heightPixels, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val dir = File(System.getProperty("musaed.shots") ?: "build/screenshots").apply { mkdirs() }
        File(dir, "shot-$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        controller.pause().stop().destroy()
    }

    /** Overview: five skills, then the rest, then one skill opened showing what the model gets. */
    @Test
    fun theFinanceOverviewListsItsSkillsAndOpensReconciliation() {
        var picked: Pair<String, String>? = null
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                AddOnDetailScreen(
                    component = finance,
                    selectedSkillId = null,
                    onBack = {},
                    onSelectSkill = { component, skill -> picked = component.id to skill.id },
                    onManage = {},
                    onConnectors = {},
                    onAllSkills = {},
                    readFile = { skillBody }
                )
            }
        }
        compose.waitForIdle()

        // The header and the two tabs the Claude page carries.
        compose.onAllNodesWithText("Finance").onFirst().assertExists()
        compose.onNodeWithText("anthropics/knowledge-work-plugins").assertExists()
        compose.onNodeWithText("نظرة عامة").assertExists()
        compose.onNodeWithText("الملفات · 4").assertExists()

        // Connectors are listed, and say they are not connected rather than hiding.
        compose.onNodeWithText("الكونكتورز").assertExists()
        compose.onNodeWithText("Snowflake").assertExists()
        compose.onAllNodesWithText("مش متصل").onFirst().assertExists()

        // Five skills show first; the sixth is behind the toggle.
        compose.onNodeWithText("audit-support").assertExists()
        compose.onNodeWithText("journal-entry").assertExists()
        compose.onNodeWithText("عرض كل الـ 8 مهارات").performClick()
        compose.onNodeWithText("reconciliation").assertExists()

        // Opening it shows the full description and the file the instructions live in.
        compose.onNodeWithText("reconciliation").performClick()
        compose.onNodeWithText("skills/reconciliation/SKILL.md").assertExists()
        compose.onNodeWithText("استخدمها في المحادثة").performScrollTo().performClick()
        assertEquals("plugin:finance" to "s6", picked)
    }

    /** Files: what was installed, and the real contents of the reconciliation skill. */
    @Test
    fun theFilesTabShowsTheInstalledCopyAndOpensIt() {
        compose.setContent {
            MusaedTheme(darkTheme = false) {
                AddOnDetailScreen(
                    component = finance,
                    selectedSkillId = null,
                    onBack = {},
                    onSelectSkill = { _, _ -> },
                    onManage = {},
                    readFile = { path -> if (path == "skills/reconciliation/SKILL.md") skillBody else null }
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("الملفات · 4").performClick()
        compose.onNodeWithText("skills/reconciliation/SKILL.md").assertExists()
        compose.onNodeWithText("skills/reconciliation/SKILL.md").performClick()
        compose.waitForIdle()

        // The file's own text, not a placeholder.
        compose.onNodeWithText("/skills/reconciliation/SKILL.md").assertExists()
        compose.onNodeWithText("Balance per bank statement:         \$XX,XXX", substring = true).assertExists()
    }

    /** The composer after the upload: the file's chip with its kind, and the skill in the text. */
    @Test
    fun theComposerShowsTheUploadedStatementAndTheSkillToken() {
        runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val csv = File(context.cacheDir, "bank-statement-nov.csv")
        csv.writeText(
            "date,description,amount\n" +
                "2026-11-01,Opening balance,12500.00\n" +
                "2026-11-09,Supplier payment,-1450.75\n"
        )
        // Through the reader's own text path, the one a picked CSV goes through.
        val extracted = TextExtraction.extract(csv.readBytes(), "text/csv", csv.name)
        val attachment = Attachment(
            name = csv.name,
            mime = "text/csv",
            sizeBytes = csv.length(),
            kind = AttachmentKind.TEXT,
            text = extracted.text
        )
        assertEquals(AttachmentKind.TEXT, attachment.kind)
        assertTrue(attachment.text.contains("Supplier payment"))

        compose.setContent {
            MusaedTheme(darkTheme = false) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                    Composer(
                        value = "/reconciliation طابق كشف البنك مع دفتر الأستاذ",
                        busy = false,
                        modelLabel = "gpt-4o-mini",
                    effortLabel = "تفكير: افتراضي",
                    onEffort = {},
                        pending = listOf(attachment),
                        readingFiles = false,
                        selectedSkill = SelectedSkill("s6", "reconciliation", "Finance"),
                        skillAvailable = true,
                        skillToken = null,
                        pendingInsertion = null,
                        onInsertionConsumed = {},
                        onClearSkill = {},
                        onRemoveAttachment = {},
                        onValueChange = {},
                        onSend = {},
                        onStop = {},
                        onAttach = {},
                        onVoice = {},
                        onSkills = {},
                        onModels = {},
                        onProjects = {},
                        onAddMenu = {}
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("bank-statement-nov.csv").assertIsDisplayed()
        compose.onNodeWithText("CSV").assertIsDisplayed()
        compose.onNodeWithText("المهارة في المحادثة: reconciliation · Finance").assertExists()
        }
    }

    /** Pictures of the three states, so the work can be seen and not only asserted. */
    @Test
    fun savesThePluginPageScreenshots() {
        render("plugin-overview") {
            AddOnDetailScreen(
                component = finance,
                selectedSkillId = null,
                onBack = {},
                onSelectSkill = { _, _ -> },
                onManage = {},
                onConnectors = {},
                onAllSkills = {},
                readFile = { skillBody }
            )
        }
        render("plugin-files-open") {
            AddOnDetailScreen(
                component = finance,
                selectedSkillId = "s6",
                onBack = {},
                onSelectSkill = { _, _ -> },
                onManage = {},
                readFile = { skillBody },
                initialTab = 1,
                initialOpenFile = "skills/reconciliation/SKILL.md"
            )
        }
    }
}
