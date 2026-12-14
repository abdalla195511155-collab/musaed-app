package dev.musaed.app.ui.chat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.ui.text.font.FontWeight
import dev.musaed.app.data.reconcile.ReconcilePreview
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import dev.musaed.app.ui.forText
import dev.musaed.app.ui.heldTogether
import dev.musaed.app.ui.titleForDisplay
import dev.musaed.app.ui.withNamesHeld
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import android.content.Intent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.Attachment
import dev.musaed.app.data.AttachmentKind
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatStatus
import dev.musaed.app.data.ErrorText
import dev.musaed.app.data.ToolApproval
import dev.musaed.app.data.composer.AddOnComponent
import dev.musaed.app.data.composer.AddOnComponents
import dev.musaed.app.data.composer.ComponentSkill
import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.ui.composer.ComposerAddMenuSheet
import dev.musaed.app.ui.composer.ComposerAddOnsSheet
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatHomeScreen(
    viewModel: ChatViewModel,
    userName: String,
    onOpenDrawer: () -> Unit,
    onOpenSettings: () -> Unit,
    /** The add-ons the sheet lists, and the way to put one's skill in the composer. */
    components: List<AddOnComponent> = emptyList(),
    onSelectAddOnSkill: (AddOnComponent, ComponentSkill) -> Unit = { _, _ -> },
    onManageAddOns: () -> Unit = {}
) {
    val messages by viewModel.messages.collectAsState()
    val status by viewModel.status.collectAsState()
    val progress by viewModel.progress.collectAsState()
    val conversationsDamage by viewModel.conversationsDamaged.collectAsState()
    val input by viewModel.input.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val pending by viewModel.pending.collectAsState()
    val readingFiles by viewModel.readingFiles.collectAsState()
    val approval by viewModel.approval.collectAsState()
    val projects by viewModel.projects.collectAsState()
    val conversations by viewModel.conversations.collectAsState()
    val currentId by viewModel.currentId.collectAsState()
    val selectedSkill by viewModel.selectedSkill.collectAsState()
    val artifacts by viewModel.artifacts.collectAsState()
    val pendingInsertion by viewModel.composerInsertion.collectAsState()
    val projectName = conversations.firstOrNull { it.id == currentId }
        ?.projectId?.let { id -> projects.firstOrNull { it.id == id }?.name }

    val context = LocalContext.current
    // Both are used by the launchers below, so they are declared before them: a lambda cannot
    // capture a local that is declared after it.
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> viewModel.attach(context, uris) }

    // Saving an answer's file where the person chooses: the picker's grant is the permission, so
    // nothing asks for storage access and nothing is written anywhere they did not point at.
    var pendingSave by remember { mutableStateOf<dev.musaed.app.data.Artifact?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val artifact = pendingSave
        pendingSave = null
        if (uri != null && artifact != null) {
            val file = viewModel.fileFor(artifact)
            val problem = if (file == null) {
                "الملف مش موجود على الجهاز دلوقتي"
            } else {
                dev.musaed.app.data.FileExport.write(context, uri, file)
            }
            scope.launch {
                snackbar.showSnackbar(problem ?: "اتحفظ: ${artifact.name}")
            }
        }
    }

    val keys = settings.enabledKeys
    val activeKey = keys.firstOrNull { it.id == settings.activeKeyId } ?: keys.firstOrNull()

    var openWithArtifact by remember { mutableStateOf<dev.musaed.app.data.Artifact?>(null) }
    var showModels by remember { mutableStateOf(false) }
    var showProjects by remember { mutableStateOf(false) }
    var showSkills by remember { mutableStateOf(false) }
    var showAddMenu by remember { mutableStateOf(false) }
    var showAddOns by remember { mutableStateOf(false) }
    var openAddOnId by remember { mutableStateOf<String?>(null) }

    val listState = rememberLazyListState()

    // A new message scrolls itself into view, and so does the approval card. The card is not a
    // message, so it used to appear below the fold with nothing bringing it up: the turn looked
    // stuck while it was really asking permission, and the question he needed to answer was the
    // one thing he could not see. Keying on the card's id means any future card gets the same
    // treatment.
    //
    // The card gets the bottom of the list, at once. The list opens with a spacer and closes with
    // one, so the card sits at messages.size + 1 and the last item is messages.size + 2: scrolling
    // to the card's own index still left its buttons under the fold whenever the card was taller
    // than the screen, and an animated scroll is one more thing that has to finish before the
    // buttons can be touched. The bottom of the list always has the card's buttons in it.
    LaunchedEffect(messages.size, messages.lastOrNull()?.content?.length, approval?.id) {
        when {
            approval != null -> listState.scrollToItem(messages.size + 2)
            messages.isNotEmpty() -> listState.animateScrollToItem(messages.size)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            ChatTopBar(
                // The empty chat carries the wordmark; a conversation carries its own name, the
                // same one the drawer lists it under, so the two never disagree.
                title = if (messages.isEmpty()) null else (
                    projectName
                        ?: conversations.firstOrNull { it.id == currentId }?.title?.ifBlank { null }
                        ?: "محادثة"
                    ),
                spendTodayUsd = settings.spendTodayUsd,
                onBack = viewModel::newChat,
                onOpenDrawer = onOpenDrawer
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (keys.isEmpty()) {
                NoKeysOnboarding(
                    onOpenSettings = onOpenSettings,
                    modifier = Modifier.weight(1f)
                )
            } else if (messages.isEmpty()) {
                // The map draws two states here, not two opinions: nothing armed greets, and a
                // skill in play or a file attached says «جاهز». Both are read off the composer.
                Greeting(
                    ready = selectedSkill != null || pending.isNotEmpty(),
                    modifier = Modifier.weight(1f)
                )
            } else {
                Conversation(
                    messages = messages,
                    artifacts = artifacts,
                    listState = listState,
                    approval = approval,
                    progress = progress,
                    onSaveCode = { language, code -> viewModel.saveArtifact(language, code) },
                    onVerify = { id -> viewModel.verifyWithAnotherKey(id) },
                    onSaveAttachment = { attachment -> viewModel.saveAttachment(attachment) },
                    // The card asks which app first: the sheet lists what the phone really has,
                    // so the person picks from things that exist instead of from a picture.
                    onOpenArtifact = { artifact -> openWithArtifact = artifact },
                    onAllowOnce = { viewModel.resolveApproval(true) },
                    onAlways = { viewModel.resolveApproval(true, always = true) },
                    onDeny = { viewModel.resolveApproval(false) },
                    onSaveFile = { artifact ->
                        pendingSave = artifact
                        saveLauncher.launch(
                            dev.musaed.app.data.FileExport.suggestName(artifact.name, artifact.mime)
                        )
                    },
                    onRegenerate = viewModel::regenerate,
                    modifier = Modifier.weight(1f)
                )
            }

            if (input.isNotBlank() && activeKey != null && activeKey.hasPrice) {
                val inTokens = (input.length / 4.0).toInt()
                Text(
                    text = "≈ $inTokens توكن دخل · ≈ \$${String.format("%.4f", activeKey.estimateCost(inTokens, 0))} قبل الإرسال",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 18.dp)
                )
            }

            dev.musaed.app.ui.DamagedDataBanner(
                report = conversationsDamage,
                onDismiss = viewModel::dismissConversationsDamage
            )

            // While the panel is on screen it says what the turn is doing, in the present tense
            // and in words; the status line would only say the same thing twice, and would name
            // the tool by its wire name.
            StatusLine(status = status, panelSpeaks = progress.running && !progress.isEmpty)

            // One reading of what is in the composer, so the card and the line under it cannot
            // disagree about whether a skill is in play.
            val composerSkillToken = remember(input) { viewModel.skillTokenStatus(input) }
            val composerSkillInPlay = selectedSkill != null || composerSkillToken != null

            Composer(
                value = input,
                busy = status is ChatStatus.Thinking || status is ChatStatus.RunningTool,
                modelLabel = activeKey?.let { "${it.model}" } ?: "مفيش موديل",
                onValueChange = { value ->
                    viewModel.onInputChange(value)
                    if (value == "/" || value.endsWith(" /")) showSkills = true
                },
                onSend = viewModel::send,
                onStop = viewModel::stop,
                onAttach = { filePicker.launch(arrayOf("*/*")) },
                pending = pending,
                readingFiles = readingFiles,
                selectedSkill = selectedSkill,
                skillAvailable = remember(selectedSkill) { viewModel.skillAvailable(selectedSkill) },
                skillToken = composerSkillToken,
                pendingInsertion = pendingInsertion,
                onInsertionConsumed = viewModel::composerInsertionConsumed,
                onClearSkill = viewModel::clearSkill,
                onRemoveAttachment = viewModel::removePending,
                onVoice = {
                    scope.launch { snackbar.showSnackbar("الإدخال بالصوت في النسخة الجاية") }
                },
                onSkills = { showSkills = true },
                onModels = { showModels = true },
                onProjects = { showProjects = true },
                onAddMenu = { showAddMenu = true },
                hint = ComposerHint.line(
                    skills = if (composerSkillInPlay) 1 else 0,
                    files = pending.size
                )
            )
        }
    }

    openWithArtifact?.let { artifact ->
        val viewers = remember(artifact.id) { ArtifactOpen.viewers(context, artifact) }
        OpenWithSheet(
            artifact = artifact,
            viewers = viewers,
            onOpenWith = { viewer ->
                openWithArtifact = null
                val file = viewModel.fileFor(artifact)
                if (file == null) {
                    scope.launch { snackbar.showSnackbar("الملف مش موجود على الجهاز دلوقتي") }
                } else {
                    runCatching {
                        context.startActivity(ArtifactOpen.openWith(context, artifact, file, viewer.packageName))
                    }.onFailure {
                        scope.launch { snackbar.showSnackbar("مفيش تطبيق على الجهاز بيفتح الملف ده") }
                    }
                }
            },
            onOtherApp = {
                openWithArtifact = null
                val file = viewModel.fileFor(artifact)
                if (file == null) {
                    scope.launch { snackbar.showSnackbar("الملف مش موجود على الجهاز دلوقتي") }
                } else {
                    runCatching { context.startActivity(ArtifactOpen.chooser(context, artifact, file)) }
                        .onFailure {
                            scope.launch {
                                snackbar.showSnackbar(
                                    "مفيش تطبيق على الجهاز بيفتح الملف ده. الملف موجود في «المخرجات»"
                                )
                            }
                        }
                }
            },
            onDismiss = { openWithArtifact = null }
        )
    }

    if (showModels) {
        ModelSheet(
            keys = keys,
            activeId = activeKey?.id,
            health = settings.keyHealth,
            onDismiss = { showModels = false },
            onSelect = {
                viewModel.setActiveKey(it.id)
                showModels = false
            }
        )
    }

    if (showProjects) {
        ProjectSheet(
            projects = projects,
            currentId = conversations.firstOrNull { it.id == currentId }?.projectId,
            onDismiss = { showProjects = false },
            onNone = {
                viewModel.setProject(null)
                showProjects = false
            },
            onPick = { projectId ->
                viewModel.setProject(projectId)
                showProjects = false
            }
        )
    }

    if (showSkills) {
        SkillSheet(
            skills = viewModel.skillsForMenu().map { it.name to it.description },
            onDismiss = { showSkills = false },
            onPick = { name ->
                viewModel.onSkillPicked(name)
                showSkills = false
            }
        )
    }

    if (showAddMenu) {
        ComposerAddMenuSheet(
            onDismiss = { showAddMenu = false },
            onAttachFiles = {
                showAddMenu = false
                // The same picker the composer's paperclip uses: one attach path, not two.
                filePicker.launch(arrayOf("*/*"))
            },
            onAddOns = {
                showAddMenu = false
                openAddOnId = null
                showAddOns = true
            }
        )
    }

    if (showAddOns) {
        val inPlay = components.firstOrNull { component ->
            selectedSkill != null && component.skills.any { it.id == selectedSkill?.id }
        }?.id
        ComposerAddOnsSheet(
            components = components,
            selectedId = inPlay,
            openComponentId = openAddOnId,
            onDismiss = {
                showAddOns = false
                openAddOnId = null
            },
            onOpenComponent = { openAddOnId = it.id },
            onBackToList = { openAddOnId = null },
            onManage = {
                showAddOns = false
                openAddOnId = null
                onManageAddOns()
            },
            onSelectSkill = onSelectAddOnSkill
        )
    }
}

