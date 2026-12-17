package dev.musaed.app

import android.content.Context
import dev.musaed.app.data.AddOnInstaller
import dev.musaed.app.data.AddOnStore
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.MemoryStore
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
import dev.musaed.app.data.extensions.ExtensionAgents
import dev.musaed.app.data.extensions.ExtensionCommands
import dev.musaed.app.data.extensions.ExtensionGateway
import dev.musaed.app.data.extensions.ExtensionInstaller
import dev.musaed.app.data.extensions.ExtensionSkills
import dev.musaed.app.data.extensions.ExtensionStore
import dev.musaed.app.data.extensions.HttpToolRunner
import dev.musaed.app.data.ocr.ScanReader
import dev.musaed.app.data.ocr.ScannedText
import dev.musaed.app.data.search.ExtractionQueue
import dev.musaed.app.data.search.FileIndex
import dev.musaed.app.data.search.FileWorkspace

/**
 * Tiny service locator. The app is small enough that a DI framework would add more
 * wiring than it removes; every screen reads its dependency from here through a
 * ViewModel factory.
 */
object Graph {
    /**
     * Every store below is built on first use, not at start-up.
     *
     * Construction is not free: each store reads and parses its JSON file, and the settings store
     * decrypts a blob through the Keystore. Doing all of that inside `Application.onCreate` put
     * every screen's data on the launch path whether or not the user ever opened that screen, so a
     * cold start paid for the whole app. A lazy delegate moves each cost to the screen that asks
     * for it, and nothing else changes: the same single instance is handed out, and tests that
     * call `Graph.init` and then read a field behave exactly as before.
     */
    val settings: SettingsStore by lazy { SettingsStore(app()) }
    val extensions: ExtensionStore by lazy { ExtensionStore(app()) }
    val extensionSkills: ExtensionSkills by lazy {
        ExtensionSkills(
            records = { extensions.records.value },
            readFile = { record, path -> extensions.readInstalledFile(record, path) },
            // What the user has actually set up, so a plugin's `~~category` can be answered.
            connected = { mcp.servers().map { server -> server.name }.toSet() }
        )
    }
    /** The commands an installed plugin brought, read from the installed copy like a skill's. */
    val extensionCommands: ExtensionCommands by lazy {
        ExtensionCommands(
            records = { extensions.records.value },
            readFile = { record, path -> extensions.readInstalledFile(record, path) }
        )
    }
    /** The agents an installed plugin brought, read from the installed copy. */
    val extensionAgents: ExtensionAgents by lazy {
        ExtensionAgents(
            records = { extensions.records.value },
            readFile = { record, path -> extensions.readInstalledFile(record, path) }
        )
    }
    val skills: SkillsRepository by lazy { SkillsRepository(app(), extensionSkills) }
    val openAi: OpenAiClient by lazy { OpenAiClient() }
    val github: GitHubClient by lazy { GitHubClient(tokenProvider = { settings.settings.value.githubToken }) }
    val addOns: AddOnStore by lazy { AddOnStore(app()) }
    val installer: AddOnInstaller by lazy { AddOnInstaller(github) }
    val extensionGateway: ExtensionGateway by lazy {
        ExtensionGateway(
            records = { extensions.records.value },
            runner = HttpToolRunner(secrets = { settings.extensionSecret(it) })
        )
    }
    val mcp: McpRuntime by lazy {
        McpRuntime(
            settings = settings,
            addOns = { addOns.addOns.value },
            imported = { extensions.records.value }
        )
    }
    val projects: ProjectStore by lazy { ProjectStore(app()) }
    /** What the app remembers between turns and chats; the chat reads the same instance. */
    val memory: MemoryStore by lazy { MemoryStore(app()) }
    val artifacts: ArtifactStore by lazy { ArtifactStore(app()) }
    val audit: AuditStore by lazy { AuditStore(app()) }
    val fileRecords: FileRecordStore by lazy { FileRecordStore(app()) }
    val fileContent: ContentStore by lazy { ContentStore(app()) }
    /** The text read out of every file once, and the full-text search over it. */
    val fileIndex: FileIndex by lazy { FileIndex(app()) }
    val extractionQueue: ExtractionQueue by lazy { ExtractionQueue(app()) }
    /**
     * Reads the files in the background and answers the Files screen's search. One instance, so
     * the queue, the index and the screen's view of both cannot disagree.
     */
    val fileWorkspace: FileWorkspace by lazy {
        FileWorkspace(
            records = fileRecords,
            artifacts = artifacts,
            index = fileIndex,
            queue = extractionQueue,
            // The recognizer is on the device and offline: a scanned statement is read on this
            // background pass, and what it read lands in the same index as a normal document.
            scanner = object : ScanReader {
                override suspend fun read(file: java.io.File, mime: String) =
                    ScannedText.read(app(), file, mime)
            }
        )
    }
    val ingest: FileIngestor by lazy {
        FileIngestor(fileRecords, fileContent) { record -> fileWorkspace.onStored(record) }
    }
    val extensionInstaller: ExtensionInstaller by lazy {
        ExtensionInstaller(
            github = github,
            appVersion = BuildConfig.VERSION_NAME,
            store = extensions
        )
    }
    val chat: ChatRepository by lazy {
        ChatRepository(
            app(), openAi, settings, skills, addOns, mcp, projects, audit,
            gateway = extensionGateway,
            pluginSkills = extensionSkills,
            pluginCommands = extensionCommands,
            pluginAgents = extensionAgents,
            artifacts = artifacts,
            fileRecords = fileRecords,
            fileWorkspace = fileWorkspace,
            memory = memory
        )
    }

    /** The application context, for the few screens that hand it to a picker or a resolver. */
    lateinit var appContext: Context
        private set

    private fun app(): Context {
        check(::appContext.isInitialized) { "Graph.init was not called" }
        return appContext
    }

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            appContext = context.applicationContext
            initialized = true
        }
    }
}
