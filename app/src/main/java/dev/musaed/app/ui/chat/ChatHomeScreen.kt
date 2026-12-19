package dev.musaed.app.ui.chat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.musaed.app.data.Attachment
import dev.musaed.app.data.AttachmentKind
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatStatus
import dev.musaed.app.data.ErrorText
import dev.musaed.app.data.ToolApproval
import dev.musaed.app.data.TurnProgress
import dev.musaed.app.data.TurnStep
import dev.musaed.app.data.composer.AddOnComponent
import dev.musaed.app.data.composer.ComponentSkill
import dev.musaed.app.data.composer.SelectedSkill
import dev.musaed.app.data.composer.SkillSelection
import dev.musaed.app.ui.CommandBidi
import dev.musaed.app.ui.CommandTokenIsolation
import dev.musaed.app.ui.composer.ComposerAddMenuSheet
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatHomeScreen(
    viewModel: ChatViewModel,
    userName: String,
    onOpenDrawer: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAddOns: () -> Unit = {},
    components: List<AddOnComponent> = emptyList(),
    onPickSkill: (AddOnComponent, ComponentSkill) -> Unit = { _, _ -> },
    onOpenComponent: (AddOnComponent) -> Unit = {}
) {
    // The screen is on the user's clock from here: one mark says how long the app took to show
    // the thing it opens on.
    LaunchedEffect(Unit) { dev.musaed.app.data.Timings.mark("screen:chat") }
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

    // The file the person tapped in the chat, shown here rather than thrown to another app.
    var viewer by remember { mutableStateOf<dev.musaed.app.data.Artifact?>(null) }
    val artifactStore = dev.musaed.app.Graph.artifacts

    val context = LocalContext.current
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> viewModel.attach(context, uris) }

    val keys = settings.enabledKeys
    val activeKey = keys.firstOrNull { it.id == settings.activeKeyId } ?: keys.firstOrNull()

    var showModels by remember { mutableStateOf(false) }
    var showEffort by remember { mutableStateOf(false) }
    var showProjects by remember { mutableStateOf(false) }
    var showSkills by remember { mutableStateOf(false) }
    var showAddMenu by remember { mutableStateOf(false) }

    // A set of files picked on the Files screen can arrive asking for a skill: the files are
    // already attached, and the sheet is what turns them into "run this skill over these".
    val skillPickerRequested by viewModel.skillPickerRequested.collectAsState()
    LaunchedEffect(skillPickerRequested) {
        if (skillPickerRequested) {
            showSkills = true
            viewModel.skillPickerShown()
        }
    }

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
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

    // A file opened from the chat is a screen of its own, the same viewer the outputs screen uses,
    // with back returning to the conversation it came from.
    viewer?.let { open ->
        // Back closes the file and returns to the conversation. Without this the system back left
        // the app entirely, because the viewer is drawn in place of the chat rather than pushed.
        androidx.activity.compose.BackHandler { viewer = null }
        dev.musaed.app.ui.artifacts.ArtifactViewer(
            artifact = open,
            store = artifactStore,
            onBack = { viewer = null },
            onDelete = { viewer = null }
        )
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onOpenDrawer) {
                    Icon(Icons.Filled.Menu, contentDescription = "القائمة")
                }
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = projectName ?: "مساعد",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (settings.spendTodayUsd > 0) {
                        Text(
                            text = "≈ \$${String.format("%.3f", settings.spendTodayUsd)} النهاردة",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = viewModel::newChat) {
                    Icon(Icons.Outlined.Add, contentDescription = "محادثة جديدة")
                }
            }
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
                Greeting(
                    userName = userName,
                    onSuggestion = { viewModel.onInputChange(it) },
                    modifier = Modifier.weight(1f)
                )
            } else {
                Conversation(
                    messages = messages,
                    progress = progress,
                    artifacts = artifacts,
                    listState = listState,
                    approval = approval,
                    onSaveCode = { language, code -> viewModel.saveArtifact(language, code) },
                    onVerify = { id -> viewModel.verifyWithAnotherKey(id) },
                    onSaveAttachment = { attachment -> viewModel.saveAttachment(attachment) },
                    onRegenerate = viewModel::regenerate,
                    // A tap on the card previews the file here, in the app, the way Claude shows a
                    // file in the conversation. Handing it to another app is the button beside it.
                    onOpenArtifact = { artifact -> viewer = artifact },
                    onOpenArtifactExternal = { artifact ->
                        val file = viewModel.fileFor(artifact)
                        if (file == null) {
                            scope.launch { snackbar.showSnackbar("الملف مش موجود على الجهاز دلوقتي") }
                        } else {
                            // The chooser is the honest answer: what it lists is what the device
                            // says can open this type. If nothing can, starting it fails and the
                            // person is told, rather than a preflight guessing on their behalf.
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
                    onAllowOnce = { viewModel.resolveApproval(true) },
                    onAlways = { viewModel.resolveApproval(true, always = true) },
                    onDeny = { viewModel.resolveApproval(false) },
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

            if (showEffort) {
                // Three levels and a default. The choice is stored on the active key, so it holds
                // for every chat that key answers and survives a restart.
                AlertDialog(
                    onDismissRequest = { showEffort = false },
                    title = { Text("قوة التفكير") },
                    text = {
                        Column {
                            listOf(
                                "" to "افتراضي المزوّد",
                                "low" to "منخفض",
                                "medium" to "متوسط",
                                "high" to "عالي"
                            ).forEach { (level, name) ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            viewModel.setReasoningEffort(level)
                                            showEffort = false
                                        }
                                        .padding(vertical = 10.dp)
                                ) {
                                    Text(
                                        if (activeKey?.reasoningEffort.orEmpty() == level) "✓" else " ",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.width(18.dp)
                                    )
                                    Text(name, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { showEffort = false }) { Text("إغلاق") } }
                )
            }

            dev.musaed.app.ui.DamagedDataBanner(
                report = conversationsDamage,
                onDismiss = viewModel::dismissConversationsDamage
            )

            StatusLine(status = status)

            Composer(
                value = input,
                busy = status is ChatStatus.Thinking || status is ChatStatus.RunningTool,
                modelLabel = activeKey?.let { "${it.model}" } ?: "مفيش موديل",
                effortLabel = "تفكير: " + when (activeKey?.reasoningEffort.orEmpty()) {
                    "low" -> "منخفض"
                    "medium" -> "متوسط"
                    "high" -> "عالي"
                    else -> "افتراضي"
                },
                onEffort = { showEffort = true },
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
                skillToken = remember(input) { viewModel.skillTokenStatus(input) },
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
                onAddMenu = { showAddMenu = true }
            )
        }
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
                onOpenAddOns()
            },
            components = components,
            selectedSkillId = selectedSkill?.id,
            onPickSkill = { component, skill ->
                showAddMenu = false
                onPickSkill(component, skill)
            },
            onOpenComponent = { component ->
                showAddMenu = false
                onOpenComponent(component)
            }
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

@Composable
private fun Greeting(
    userName: String,
    onSuggestion: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "أهلاً ${userName.ifBlank { "" }}",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "إيه اللي في دماغك؟",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(18.dp))
        listOf(
            "اكتب لي إيميل قصير ومحترم",
            "لخّص الملف ده لما أبعته",
            "راجع الكود ده وقولي المشاكل"
        ).forEach { suggestion ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .padding(vertical = 3.dp)
                    .clickable { onSuggestion(suggestion) }
            ) {
                Text(
                    text = suggestion,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                )
            }
        }
    }
}

