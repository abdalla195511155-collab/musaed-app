package dev.musaed.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.SupportAgent
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.musaed.app.data.Conversation
import dev.musaed.app.ui.AppViewModelFactory
import dev.musaed.app.ui.ComingSoonScreen
import dev.musaed.app.ui.addons.AddOnsScreen
import dev.musaed.app.ui.addons.AddOnsViewModel
import dev.musaed.app.ui.chat.ChatHomeScreen
import dev.musaed.app.ui.chat.ChatViewModel
import dev.musaed.app.ui.settings.SettingsScreen
import dev.musaed.app.ui.skills.SkillsScreen
import dev.musaed.app.ui.skills.SkillsViewModel
import dev.musaed.app.ui.settings.SettingsViewModel
import dev.musaed.app.ui.theme.MusaedTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val settings by Graph.settings.settings.collectAsState()
            val dark = when (settings.themeMode) {
                "light" -> false
                "dark" -> true
                else -> androidx.compose.foundation.isSystemInDarkTheme()
            }
            MusaedTheme(darkTheme = dark) {
                // The bars belong to the window, not to Compose: without this the activity keeps
                // the platform's default light navigation bar while the app draws dark, which is a
                // pale strip across the bottom of every screen. Both bars take the theme's own
                // background and the icon appearance follows the same `dark` flag the theme
                // resolved, so there is no second place that has to know which theme is on.
                val windowView = androidx.compose.ui.platform.LocalView.current
                val barsColor = MaterialTheme.colorScheme.background
                androidx.compose.runtime.SideEffect {
                    val window = (windowView.context as? android.app.Activity)?.window
                    if (window != null) {
                        @Suppress("DEPRECATION")
                        window.statusBarColor = barsColor.toArgb()
                        @Suppress("DEPRECATION")
                        window.navigationBarColor = barsColor.toArgb()
                        androidx.core.view.WindowCompat.getInsetsController(window, windowView).apply {
                            isAppearanceLightStatusBars = !dark
                            isAppearanceLightNavigationBars = !dark
                        }
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    if (!settings.onboardingDone) {
                        dev.musaed.app.ui.onboarding.OnboardingScreen(
                            onThemeChange = Graph.settings::setThemeMode,
                            onDone = Graph.settings::finishOnboarding
                        )
                    } else {
                        RootScreen(startRoute = TestEntryPoint.startRoute(intent))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RootScreen(startRoute: String? = null) {
    val navController = rememberNavController()
    val chatViewModel: ChatViewModel = viewModel(factory = AppViewModelFactory)
    val addOnsViewModel: AddOnsViewModel = viewModel(factory = AppViewModelFactory)
    val settingsViewModel: SettingsViewModel = viewModel(factory = AppViewModelFactory)
    val skillsViewModel: SkillsViewModel = viewModel(factory = AppViewModelFactory)
    val connectorViewModel: dev.musaed.app.ui.connectors.ConnectorViewModel =
        viewModel(factory = AppViewModelFactory)
    val githubViewModel: dev.musaed.app.ui.github.GitHubViewModel =
        viewModel(factory = AppViewModelFactory)
    val filesViewModel: dev.musaed.app.ui.files.FilesViewModel =
        viewModel(factory = AppViewModelFactory)
    val composerAddOnsViewModel: dev.musaed.app.ui.composer.ComposerAddOnsViewModel =
        viewModel(factory = AppViewModelFactory)

    // Debug builds only: an instrumented test can hand the composer a file it has staged, in the
    // shape a picked document arrives in, so the flow never has to drive the system file picker.
    // The release stub's flow is always empty, so this does nothing for a real person.
    val context = LocalContext.current
    val seededFiles by TestEntryPoint.seededAttachments.collectAsState()
    LaunchedEffect(seededFiles) {
        if (seededFiles.isEmpty()) return@LaunchedEffect
        val uris = TestEntryPoint.takeSeeded(context)
        if (uris.isNotEmpty()) chatViewModel.attach(context, uris)
    }

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var showAccount by remember { mutableStateOf(false) }

    val conversations by chatViewModel.conversations.collectAsState()
    val currentId by chatViewModel.currentId.collectAsState()
    // Read once here, so the chat's add-ons sheet and the list's own route show the same list.
    val composerComponents by composerAddOnsViewModel.components.collectAsState()

    fun go(route: String) {
        scope.launch { drawerState.close() }
        navController.navigate(route) { launchSingleTop = true }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            DrawerContent(
                conversations = conversations,
                currentId = currentId,
                onNewChat = {
                    chatViewModel.newChat()
                    scope.launch { drawerState.close() }
                    navController.popBackStack("chat", inclusive = false)
                },
                onOpenChat = { id ->
                    chatViewModel.openChat(id)
                    scope.launch { drawerState.close() }
                    navController.popBackStack("chat", inclusive = false)
                },
                onDeleteChat = { id -> chatViewModel.deleteChat(id) },
                onNavigate = { route -> go(route) },
                onAccount = {
                    scope.launch { drawerState.close() }
                    showAccount = true
                }
            )
        }
    ) {
        Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
            // A debug-only entry that goes one step past the chat, so a test can start on a
            // screen the "+" sheet leads to and still pop back to the composer the way a pick
            // does. The release build passes null here and nothing about it changes.
            // A debug build can be told to start on a screen. It has to start with the same back
            // stack a person has: chat underneath, then that screen. Setting startDestination to
            // the route instead left the stack holding only the route, so every "new chat" and
            // every "open this chat" - which pop back to chat - silently did nothing: the app
            // stayed on the screen the test was leaving, and the next wait hung until the test
            // timed out. Only the composer-addons entry used to navigate, so every other route
            // had this.
            val deepEntry = startRoute?.takeIf { it != "chat" }
            LaunchedEffect(deepEntry) {
                if (deepEntry != null) navController.navigate(deepEntry)
            }
            NavHost(
                navController = navController,
                startDestination = "chat",
                modifier = Modifier.padding(padding)
            ) {
                composable("chat") {
                    ChatHomeScreen(
                        viewModel = chatViewModel,
                        userName = "عبدالله",
                        onOpenDrawer = { scope.launch { drawerState.open() } },
                        onOpenSettings = { navController.navigate("settings") },
                        // The add-ons are a sheet over the chat now, as the design draws them.
                        components = composerComponents,
                        onSelectAddOnSkill = composerAddOnsViewModel::select,
                        onManageAddOns = { navController.navigate("addons") }
                    )
                }
                composable("composer-addons") {
                    val components by composerAddOnsViewModel.components.collectAsState()
                    val chosen by chatViewModel.selectedSkill.collectAsState()
                    dev.musaed.app.ui.composer.AddOnComponentsScreen(
                        components = components,
                        onBack = { navController.popBackStack() },
                        onOpenComponent = { component ->
                            navController.navigate(
                                "composer-addons/" + android.net.Uri.encode(component.id)
                            )
                        },
                        // Management and adding a new one live where they already live.
                        onManage = { navController.navigate("addons") },
                        // The tinted row is the add-on the conversation's skill came from.
                        selectedId = components.firstOrNull { component ->
                            chosen != null && component.skills.any { it.id == chosen?.id }
                        }?.id
                    )
                }
                composable("composer-addons/{componentId}") { entry ->
                    val raw = entry.arguments?.getString("componentId").orEmpty()
                    val componentId = android.net.Uri.decode(raw)
                    val component = composerAddOnsViewModel.component(componentId)
                    val selected by chatViewModel.selectedSkill.collectAsState()
                    dev.musaed.app.ui.composer.AddOnDetailScreen(
                        component = component,
                        selectedSkillId = selected?.id,
                        onBack = { navController.popBackStack() },
                        onSelectSkill = { owner, skill ->
                            composerAddOnsViewModel.select(owner, skill)
                            navController.popBackStack("chat", inclusive = false)
                        },
                        onManage = { navController.navigate("addons") },
                        onConnectors = { navController.navigate("connectors") },
                        onAllSkills = {
                            navController.navigate(
                                "composer-addons/" + android.net.Uri.encode(componentId) + "/skills"
                            )
                        },
                        // The Files tab shows what was really installed: read the copy on disk.
                        readFile = { path ->
                            val recordId = componentId.removePrefix("plugin:")
                            Graph.extensions.find(recordId)?.let { record ->
                                Graph.extensions.readInstalledFile(record, path)
                            }
                        }
                    )
                }
                composable("composer-addons/{componentId}/skills") { entry ->
                    val raw = entry.arguments?.getString("componentId").orEmpty()
                    val componentId = android.net.Uri.decode(raw)
                    val component = composerAddOnsViewModel.component(componentId)
                    val selected by chatViewModel.selectedSkill.collectAsState()
                    dev.musaed.app.ui.composer.AddOnSkillsScreen(
                        component = component,
                        selectedSkillId = selected?.id,
                        onBack = { navController.popBackStack() },
                        onSelect = { owner, skill ->
                            composerAddOnsViewModel.select(owner, skill)
                            // Back to the chat, with the skill's `/token` in the composer.
                            navController.popBackStack("chat", inclusive = false)
                        },
                        onManage = { navController.navigate("addons") }
                    )
                }
                composable("addons") {
                    val imported by Graph.extensions.records.collectAsState()
                    AddOnsScreen(
                        viewModel = addOnsViewModel,
                        onBack = { navController.popBackStack() },
                        onOpenLocalSkills = { navController.navigate("skills") },
                        onOpenAddOn = { id -> navController.navigate("addon/${android.net.Uri.encode(id)}") },
                        importedCount = imported.size,
                        onOpenImported = { navController.navigate("extensions") },
                        onImportComponent = { source ->
                            navController.navigate("extensions-import?source=${android.net.Uri.encode(source)}")
                        }
                    )
                }
                composable("skills") { SkillsScreen(skillsViewModel) }
                composable("addon/{addOnId}") { entry ->
                    val raw = entry.arguments?.getString("addOnId").orEmpty()
                    dev.musaed.app.ui.addons.AddOnDetailScreen(
                        store = Graph.addOns,
                        addOnId = android.net.Uri.decode(raw),
                        onBack = { navController.popBackStack() },
                        onOpenConnectors = { navController.navigate("connectors") }
                    )
                }
                composable("extensions") {
                    dev.musaed.app.ui.extensions.ExtensionLibraryScreen(
                        store = Graph.extensions,
                        installer = Graph.extensionInstaller,
                        settings = Graph.settings,
                        onBack = { navController.popBackStack() },
                        onImport = { navController.navigate("extensions-import") }
                    )
                }
                composable(
                    route = "extensions-import?source={source}",
                    arguments = listOf(androidx.navigation.navArgument("source") { defaultValue = "" })
                ) { entry ->
                    dev.musaed.app.ui.extensions.ExtensionImportScreen(
                        installer = Graph.extensionInstaller,
                        store = Graph.extensions,
                        onBack = { navController.popBackStack() },
                        onOpenLibrary = { navController.navigate("extensions") },
                        initialSource = entry.arguments?.getString("source").orEmpty()
                    )
                }
                composable("github") {
                    dev.musaed.app.ui.github.GitHubScreen(viewModel = githubViewModel)
                }
                composable("connectors") {
                    dev.musaed.app.ui.connectors.ConnectorScreen(
                        viewModel = connectorViewModel,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable("settings") {
                    SettingsScreen(
                        viewModel = settingsViewModel,
                        onBack = { navController.popBackStack() },
                        onOpenConnectors = { navController.navigate("connectors") }
                    )
                }
                composable("projects") {
                    dev.musaed.app.ui.projects.ProjectsScreen(
                        viewModel = chatViewModel,
                        onBack = { navController.popBackStack() },
                        onOpenProject = { id -> navController.navigate("project/$id") }
                    )
                }
                composable("project/{projectId}") { entry ->
                    val projectId = entry.arguments?.getString("projectId").orEmpty()
                    dev.musaed.app.ui.projects.ProjectDetailScreen(
                        viewModel = chatViewModel,
                        projectId = projectId,
                        onBack = { navController.popBackStack() },
                        onOpenChat = { navController.popBackStack("chat", inclusive = false) },
                        onNewChat = { navController.popBackStack("chat", inclusive = false) }
                    )
                }
                composable("artifacts") {
                    dev.musaed.app.ui.artifacts.ArtifactsScreen(
                        store = dev.musaed.app.Graph.artifacts,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable("files") {
                    dev.musaed.app.ui.files.FilesScreen(
                        viewModel = filesViewModel,
                        artifacts = Graph.artifacts,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable("explore") {
                    dev.musaed.app.ui.explore.ExploreScreen(
                        onBack = { navController.popBackStack() },
                        onInstallFromGitHub = { navController.navigate("addons") },
                        onAddConnector = { navController.navigate("connectors") },
                        onBrowseGitHub = { navController.navigate("github") }
                    )
                }
            }
        }
    }

    if (showAccount) {
        AccountSheet(
            onDismiss = { showAccount = false },
            onSettings = {
                showAccount = false
                navController.navigate("settings")
            },
            onAddOns = {
                showAccount = false
                navController.navigate("addons")
            },
            onMessage = { text ->
                scope.launch { snackbar.showSnackbar(text) }
            }
        )
    }
}

@Composable
internal fun DrawerContent(
    conversations: List<Conversation>,
    currentId: String,
    onNewChat: () -> Unit,
    onOpenChat: (String) -> Unit,
    onDeleteChat: (String) -> Unit,
    onNavigate: (String) -> Unit,
    onAccount: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<Conversation?>(null) }
    val visible = conversations.filter {
        query.isBlank() || it.title.contains(query, ignoreCase = true)
    }

    ModalDrawerSheet(
        drawerContainerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.width(310.dp)
    ) {
        Column(Modifier.fillMaxSize()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                placeholder = { Text("بحث في المحادثات", style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )

            DrawerRow("محادثة جديدة", Icons.Outlined.Add, onClick = onNewChat)
            DrawerRow("المشاريع", Icons.Outlined.Folder) { onNavigate("projects") }
            DrawerRow("الملفات", Icons.AutoMirrored.Outlined.InsertDriveFile) { onNavigate("files") }
            DrawerRow("المخرجات", Icons.Outlined.Layers) { onNavigate("artifacts") }
            DrawerRow("استكشف (بيتا)", Icons.Outlined.Explore) { onNavigate("explore") }
            DrawerRow("الإضافات", Icons.Outlined.Extension) { onNavigate("addons") }
            DrawerRow("استيراد من GitHub", Icons.Outlined.CloudDownload) { onNavigate("extensions-import") }
            DrawerRow("مكتبة المكوّنات", Icons.Outlined.Inventory2) { onNavigate("extensions") }
            DrawerRow("المهارات", Icons.Outlined.AutoAwesome) { onNavigate("skills") }

            Text(
                "الأخيرة",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp)
            )

            LazyColumn(modifier = Modifier.weight(1f)) {
                items(visible, key = { it.id }) { conversation ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenChat(conversation.id) }
                            .background(
                                if (conversation.id == currentId)
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                                else MaterialTheme.colorScheme.surface
                            )
                            .padding(start = 20.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.ChatBubbleOutline,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            conversation.title,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { pendingDelete = conversation },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "حذف المحادثة",
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onAccount)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .background(MaterialTheme.colorScheme.primary, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "ع",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 10.dp)
                    ) {
                        Text("عبدالله", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "على الجهاز · مجاناً",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    pendingDelete?.let { conversation ->
        dev.musaed.app.ui.ConfirmDeleteDialog(
            title = "تحذف المحادثة؟",
            body = "«${conversation.title}» هتتشال من الجهاز ومش هترجع.",
            onConfirm = { onDeleteChat(conversation.id) },
            onDismiss = { pendingDelete = null }
        )
    }
}

@Composable
private fun DrawerRow(
    label: String,
    icon: ImageVector,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    NavigationDrawerItem(
        label = { Text(label, style = MaterialTheme.typography.bodyMedium) },
        icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp)) },
        selected = selected,
        onClick = onClick,
        colors = NavigationDrawerItemDefaults.colors(
            unselectedContainerColor = MaterialTheme.colorScheme.surface,
            selectedContainerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        modifier = Modifier.padding(horizontal = 10.dp)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountSheet(
    onDismiss: () -> Unit,
    onSettings: () -> Unit,
    onAddOns: () -> Unit,
    onMessage: (String) -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "ع",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
                Column(Modifier.padding(start = 12.dp)) {
                    Text("عبدالله أحمد", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "مش مسجل دخول · المفاتيح على جهازك",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            SheetRow("الإعدادات", Icons.Outlined.Settings, onSettings)
            SheetRow("اللغة", Icons.Outlined.Language) { onMessage("العربية (مصر) · English — v2") }
            SheetRow("مساعدة", Icons.Outlined.SupportAgent) { onMessage("مركز المساعدة في النسخة الجاية") }
            SheetRow("ترقية الخطة", Icons.Outlined.WorkspacePremium) {
                onMessage("مفيش خطط دلوقتي، بتدفع للمزوّد مباشرة")
            }
            SheetRow("التطبيقات والإضافات", Icons.Outlined.ShoppingBag, onAddOns)
            SheetRow("تسجيل الخروج", Icons.AutoMirrored.Outlined.Logout) {
                onMessage("مفيش حساب متوصل عشان تسجّل خروجه")
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun SheetRow(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
