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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.Attachment
import dev.musaed.app.data.AttachmentKind
import dev.musaed.app.data.composer.AddOnComponent
import dev.musaed.app.data.composer.ComponentSkill
import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.ui.composer.AddOnComponentsScreen
import dev.musaed.app.ui.chat.Composer
import dev.musaed.app.ui.chat.ComposerSkillStatus
import dev.musaed.app.ui.composer.AddOnSkillsScreen
import dev.musaed.app.ui.composer.ComposerAddMenuContent
import dev.musaed.app.ui.theme.MusaedTheme
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the composer add-on screens and saves a PNG of each. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-rSA-ldrtl-w411dp-h891dp-xxhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposerScreensShotTest {

    private val finance = AddOnComponent(
        id = "c1",
        name = "المالية",
        description = "تقارير وميزانيات وتوقعات من anthropics/knowledge-work-plugins",
        source = "anthropics/knowledge-work-plugins",
        kind = ComponentKind.PLUGIN,
        enabled = true,
        verified = true,
        version = "1.2.0",
        commit = "6f8ce9f",
        skills = listOf(
            ComponentSkill("c1/s1", "budget", "ميزانية ربع سنوية", "skills/budget/SKILL.md"),
            ComponentSkill("c1/s2", "forecast", "توقعات التدفق النقدي", "skills/forecast/SKILL.md"),
            ComponentSkill("c1/s3", "close-books", "إقفال الشهر", "skills/close-books/SKILL.md")
        )
    )

    private val other = AddOnComponent(
        id = "c2",
        name = "مهارة مسودة",
        description = "مهارة واحدة من ريبو تاني",
        source = "owner/repo",
        kind = ComponentKind.SKILL,
        enabled = true,
        verified = false,
        skills = listOf(ComponentSkill("c2/s1", "outline", "مخطط مقال", "SKILL.md"))
    )


    /** The composer carrying a picked skill: the token in the text and the line that says so. */
    @Test
    fun composerWithSkillToken() {
        val skill = SelectedSkill(id = "addon:c1:budget", name = "budget", componentName = "المالية")
        render("composer-skill-token") {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                Composer(
                    value = "/budget اعمل ميزانية للربع الجاي",
                    busy = false,
                    modelLabel = "gpt-4.1",
                    pending = emptyList(),
                    readingFiles = false,
                    selectedSkill = skill,
                    skillAvailable = true,
                    skillToken = ComposerSkillStatus(
                        token = "budget",
                        name = "budget",
                        available = true
                    ),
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

    /** The composer with both the picked skill and an uploaded statement on it. */
    @Test
    fun composerWithSkillTokenAndFile() {
        val skill = SelectedSkill(id = "plugin:finance:skills/reconciliation/SKILL.md", name = "reconciliation", componentName = "Finance")
        val statement = Attachment(
            name = "bank-statement-nov.csv",
            mime = "text/csv",
            sizeBytes = 1_240,
            kind = AttachmentKind.TEXT,
            text = "date,description,amount\n2026-11-09,Supplier payment,-1450.75\n"
        )
        render("composer-skill-and-file") {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                Composer(
                    value = "/reconciliation طابق كشف البنك مع دفتر الأستاذ لشهر نوفمبر",
                    busy = false,
                    modelLabel = "gpt-4o-mini",
                    pending = listOf(statement),
                    readingFiles = false,
                    selectedSkill = skill,
                    skillAvailable = true,
                    skillToken = ComposerSkillStatus(token = "reconciliation", name = "reconciliation", available = true),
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

    private fun render(name: String, content: @Composable () -> Unit) {
        ApplicationProvider.getApplicationContext<Application>()
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            // The app opens dark now, so a shot of a screen has to be taken on that ground.
            MusaedTheme(darkTheme = true) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    content()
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
        // A path that exists on a CI runner too: the screenshots are uploaded from build/.
        val dir = File(System.getProperty("musaed.shots") ?: "build/screenshots").apply { mkdirs() }
        File(dir, "shot-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun plusSheet() = render("composer-plus-sheet") {
        // The sheet body in a sheet-shaped surface: a real ModalBottomSheet opens its own window,
        // which a decor-view capture cannot see.
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                ComposerAddMenuContent(onAttachFiles = {}, onAddOns = {})
            }
        }
    }

    @Test
    fun approvalCard() = render("approval-card") {
        // The card where a person decides whether something may write to their files: a sentence
        // about what will happen, the files, then the three choices.
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center) {
            dev.musaed.app.ui.chat.ToolApprovalCard(
                approval = dev.musaed.app.data.ToolApproval(
                    id = "call-1",
                    server = "musaed",
                    tool = "reconcile_files",
                    argumentsJson = """{"bank_file":"كشف البنك يناير 2026.xlsx","ledger_file":"دفتر الأستاذ.xlsx"}""",
                    changeNote = "هيقرا الملفين ويكتب ملف الفروقات."
                ),
                onAllowOnce = {},
                onAlways = {},
                onDeny = {}
            )
        }
    }

    @Test
    fun addOnsSheet() = render("composer-addons-sheet") {
        // The sheet's body in a sheet-shaped surface: a real ModalBottomSheet opens its own window,
        // which a decor-view capture cannot see.
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                dev.musaed.app.ui.composer.AddOnComponentsContent(
                    components = listOf(finance, other),
                    selectedId = finance.id,
                    onOpenComponent = {},
                    onManage = {},
                    modifier = Modifier.fillMaxWidth(),
                    sheet = true,
                    onBack = {}
                )
            }
        }
    }

    @Test
    fun addOnsList() = render("composer-addons-list") {
        AddOnComponentsScreen(
            components = listOf(finance, other),
            onBack = {},
            onOpenComponent = {},
            onManage = {}
        )
    }

    @Test
    fun addOnSkills() = render("composer-addon-skills") {
        AddOnSkillsScreen(
            component = finance,
            selectedSkillId = "c1/s2",
            onBack = {},
            onSelect = { _, _ -> },
            onManage = {}
        )
    }
}
