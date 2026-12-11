package dev.musaed.app

import android.content.Context
import dev.musaed.app.data.AddOnInstaller
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.AuditStore
import dev.musaed.app.data.ChatRepository
import dev.musaed.app.data.ContentStore
import dev.musaed.app.data.FileIngestor
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.GitHubClient
import dev.musaed.app.data.McpRuntime
import dev.musaed.app.data.ProjectStore
import dev.musaed.app.data.OpenAiClient
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.SkillsRepository
import dev.musaed.app.data.extensions.ExtensionInstaller
import dev.musaed.app.data.extensions.ExtensionStore

/**
 * Tiny service locator. The app is small enough that a DI framework would add more
 * wiring than it removes; every screen reads its dependency from here through a
 * ViewModel factory.
 */
object Graph {
    lateinit var settings: SettingsStore
        private set
    lateinit var skills: SkillsRepository
        private set
    lateinit var openAi: OpenAiClient
        private set
    lateinit var chat: ChatRepository
        private set
    lateinit var github: GitHubClient
        private set
    lateinit var addOns: AddOnStore
        private set
    lateinit var installer: AddOnInstaller
        private set
    lateinit var mcp: McpRuntime
        private set
    lateinit var projects: ProjectStore
        private set
    lateinit var artifacts: ArtifactStore
        private set
    lateinit var audit: AuditStore
        private set
    lateinit var extensions: ExtensionStore
        private set
    lateinit var extensionInstaller: ExtensionInstaller
        private set

    /** The files the user brought in, their bytes, and the path that puts them there. */
    lateinit var fileRecords: FileRecordStore
        private set
    lateinit var fileContent: ContentStore
        private set
    lateinit var ingest: FileIngestor
        private set

    /** The application context, for the few screens that hand it to a picker or a resolver. */
    lateinit var appContext: Context
        private set

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val app = context.applicationContext
            appContext = app
            settings = SettingsStore(app)
            skills = SkillsRepository(app)
            openAi = OpenAiClient()
            github = GitHubClient(tokenProvider = { settings.settings.value.githubToken })
            addOns = AddOnStore(app)
            installer = AddOnInstaller(github)
            mcp = McpRuntime(addOns, settings)
            projects = ProjectStore(app)
            artifacts = ArtifactStore(app)
            audit = AuditStore(app)
            fileRecords = FileRecordStore(app)
            fileContent = ContentStore(app)
            ingest = FileIngestor(fileRecords, fileContent)
            extensions = ExtensionStore(app)
            extensionInstaller = ExtensionInstaller(
                github = github,
                appVersion = BuildConfig.VERSION_NAME,
                store = extensions
            )
            chat = ChatRepository(app, openAi, settings, skills, addOns, mcp, projects, audit)
            initialized = true
        }
    }
}
