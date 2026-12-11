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
import dev.musaed.app.data.extensions.ExtensionGateway
import dev.musaed.app.data.extensions.ExtensionInstaller
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.ExtensionStore
import dev.musaed.app.data.extensions.HttpToolRunner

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
    lateinit var extensionGateway: ExtensionGateway
        private set
    lateinit var extensionSkills: ExtensionSkills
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
            extensions = ExtensionStore(app)
            extensionSkills = ExtensionSkills(
                records = { extensions.records.value },
                readFile = { record, path -> extensions.readInstalledFile(record, path) }
            )
            skills = SkillsRepository(app, extensionSkills)
            openAi = OpenAiClient()
            github = GitHubClient(tokenProvider = { settings.settings.value.githubToken })
            addOns = AddOnStore(app)
            installer = AddOnInstaller(github)
            extensionGateway = ExtensionGateway(
                records = { extensions.records.value },
                runner = HttpToolRunner(secrets = { settings.extensionSecret(it) })
            )
            mcp = McpRuntime(
                settings = settings,
                addOns = { addOns.addOns.value },
                imported = { extensions.records.value }
            )
            projects = ProjectStore(app)
            artifacts = ArtifactStore(app)
            audit = AuditStore(app)
            fileRecords = FileRecordStore(app)
            fileContent = ContentStore(app)
            ingest = FileIngestor(fileRecords, fileContent)
            extensionInstaller = ExtensionInstaller(
                github = github,
                appVersion = BuildConfig.VERSION_NAME,
                store = extensions
            )
            chat = ChatRepository(
                app, openAi, settings, skills, addOns, mcp, projects, audit,
                gateway = extensionGateway,
                pluginSkills = extensionSkills,
                artifacts = artifacts,
                fileRecords = fileRecords
            )
            initialized = true
        }
    }
}