@Composable
private fun Conversation(
    messages: List<ChatMessage>,
    progress: TurnProgress,
    artifacts: List<dev.musaed.app.data.Artifact>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    approval: ToolApproval?,
    onSaveCode: (String, String) -> Unit,
    onVerify: (String) -> Unit,
    onSaveAttachment: (Attachment) -> Unit,
    onOpenArtifact: (dev.musaed.app.data.Artifact) -> Unit,
    onOpenArtifactExternal: (dev.musaed.app.data.Artifact) -> Unit,
    onRegenerate: () -> Unit,
    onAllowOnce: () -> Unit,
    onAlways: () -> Unit,
    onDeny: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(Modifier.size(6.dp)) }
        // The turn in flight is the last assistant message, so that is the one block that shows
        // the steps: an older turn keeps its reasoning and never borrows the running turn's steps.
        val turnMessageId = messages.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }?.id
        items(messages, key = { it.id }) { message ->
            // Every call the turn made, not just the last round's: a turn that ran a tool and then
            // answered is two assistant messages, and the person sees one line for it.
            val turnCalls = run {
                val from = messages.indexOfLast { it.role == ChatMessage.Role.USER }
                messages.drop(if (from < 0) 0 else from).flatMap { it.toolCalls }
            }
            MessageRow(
                message = message,
                turnToolCalls = turnCalls,
                turnProgress = progress.takeIf {
                    message.role == ChatMessage.Role.ASSISTANT && message.id == turnMessageId
                },
                isLastAssistant = message.id == turnMessageId,
                artifacts = artifacts,
                onSaveCode = onSaveCode,
                onVerify = onVerify,
                onSaveAttachment = onSaveAttachment,
                onOpenArtifact = onOpenArtifact,
                onOpenArtifactExternal = onOpenArtifactExternal,
                onRegenerate = onRegenerate
            )
        }
        // The permission card. The conversation has taken `approval` and its three answers as
        // parameters since the gate was built and never drew them, so a turn could wait on a
        // question that was never on the screen. Drawn here as the last row, which is the index the
        // scroll above already aims at when an approval arrives.
        if (approval != null) {
            item(key = "approval-" + approval.id) {
                ToolApprovalCard(
                    approval = approval,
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
    turnProgress: TurnProgress? = null,
    isLastAssistant: Boolean = false,
    artifacts: List<dev.musaed.app.data.Artifact>,
    /** Every tool call of the turn this message belongs to, so one line can carry them all. */
    turnToolCalls: List<dev.musaed.app.data.ToolCallRecord>,
    onSaveCode: (String, String) -> Unit,
    onVerify: (String) -> Unit,
    onSaveAttachment: (Attachment) -> Unit,
    onOpenArtifact: (dev.musaed.app.data.Artifact) -> Unit,
    onOpenArtifactExternal: (dev.musaed.app.data.Artifact) -> Unit,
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    message.attachments.forEach { attachment ->
                        AttachmentChip(
                            attachment = attachment,
                            onRemove = null,
                            onSave = if (attachment.kind == AttachmentKind.IMAGE &&
                                attachment.imageBase64.isNotEmpty()
                            ) {
                                { onSaveAttachment(attachment) }
                            } else null
                        )
                        Spacer(Modifier.width(6.dp))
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
                    // Drawn with the command isolated, so the slash stays in front of the name
                    // instead of moving to the far end of the Arabic line. Display only: the
                    // message itself keeps the plain line.
                    text = CommandBidi.isolate(message.content),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
            }
        }

        ChatMessage.Role.TOOL -> Column(Modifier.fillMaxWidth()) {
            // One line while the turn runs, the body only when it is asked for: a tool result can
            // be two hundred thousand characters and the step is what the person needs here.
            var open by remember(message.id) { mutableStateOf(false) }
            val more = ChatToolSummary.hasDetail(message.content)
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
                            text = ChatToolSummary.line(message.content),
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
                        Text(
                            text = ChatToolSummary.detail(message.content),
                            style = dev.musaed.app.ui.ltrStyle(MaterialTheme.typography.bodySmall),
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
            }
        }

        ChatMessage.Role.ASSISTANT -> Column(Modifier.fillMaxWidth()) {
            // One block per turn: the reasoning and the steps of the turn in the same place, above
            // the reply. The thinking is carried onto the last message of the turn, so a turn with
            // three tool rounds still shows one block and never a stack of them.
            val stopReason = turnProgress?.stoppedBy.orEmpty()
            val noReply = !message.streaming && message.content.isBlank() &&
                (stopReason.isNotBlank() || message.error != null)
            // One line per turn: a round that only called a tool says nothing to the person, and
            // drawing its own block put two collapsed lines above one answer.
            val showsBlock = message.thinking.isNotBlank() || turnProgress != null ||
                (isLastAssistant && turnToolCalls.isNotEmpty())
            if (showsBlock) {
                // What the turn has spent so far. While it streams there is no usage figure from
                // the provider yet, so the count is what has actually arrived, divided the way the
                // app has always estimated; the moment the turn ends the settled figure replaces it.
                val settledTokens = message.inputTokens + message.outputTokens
                val spentTokens = if (settledTokens > 0) {
                    settledTokens
                } else {
                    (message.content.length + message.thinking.length) / 4
                }
                ThinkingTurnBlock(
                    id = message.id,
                    text = message.thinking,
                    live = message.streaming,
                    thoughtMs = message.thinkingMs,
                    tokens = spentTokens,
                    tokensEstimated = settledTokens == 0,
                    steps = turnProgress?.steps.orEmpty(),
                    toolCalls = turnToolCalls,
                    noReply = noReply,
                    stopReason = stopReason.ifBlank {
                        message.error?.let { ErrorText.arabic(it) }.orEmpty()
                    }
                )
            }
            if (message.content.isNotBlank()) {
                MarkdownText(text = message.content, onSaveCode = onSaveCode)
            }
            // A file card appears here only when a call of this turn really wrote a file: the
            // binding is the store's own record, not the model's sentence about it.
            ChatArtifacts.forTurn(message, artifacts).forEach { artifact ->
                ArtifactCard(
                    artifact = artifact,
                    onOpen = { onOpenArtifact(artifact) },
                    onOpenExternal = { onOpenArtifactExternal(artifact) }
                )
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
                        // The provider's own count is exact; only an estimated one gets the "≈".
                        val settled = message.inputTokens + message.outputTokens
                        append((if (settled > 0) "" else "≈ ") + "$settled توكن")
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
            // Copy is the thing a person reaches for first after reading an answer, and it was
            // missing from the message itself: only code blocks inside it could be copied.
            if (!message.streaming && message.content.isNotBlank()) {
                val clipboard = LocalClipboardManager.current
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { clipboard.setText(AnnotatedString(message.content)) }) {
                        Text("نسخ", style = MaterialTheme.typography.labelSmall)
                    }
                    // The answer is not always the one worth keeping: running the same question
                    // again replaces it rather than stacking a second answer under the first.
                    if (isLastAssistant) {
                        TextButton(onClick = onRegenerate) {
                            Text("إعادة توليد", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            // «تحقّق بمزوّد تاني» used to sit here. The owner had it removed from the chat: the
            // second-provider comparison stays in the repository (ChatRepository.verifyWithAnotherKey,
            // its view-model call and their tests) but nothing on screen offers it any more.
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

/**
 * One block per turn, above the reply: the model's own reasoning and the steps the turn ran.
 *
 * Open while the turn is thinking, because that is the only thing on screen that says the turn is
 * alive and what it is doing; folded to a single line the moment the reply starts, because the
 * reasoning is how the answer was reached and not the answer. A tap decides it after that, and the
 * choice sticks for that block. A turn that ends with nothing to show stays open: then the block is
 * the whole of what the user has, and it says why the turn stopped.
 */
@Composable
private fun ThinkingTurnBlock(
    id: String,
    text: String,
    live: Boolean,
    thoughtMs: Long,
    tokens: Int,
    tokensEstimated: Boolean,
    steps: List<TurnStep>,
    toolCalls: List<dev.musaed.app.data.ToolCallRecord>,
    noReply: Boolean,
    stopReason: String
) {
    var opened by remember(id) { mutableStateOf<Boolean?>(null) }
    val open = opened ?: (live || noReply)
    val seconds = if (thoughtMs > 0L) thoughtMs / 1000 else 0L
    // One line carries the turn: how long it thought, how many steps it ran, and what it cost. The
    // steps panel's own list wins while a turn is running; once it ends the calls it made are the
    // steps, so the line still says what happened.
    val stepCount = if (steps.isNotEmpty()) steps.size else toolCalls.size
    val base = when {
        live -> "بيفكّر…"
        stepCount > 0 && seconds >= 1 -> "فكّر $seconds ثواني · ${dev.musaed.app.data.ArabicCount.steps(stepCount)}"
        stepCount > 0 -> dev.musaed.app.data.ArabicCount.steps(stepCount)
        seconds >= 1 -> "فكّر $seconds ثواني"
        else -> "التفكير"
    }
    // The tokens the turn has spent, beside the thinking it is spending them on. A count that has
    // not been pinned to a settled figure yet says so with the approximation sign, because a number
    // the app worked out from what arrived is not the same as the provider's own.
    val header = if (tokens > 0) {
        base + if (tokensEstimated) " · ≈ $tokens توكن" else " · $tokens توكن"
    } else {
        base
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { opened = !open }
            ) {
                Text(
                    text = if (open) "▾" else "▸",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = header,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (open) {
                if (text.isNotBlank()) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                // The steps of the turn, in the order they happened: the one running is marked and
                // the ones still to come are greyed, so the list says where the turn is.
                if (steps.isNotEmpty()) {
                    Column(Modifier.padding(top = 6.dp)) {
                        steps.forEach { step -> StepRow(step = step, glyph = glyphOf(step)) }
                    }
                } else if (toolCalls.isNotEmpty()) {
                    // A finished turn keeps its own record: each call it made, said in the same
                    // plain words the panel uses, not the raw function name.
                    Column(Modifier.padding(top = 6.dp)) {
                        toolCalls.forEach { call ->
                            Text(
                                text = "• " + dev.musaed.app.data.TurnSteps.label(
                                    call.name,
                                    runCatching { call.argumentsJson }.getOrDefault("{}")
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 1.dp)
                            )
                        }
                    }
                }
                if (noReply) {
                    // Nothing came back: the last thing the model said is the last thing there is,
                    // and the turn's own reason for stopping goes next to it in red.
                    val lastLine = text.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty()
                    if (lastLine.isNotBlank()) {
                        Text(
                            text = lastLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                    if (stopReason.isNotBlank()) {
                        Text(
                            text = stopReason,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    Text(
                        text = "الدور خلص من غير رد",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusLine(status: ChatStatus) {
    val text = when (status) {
        is ChatStatus.Idle -> return
        is ChatStatus.NoKeys -> "ضيف مفتاح API من الإعدادات عشان نبدأ"
        is ChatStatus.Thinking -> "${status.keyLabel} · بيفكّر…"
        is ChatStatus.RunningTool -> "بيشغّل ${status.name}…"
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
    effortLabel: String,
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
    onEffort: () -> Unit,
    onProjects: () -> Unit,
    onAddMenu: () -> Unit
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

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
            Row(
                modifier = Modifier.padding(start = 8.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Chip(text = modelLabel, onClick = onModels)
                Spacer(Modifier.width(6.dp))
                // How hard the model thinks, where the turn is written rather than three screens
                // away: the level is stored on the active key and applies to the turns that follow.
                Chip(text = effortLabel, onClick = onEffort)
                Spacer(Modifier.width(6.dp))
                Chip(text = "مفيش مشروع", icon = true, onClick = onProjects)
            }

            if (pending.isNotEmpty() || readingFiles) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    if (readingFiles) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 1.5.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    pending.forEach { attachment ->
                        AttachmentChip(attachment = attachment, onRemove = { onRemoveAttachment(attachment.id) })
                        Spacer(Modifier.width(6.dp))
                    }
                }
            }

            TextField(
                value = field,
                onValueChange = {
                    field = it
                    onValueChange(it.text)
                },
                // The field draws `/name` as one left-to-right run for the same reason the bubble
                // does; its value, and what is sent, keep the plain token.
                visualTransformation = CommandTokenIsolation,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp, max = 160.dp),
                placeholder = {
                    Text(
                        "اسأل أي حاجة…  اكتب / لاختيار سكيل",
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

            // What will actually be used, said in words: the token in the text, or the skill the
            // conversation is carrying. Never a badge for something that is not there.
            val line: Pair<String, Boolean>? = when {
                skillToken != null && skillToken.available ->
                    "المهارة في الرسالة: ${skillToken.name}" to true

                skillToken != null -> skillToken.note.ifBlank {
                    "مفيش مهارة اسمها «/${skillToken.token}»"
                } to false
                selectedSkill != null && skillAvailable ->
                    "المهارة في المحادثة: ${SkillSelection.label(selectedSkill)}" to true

                selectedSkill != null -> "المهارة «${selectedSkill.name}» مش متاحة دلوقتي" to false
                else -> null
            }
            // No skill chosen yet: say how to choose one, in the same place the chosen one will
            // be named, so the state and the way to change it are the same row.
            if (line == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 4.dp, top = 2.dp)
                        .clickable { onSkills() },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "مفيش مهارة مختارة · اضغط تختار مهارة",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            line?.let { (text, ok) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 4.dp, top = 2.dp)
                        .clickable { onSkills() },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = if (ok) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = text,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ok) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (selectedSkill != null) {
                        IconButton(onClick = onClearSkill, modifier = Modifier.size(26.dp)) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "شيل المهارة",
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onAddMenu) {
                    Icon(
                        Icons.Outlined.Add,
                        contentDescription = "قائمة الإضافة",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onAttach) {
                    Icon(
                        Icons.Outlined.AttachFile,
                        contentDescription = "مرفق",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onSkills) {
                    Text(
                        "/",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onVoice) {
                    Icon(
                        Icons.Outlined.Mic,
                        contentDescription = "صوت",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    color = if (value.isBlank() && !busy) MaterialTheme.colorScheme.surfaceVariant
                    else MaterialTheme.colorScheme.primary,
                    shape = CircleShape,
                    modifier = Modifier
                        .size(38.dp)
                        .clickable { if (busy) onStop() else onSend() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (busy) Icons.Outlined.Stop else Icons.Outlined.ArrowUpward,
                            contentDescription = if (busy) "إيقاف" else "إرسال",
                            tint = if (value.isBlank() && !busy) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(Modifier.width(4.dp))
            }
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
    fullWidth: Boolean = false
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = when (attachment.kind) {
                    AttachmentKind.IMAGE -> Icons.Outlined.Image
                    AttachmentKind.TEXT -> Icons.Outlined.Description
                    AttachmentKind.UNREADABLE -> Icons.Outlined.Close
                },
                contentDescription = null,
                modifier = Modifier.size(13.dp),
                tint = if (attachment.kind == AttachmentKind.UNREADABLE)
                    MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = attachment.name,
                style = MaterialTheme.typography.labelSmall,
                color = if (attachment.kind == AttachmentKind.UNREADABLE)
                    MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (fullWidth) Modifier.weight(1f) else Modifier.widthIn(max = 150.dp)
            )
            // The kind pill the Claude composer shows under a file name, said in the file's own
            // extension so nothing has to be guessed from the name alone.
            val extension = attachment.name.substringAfterLast('.', "").uppercase()
            if (extension.isNotEmpty() && attachment.kind != AttachmentKind.UNREADABLE) {
                Spacer(Modifier.width(5.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = extension,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
            Text(
                text = "  ${attachment.readableSize}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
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
private fun ArtifactCard(
    artifact: dev.musaed.app.data.Artifact,
    onOpen: () -> Unit,
    onOpenExternal: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clickable { onOpen() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.Description,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = artifact.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = listOf(
                        artifact.name.substringAfterLast('.', "").uppercase(),
                        dev.musaed.app.ui.extensions.bytesText(artifact.sizeBytes),
                        "افتحه في تطبيق متوافق"
                    ).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            // Two actions, said apart: the card previews the file inside the app, which is what he
            // asked for and what Claude does, and this button hands it to another app. The button
            // takes the tap itself so a thumb aiming at it never lands on the preview.
            Surface(
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.clickable { onOpenExternal() }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(4.dp))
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