/** First launch: say plainly what is missing and give one button that fixes it. */
@Composable
private fun NoKeysOnboarding(onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 26.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
            shape = CircleShape,
            modifier = Modifier.size(56.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    "🔑",
                    style = MaterialTheme.typography.titleLarge
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "ضيف مفتاح API عشان نبدأ",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "التطبيق بيشتغل بمفتاحك انت: OpenAI أو OpenRouter أو Groq أو Anthropic. " +
                "المفتاح بيتخزن على الموبايل بس، ومفيش أي حساب أو اشتراك.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onOpenSettings) {
            Text("افتح الإعدادات")
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "الإعدادات ← + ← الصق المفتاح ← حفظ",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * The empty chat: the star, and one of two things under it.
 *
 * With nothing armed it is the greeting by the phone's clock and one line saying what to do. With a
 * skill in play or a file attached the person has already said what the turn is, so the star goes
 * muted and the word under it is «جاهز»: the instruction line belongs to the first state only.
 */
@Composable
private fun Greeting(ready: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SparkleStar(
            color = if (ready) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
            else MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
            side = 30.dp
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = if (ready) "جاهز"
            else GreetingText.forHour(
                java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            ),
            style = MaterialTheme.typography.titleLarge,
            color = if (ready) MaterialTheme.colorScheme.onSurfaceVariant
            else MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        if (!ready) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "اختار مهارة، ارفق ملف، وابدأ.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * The bar over the chat.
 *
 * On the empty chat it is the wordmark with the new-chat and menu buttons beside it; on a
 * conversation it is the way back, the conversation's own name, and the menu. The menu sits at the
 * end of the row in both, which is the side a thumb reaches on a phone held in the right hand.
 */
@Composable
private fun ChatTopBar(
    title: String?,
    spendTodayUsd: Double,
    onBack: () -> Unit,
    onOpenDrawer: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (title == null) {
            Row(
                modifier = Modifier.padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Musaed",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.width(6.dp))
                SparkleStar(color = MaterialTheme.colorScheme.primary, side = 15.dp)
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onOpenDrawer) {
                Icon(Icons.Outlined.MoreVert, contentDescription = "القائمة")
            }
        } else {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "رجوع"
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (spendTodayUsd > 0) {
                    Text(
                        text = "≈ \$${String.format("%.3f", spendTodayUsd)} النهاردة",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        maxLines = 1
                    )
                }
            }
            IconButton(onClick = onOpenDrawer) {
                Icon(Icons.Outlined.MoreVert, contentDescription = "القائمة")
            }
        }
    }
}

/** The message list, named so a test can scroll it without matching the first scrollable it sees. */
internal const val CHAT_MESSAGES_TAG = "chat-messages"

@Composable
private fun Conversation(
    messages: List<ChatMessage>,
    artifacts: List<dev.musaed.app.data.Artifact>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    approval: ToolApproval?,
    /** The live turn, so its own row can sit above the answer while it runs. */
    progress: dev.musaed.app.data.TurnProgress,
    onSaveCode: (String, String) -> Unit,
    onVerify: (String) -> Unit,
    onSaveAttachment: (Attachment) -> Unit,
    onOpenArtifact: (dev.musaed.app.data.Artifact) -> Unit,
    onAllowOnce: () -> Unit,
    onAlways: () -> Unit,
    onDeny: () -> Unit,
    onSaveFile: (dev.musaed.app.data.Artifact) -> Unit,
    onRegenerate: () -> Unit,
    modifier: Modifier = Modifier
) {
    // A tool result is drawn from the call that produced it, so the card can say what the step
    // was instead of quoting the tool's own text at the person.
    val labels = remember(messages) {
        messages.filter { it.role == ChatMessage.Role.ASSISTANT }
            .flatMap { it.toolCalls }
            .associate { it.id to dev.musaed.app.data.TurnSteps.label(it.name, it.argumentsJson) }
    }
    LazyColumn(
        state = listState,
        modifier = modifier.testTag(CHAT_MESSAGES_TAG)
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(Modifier.size(6.dp)) }
        items(messages, key = { it.id }) { message ->
            MessageRow(
                message = message,
                toolLabel = message.toolCallId?.let { labels[it] }.orEmpty(),
                progress = progress,
                artifacts = artifacts,
                onSaveCode = onSaveCode,
                onVerify = onVerify,
                onSaveAttachment = onSaveAttachment,
                onOpenArtifact = onOpenArtifact,
                onSaveFile = onSaveFile,
                onRegenerate = onRegenerate
            )
        }
        approval?.let { pending ->
            item(key = "approval-${pending.id}") {
                ToolApprovalCard(
                    approval = pending,
                    onAllowOnce = onAllowOnce,
                    onAlways = onAlways,
                    onDeny = onDeny
                )
            }
        }
        item { Spacer(Modifier.size(8.dp)) }
    }
}

@Composable
private fun MessageRow(
    message: ChatMessage,
    /** The label of the call this result answers, so the card says what happened in words. */
    toolLabel: String,
    progress: dev.musaed.app.data.TurnProgress,
    artifacts: List<dev.musaed.app.data.Artifact>,
    onSaveCode: (String, String) -> Unit,
    onVerify: (String) -> Unit,
    onSaveAttachment: (Attachment) -> Unit,
    onOpenArtifact: (dev.musaed.app.data.Artifact) -> Unit,
    onSaveFile: (dev.musaed.app.data.Artifact) -> Unit,
    onRegenerate: () -> Unit
) {
    when (message.role) {
        ChatMessage.Role.SYSTEM -> Text(
            text = message.content,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        )

        ChatMessage.Role.USER -> Column(
            horizontalAlignment = Alignment.End,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (message.attachments.isNotEmpty()) {
                // Stacked, not scrolled: a chip that is wider than the bubble was laid out past
                // the edge of the screen and could not be reached at all.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    message.attachments.forEach { attachment ->
                        AttachmentChip(
                            attachment = attachment,
                            onRemove = null,
                            fullWidth = true,
                            modifier = Modifier.fillMaxWidth(0.85f),
                            onSave = if (attachment.kind == AttachmentKind.IMAGE &&
                                attachment.imageBase64.isNotEmpty()
                            ) {
                                { onSaveAttachment(attachment) }
                            } else null
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
            Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(0.85f)
            ) {
                Text(
                    // The sentence reads in the direction it was written in, and each attached
                    // name is held together inside it: the message that started the finance run
                    // had its workbook name split across two lines at its hyphens.
                    text = withNamesHeld(message.content, message.attachments.map { it.name }),
                    style = MaterialTheme.typography.bodyLarge.forText(message.content),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
            }
        }

        ChatMessage.Role.TOOL -> Column(Modifier.fillMaxWidth()) {
            // Keep the tool body in the transcript. Chat shows the step and a few labeled facts.
            var open by remember(message.id) { mutableStateOf(false) }
            val facts = remember(message.id, message.content) {
                dev.musaed.app.data.TurnSteps.factsOf(message.content, ok = message.error == null)
            }
            val more = facts.isNotEmpty()
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (more) Modifier.clickable { open = !open } else Modifier
                    )
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Outlined.TaskAlt,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = titleForDisplay(toolLabel.ifBlank { "نتيجة الأداة" }),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (more) {
                            Text(
                                text = if (open) "أقل" else "التفاصيل",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    if (open) {
                        Column(Modifier.padding(top = 6.dp)) {
                            facts.forEach { fact ->
                                Text(
                                    text = "· $fact",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "الأرقام دي من نص نتيجة الأداة، مش من بيانات منظمة",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        ChatMessage.Role.ASSISTANT -> Column(Modifier.fillMaxWidth()) {
            // The turn's thinking: one row while it runs, one line once it is over, both drawn
            // where they were while the turn was live, so nothing moves under the reader.
            if (progress.running && message.streaming) {
                ThinkingRow(progress = progress)
            } else if (message.settledSteps.isNotEmpty() || message.thinkingSeconds > 0) {
                SettledThinkingRow(
                    steps = message.settledSteps,
                    seconds = message.thinkingSeconds
                )
            }
            // A transcript written before the settled steps existed keeps its per-call rows: the
            // alternative is an old turn that says nothing at all about what it did.
            if (message.toolCalls.isNotEmpty() &&
                message.settledSteps.isEmpty() &&
                message.thinkingSeconds <= 0
            ) {
                Column(Modifier.padding(bottom = 6.dp)) {
                    message.toolCalls.forEach { call ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.Build,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(6.dp))
                            // The person reads a label, not a wire name: the same one the
                            // progress panel uses, so a step means the same thing in both places.
                            Text(
                                text = titleForDisplay(
                                    dev.musaed.app.data.TurnSteps.label(call.name, call.argumentsJson)
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            if (message.content.isNotBlank()) {
                MarkdownText(text = message.content, onSaveCode = onSaveCode)
            }
            // The tool's own numbers, drawn under the sentence that talks about them. Empty for
            // every answer that did not run a reconciliation, so nothing else changes shape.
            ReconcilePreview.decode(message.reconcilePreview)?.let { preview ->
                ReconcileTableCard(preview)
            }
            // A file card appears here only when a call of this turn really wrote a file: the
            // binding is the store's own record, not the model's sentence about it.
            ChatArtifacts.forTurn(message, artifacts).forEach { artifact ->
                ArtifactCard(artifact = artifact, onOpen = { onOpenArtifact(artifact) })
            }
            // What can be done with the answer, and when it was written. The download is offered
            // only when the turn really wrote a file: an icon that cannot do anything is worse
            // than no icon.
            if (!message.streaming && message.content.isNotBlank()) {
                MessageActionsRow(
                    message = message,
                    file = ChatArtifacts.forTurn(message, artifacts).firstOrNull(),
                    onSaveFile = onSaveFile,
                    onRegenerate = onRegenerate
                )
                // Two Texts, not one. With a Latin word first in the same paragraph, the Arabic
                // that followed it was drawn in isolated letter forms: every word after the dash
                // came out unreadable while the same words elsewhere on the screen were joined
                // correctly. Apart, the Arabic is a paragraph of its own and shapes like the rest.
                Row(modifier = Modifier.padding(top = 6.dp)) {
                    Text(
                        text = "Musaed",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = " قد يخطئ — راجع الأرقام قبل أي قرار",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (message.streaming) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(11.dp),
                        strokeWidth = 1.5.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        message.servedBy ?: "بيفكّر",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            message.error?.let {
                Text(
                    text = ErrorText.arabic(it),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            if (!message.streaming && message.error == null && message.outputTokens > 0) {
                Text(
                    text = buildString {
                        append("≈ ${message.inputTokens + message.outputTokens} توكن")
                        if (message.costUsd > 0) append(" · ≈ \$${String.format("%.4f", message.costUsd)}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            if (message.verificationOf != null && message.crossCheckNote.isNotBlank()) {
                Text(
                    text = message.crossCheckNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            if (message.verificationOf == null && !message.streaming && message.error == null &&
                message.content.isNotBlank() && message.servedBy != null
            ) {
                TextButton(onClick = { onVerify(message.id) }) {
                    Text("تحقّق بمزوّد تاني", style = MaterialTheme.typography.labelSmall)
                }
            }
            if (!message.streaming && message.error == null) {
                message.servedBy?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusLine(status: ChatStatus, panelSpeaks: Boolean = false) {
    if (panelSpeaks && (status is ChatStatus.Thinking || status is ChatStatus.RunningTool)) return
    val text = when (status) {
        is ChatStatus.Idle -> return
        is ChatStatus.NoKeys -> "ضيف مفتاح API من الإعدادات عشان نبدأ"
        is ChatStatus.Thinking -> "${status.keyLabel} · بيفكّر…"
        // The label the rest of the app uses, never the tool's wire name.
        is ChatStatus.RunningTool -> "بيشغّل " +
            dev.musaed.app.data.TurnSteps.label(status.name, "").ifBlank { "خطوة" } + "…"
        is ChatStatus.Switching -> "اتبدل ${status.from} ← ${status.to} · ${status.reason}"
        is ChatStatus.Failed -> ErrorText.arabic(status.message)
    }
    val isError = status is ChatStatus.Failed || status is ChatStatus.NoKeys || status is ChatStatus.Switching
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 2.dp)
    )
}

@Composable
internal fun Composer(
    value: String,
    busy: Boolean,
    modelLabel: String,
    pending: List<Attachment>,
    readingFiles: Boolean,
    selectedSkill: SelectedSkill?,
    skillAvailable: Boolean,
    skillToken: ComposerSkillStatus?,
    pendingInsertion: String?,
    onInsertionConsumed: () -> Unit,
    onClearSkill: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onAttach: () -> Unit,
    onVoice: () -> Unit,
    onSkills: () -> Unit,
    onModels: () -> Unit,
    onProjects: () -> Unit,
    onAddMenu: () -> Unit,
    /** The muted line under the card, worked out by [ComposerHint]. */
    hint: String = ""
) {
    // The field carries its own cursor so an inserted `/skill-name` lands where he is writing.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }

    LaunchedEffect(value, pendingInsertion) {
        var next = field
        if (next.text != value) next = TextFieldValue(value, TextRange(value.length))
        if (pendingInsertion != null) {
            val cursor = next.selection.end.coerceIn(0, next.text.length)
            val text = next.text.substring(0, cursor) + pendingInsertion + next.text.substring(cursor)
            next = TextFieldValue(text, TextRange(cursor + pendingInsertion.length))
            onInsertionConsumed()
        }
        if (next != field) {
            field = next
            onValueChange(next.text)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
                // The skill in play sits on a row of its own above the files, the way the design
                // shows it: a thing attached to this message, taken off the same way a file is. With
                // none chosen the composer says nothing about it, because the map's composer is the
                // field and the buttons: the way to a skill is the "+" that opens the add menu. The
                // row says the skill's own name, not the name its file carries, and nothing else.
                val skillLine: Pair<String, Boolean>? = when {
                    skillToken != null && skillToken.available ->
                        AddOnComponents.skillName(skillToken.name) to true
                    skillToken != null -> skillToken.note.ifBlank {
                        "مفيش مهارة اسمها «/${skillToken.token}»"
                    } to false

                    selectedSkill != null && skillAvailable ->
                        AddOnComponents.skillName(selectedSkill.name) to true

                    selectedSkill != null ->
                        "المهارة «${AddOnComponents.skillName(selectedSkill.name)}» مش متاحة دلوقتي" to false
                    else -> null
                }
                if (skillLine != null) {
                    val (text, ok) = skillLine
                    Row(
                        modifier = Modifier
                            .padding(start = 10.dp, end = 4.dp, top = 2.dp)
                            .background(
                                if (ok) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                else MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                                RoundedCornerShape(20.dp)
                            )
                            .clickable { onSkills() }
                            .padding(start = 10.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // The close sits at the leading edge and the star at the trailing one, the
                        // way the map draws the chip: take the skill off where the thumb already is.
                        if (selectedSkill != null) {
                            IconButton(onClick = onClearSkill, modifier = Modifier.size(26.dp)) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "شيل المهارة",
                                    modifier = Modifier.size(13.dp),
                                    tint = if (ok) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Text(
                            text = text,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (ok) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 230.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        SparkleStar(
                            color = if (ok) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error,
                            side = 12.dp
                        )
                    }
                }

                if (pending.isNotEmpty() || readingFiles) {
                    // The files sit in the composer card as rows of their own, one under the other,
                    // the way the design shows two of them: a horizontal scroller here laid a row of
                    // chips out past the edge of the screen, which is not a place a person can reach.
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        if (readingFiles) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 1.5.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                        }
                        pending.forEach { attachment ->
                            AttachmentChip(
                                attachment = attachment,
                                onRemove = { onRemoveAttachment(attachment.id) },
                                fullWidth = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }

                TextField(
                    value = field,
                    onValueChange = {
                        field = it
                        onValueChange(it.text)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp, max = 160.dp),
                    placeholder = {
                        Text(
                            "اسأل Musaed...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyLarge,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    ),
                    maxLines = 6,
                    keyboardOptions = KeyboardOptions.Default
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Three controls, as the design draws them: the "+" that adds a file, a skill or
                    // a chat; the microphone; and send. Attaching and picking a skill both live in
                    // that "+" (and on the skill row above), so the paperclip and the slash button
                    // that used to sit here were a second way to the same place.
                    ComposerDisc(
                        onClick = onAddMenu,
                        contentDescription = "قائمة الإضافة",
                        container = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        icon = Icons.Outlined.Add,
                        iconSide = 12.dp
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onVoice, modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.Outlined.Mic,
                            contentDescription = "صوت",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    ComposerDisc(
                        onClick = { if (busy) onStop() else onSend() },
                        contentDescription = if (busy) "إيقاف" else "إرسال",
                        container = if (value.isBlank() && !busy)
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                        else MaterialTheme.colorScheme.primary,
                        tint = if (value.isBlank() && !busy) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.onPrimary,
                        icon = if (busy) Icons.Outlined.Stop else Icons.Outlined.ArrowUpward,
                        iconSide = 16.dp
                    )
                }
            }
        }
        Text(
            text = hint,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 2.dp)
        )
    }
}

/**
 * The round control at either end of the composer's row: the plus, and send.
 *
 * The map draws a disc of its own on the card, 28dp across in its frames, with the glyph well
 * inside it. That is too small a thing to aim a thumb at, so the disc is drawn inside the standard
 * 48dp button, which is also what gives it the pressed state and a round ripple. One composable for
 * both, because the first version drew the plus as a bare glyph and painted both discs in the card's
 * own colour, so neither had a disc at all.
 */
@Composable
private fun ComposerDisc(
    onClick: () -> Unit,
    contentDescription: String,
    container: Color,
    tint: Color,
    icon: ImageVector,
    iconSide: Dp = 14.dp
) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(container),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(iconSide)
            )
        }
    }
}

@Composable
private fun AttachmentChip(
    attachment: Attachment,
    onRemove: (() -> Unit)?,
    onSave: (() -> Unit)? = null,
    /**
     * In the composer the chip owns its row: the whole file name on one line, because a name cut
     * to a guess is how a person sends the wrong file. In a message it stays a chip in a bubble.
     */
    fullWidth: Boolean = false,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // The same tile the file card uses, so a spreadsheet looks like a spreadsheet in
            // both places instead of being a generic paperclip.
            val sheet = ArtifactCardText.isSpreadsheet(attachment.name)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(26.dp)
                    .background(
                        when {
                            attachment.kind == AttachmentKind.UNREADABLE ->
                                MaterialTheme.colorScheme.error.copy(alpha = 0.16f)

                            sheet -> ExcelGreen
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        },
                        RoundedCornerShape(7.dp)
                    )
            ) {
                Icon(
                    imageVector = when {
                        attachment.kind == AttachmentKind.UNREADABLE -> Icons.Outlined.Close
                        attachment.kind == AttachmentKind.IMAGE -> Icons.Outlined.Image
                        sheet -> Icons.Outlined.GridOn
                        else -> Icons.Outlined.Description
                    },
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = when {
                        sheet -> Color.White
                        attachment.kind == AttachmentKind.UNREADABLE -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            // `84 ك.ب · XLSX` under the name, the same line the card shows, so the chip and the
            // card agree instead of each saying it its own way. In the composer the chip owns its
            // row, so there the name takes the width it is given instead of a fixed maximum.
            Spacer(Modifier.width(7.dp))
            Column(modifier = if (fullWidth) Modifier.weight(1f) else Modifier) {
                Text(
                    text = heldTogether(attachment.name),
                    style = MaterialTheme.typography.labelMedium.forText(attachment.name),
                    color = if (attachment.kind == AttachmentKind.UNREADABLE)
                        MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (fullWidth) Modifier.fillMaxWidth() else Modifier.widthIn(max = 170.dp)
                )
                if (attachment.kind != AttachmentKind.UNREADABLE) {
                    Text(
                        text = ArtifactCardText.meta(
                            attachment.name,
                            attachment.sizeBytes,
                            attachment.mime
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
            if (onSave != null) {
                TextButton(onClick = onSave, modifier = Modifier.height(28.dp)) {
                    Text("حفظ", style = MaterialTheme.typography.labelSmall)
                }
            }
            if (onRemove != null) {
                IconButton(onClick = onRemove, modifier = Modifier.size(24.dp)) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = "شيل المرفق",
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun Chip(text: String, icon: Boolean = false, onClick: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .height(28.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon) {
                Icon(
                    Icons.Outlined.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * A file the assistant wrote, in the turn that wrote it.
 *
 * The card is drawn only from a stored artifact, so it cannot appear for a file that does not
 * exist. Tapping it asks Android to open it, and when nothing can, the app says that instead of
 * pretending the tap worked.
 */
@Composable
private fun ArtifactCard(artifact: dev.musaed.app.data.Artifact, onOpen: () -> Unit) {
    val spreadsheet = ArtifactCardText.isSpreadsheet(artifact.name, artifact.mime)
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clickable { onOpen() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // The tile says which kind of file this is before the name is read: green for a
            // spreadsheet, the theme's own accent for anything else.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .background(
                        if (spreadsheet) ExcelGreen else MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        RoundedCornerShape(10.dp)
                    )
            ) {
                Icon(
                    imageVector = if (spreadsheet) Icons.Outlined.GridOn else Icons.Outlined.Description,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = if (spreadsheet) Color.White else MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = artifact.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = ArtifactCardText.meta(artifact.name, artifact.sizeBytes, artifact.mime),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            // The affordance the person taps, named and outlined: the whole card takes the same
            // tap, but the pill is what says so.
            Surface(
                color = Color.Transparent,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
            ) {
                Row(
                    modifier = Modifier.padding(start = 8.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.ChevronLeft,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(2.dp))
                    Text(
                        text = "فتح باستخدام",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

/**
 * What can be done with a finished answer: copy it, share it, save the file it wrote, or run the
 * turn again. The time it was written sits at the other end of the same row.
 *
 * The icons are laid out left to right on purpose: the design draws them in that order, and in a
 * right-to-left row the first one would land on the far side of the group.
 */
@Composable
private fun MessageActionsRow(
    message: ChatMessage,
    file: dev.musaed.app.data.Artifact?,
    onSaveFile: (dev.musaed.app.data.Artifact) -> Unit,
    onRegenerate: () -> Unit
) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = MessageTime.label(message.createdAt, System.currentTimeMillis()),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.weight(1f))
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MessageAction("نسخ الإجابة", Icons.Outlined.ContentCopy) {
                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as? android.content.ClipboardManager
                    clipboard?.setPrimaryClip(
                        android.content.ClipData.newPlainText("Musaed", message.content)
                    )
                }
                MessageAction("مشاركة الإجابة", Icons.Outlined.Share) {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, message.content)
                    }
                    runCatching {
                        context.startActivity(Intent.createChooser(send, "شارك الإجابة"))
                    }
                }
                if (file != null) {
                    MessageAction("احفظ الملف", Icons.Outlined.Download) { onSaveFile(file) }
                }
                MessageAction("أعد التوليد", Icons.Outlined.Refresh) { onRegenerate() }
            }
        }
    }
}

@Composable
private fun MessageAction(description: String, icon: ImageVector, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(30.dp)) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            modifier = Modifier.size(15.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** The map's spreadsheet green (#4FA279), so a spreadsheet is recognised before the name is read. */
private val ExcelGreen = Color(0xFF4FA279)
