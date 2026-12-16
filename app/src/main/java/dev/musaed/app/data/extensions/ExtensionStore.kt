package dev.musaed.app.data.extensions

import android.content.Context
import dev.musaed.app.data.DamageReport
import dev.musaed.app.data.DamagedData
import dev.musaed.app.data.JsonFile
import dev.musaed.app.data.StoredText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** One file of one installed version, as it was written. */
@Serializable
data class StoredFile(
    val path: String,
    val bytes: Long = 0,
    val sha256: String = ""
)

/** One installed version of a component, kept on disk so a rollback needs no network. */
@Serializable
data class StoredVersion(
    val version: String = "",
    val commit: String = "",
    val dir: String = "",
    val files: List<StoredFile> = emptyList(),
    val installedAt: Long = 0L
)

/**
 * The install record: what the user actually has on the device.
 *
 * This is the "user state" the design document keeps out of the manifest: which commit is active,
 * whether it is enabled, which capabilities were granted, and which versions are kept for rollback.
 */
@Serializable
data class InstallRecord(
    val id: String,
    val name: String,
    /** What the plugin calls itself, when its manifest says. Empty means use [name]. */
    val displayName: String = "",
    val description: String = "",
    /** The values the plugin expects a person to supply, as its manifest declared them. */
    val userConfig: List<UserConfigField> = emptyList(),
    /** Where the plugin's own page is, when its manifest said. */
    val homepage: String = "",
    /** The words the plugin tags itself with. */
    val keywords: List<String> = emptyList(),
    val type: String,
    val runtime: String,
    val source: String,
    val sourcePath: String = "",
    val ref: String = "",
    val commit: String,
    val enabled: Boolean = true,
    val verified: Boolean = false,
    val endpoint: String = "",
    val tools: List<ExtensionTool> = emptyList(),
    val skills: List<PluginSkill> = emptyList(),
    /** The plugin's `commands/`, which the composer offers as `/name`. */
    val commands: List<PluginCommand> = emptyList(),
    /** The plugin's `agents/`, which the model reaches through one tool. */
    val agents: List<PluginAgent> = emptyList(),
    val connectors: List<DeclaredConnector> = emptyList(),
    val permissions: List<ExtensionPermission> = emptyList(),
    val granted: List<String> = emptyList(),
    val versions: List<StoredVersion> = emptyList(),
    val installedAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    val active: StoredVersion? get() = versions.firstOrNull()
    val version: String get() = active?.version.orEmpty()
    val canRollback: Boolean get() = versions.size > 1
    val shortCommit: String get() = commit.take(7)
}

/** One line in the install log: what changed, when, and from which commit. */
@Serializable
data class InstallAuditEntry(
    val id: String = UUID.randomUUID().toString(),
    val componentId: String,
    val action: String,
    val commit: String = "",
    val detail: String = "",
    val at: Long = System.currentTimeMillis()
)

/**
 * Installed components: the records in `files/extensions.json`, the component's own files under
 * `files/ext/<id>/<version>/`.
 *
 * Source files are kept apart from app settings on purpose: uninstalling removes the folder and
 * the record, and never touches SharedPreferences, so an uninstall cannot take anything else with it.
 */
class ExtensionStore(filesDir: File) {

    constructor(context: Context) : this(context.applicationContext.filesDir)

    private val file = File(filesDir, "extensions.json")
    private val auditFile = File(filesDir, "install-audit.json")
    private val root = File(filesDir, "ext")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _damaged = MutableStateFlow<DamageReport?>(null)

    /** Set when the installed-components index could not be read. Shown instead of an empty list. */
    val damaged: StateFlow<DamageReport?> = _damaged.asStateFlow()

    fun dismissDamage() {
        _damaged.value = null
    }

    private val _records = MutableStateFlow(read())
    val records: StateFlow<List<InstallRecord>> = _records.asStateFlow()

    private val _audit = MutableStateFlow(readAudit())
    val audit: StateFlow<List<InstallAuditEntry>> = _audit.asStateFlow()

    private fun read(): List<InstallRecord> = (when (val stored = JsonFile.load(file)) {
        is StoredText.Ok -> runCatching {
            json.decodeFromString(ListSerializer(InstallRecord.serializer()), stored.text)
        }.getOrElse {
            _damaged.value = DamagedData.report("المكوّنات", file)
            emptyList()
        }
        is StoredText.Damaged -> {
            _damaged.value = DamagedData.report("المكوّنات", file)
            emptyList()
        }
        StoredText.Missing -> emptyList()
    })
        // Trust is derived on every read, never taken from what was stored: a record edited on
        // disk cannot grant itself the badge either.
        .map { it.copy(verified = TrustPolicy.isVerified(it.source)) }

    private fun write(list: List<InstallRecord>) {
        _records.value = list.sortedBy { it.name.lowercase() }
        runCatching {
            JsonFile.writeAtomic(file, json.encodeToString(ListSerializer(InstallRecord.serializer()), list))
        }
    }

    private fun readAudit(): List<InstallAuditEntry> = when (val stored = JsonFile.load(auditFile)) {
        is StoredText.Ok -> runCatching {
            json.decodeFromString(ListSerializer(InstallAuditEntry.serializer()), stored.text)
        }.getOrElse {
            _damaged.value = DamagedData.report("سجل التثبيت", auditFile)
            emptyList()
        }
        is StoredText.Damaged -> {
            _damaged.value = DamagedData.report("سجل التثبيت", auditFile)
            emptyList()
        }
        StoredText.Missing -> emptyList()
    }

    private fun log(entry: InstallAuditEntry) {
        _audit.value = (listOf(entry) + _audit.value).take(200)
        runCatching {
            JsonFile.writeAtomic(
                auditFile,
                json.encodeToString(ListSerializer(InstallAuditEntry.serializer()), _audit.value)
            )
        }
    }

    fun find(id: String): InstallRecord? = _records.value.firstOrNull { it.id == id }

    /** One file of the active version, read back for the prompt. Null when it is gone. */
    fun readInstalledFile(record: InstallRecord, path: String): String? {
        val version = record.active ?: return null
        val base = File(root, version.dir)
        val target = File(base, path)
        val basePath = base.canonicalPath
        if (!target.canonicalPath.startsWith(basePath + File.separator)) return null
        if (!target.isFile || target.length() > MAX_READ_BYTES) return null
        return runCatching { target.readText() }.getOrNull()
    }

    fun has(id: String): Boolean = find(id) != null

    /**
     * Writes the plan exactly as it was shown: the same files, the same commit. Returns the record.
     */
    fun install(plan: InstallPlan): InstallRecord {
        require(plan.installable) { "the plan cannot be installed" }
        val existing = find(plan.id)
        val dir = versionDir(plan)
        writeFiles(File(root, dir), plan.files)

        val stored = StoredVersion(
            version = plan.version,
            commit = plan.commit,
            dir = dir,
            files = plan.files.map { StoredFile(it.path, it.bytes, it.sha256) },
            installedAt = System.currentTimeMillis()
        )
        val record = InstallRecord(
            id = plan.id,
            name = plan.name,
            displayName = plan.displayName,
            description = plan.description,
            homepage = plan.homepage,
            keywords = plan.keywords,
            userConfig = plan.userConfig,
            type = plan.kind.name.lowercase(),
            runtime = plan.runtime.name.lowercase(),
            source = plan.source.fullName,
            sourcePath = plan.source.path,
            ref = plan.source.ref,
            commit = plan.commit,
            // A reinstall keeps the user's choice; a new install follows the plugin's own
            // defaultEnabled, so a plugin that asked to start off does not switch itself on.
            enabled = existing?.enabled ?: plan.defaultEnabled,
            verified = TrustPolicy.isVerified(plan.source.fullName),
            endpoint = plan.endpoint,
            tools = plan.tools,
            skills = plan.skills,
            // A command or an agent that is not carried into the record is installed on disk and
            // invisible to the composer and the model: the plugin would look installed and do
            // nothing, which is the failure the review screen exists to prevent.
            commands = plan.commands,
            agents = plan.agents,
            connectors = plan.connectors,
            permissions = plan.permissions,
            granted = plan.permissions.map { it.cap },
            versions = (listOf(stored) + (existing?.versions ?: emptyList())).take(MAX_VERSIONS),
            installedAt = existing?.installedAt ?: System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
        save(record)
        prune(record)
        log(
            InstallAuditEntry(
                componentId = record.id,
                action = if (existing == null) "install" else "update",
                commit = record.commit,
                detail = "${record.name} ${record.version} · ${record.granted.joinToString(",")}"
            )
        )
        return record
    }

    fun setEnabled(id: String, enabled: Boolean) {
        val record = find(id) ?: return
        save(record.copy(enabled = enabled, updatedAt = System.currentTimeMillis()))
        log(InstallAuditEntry(componentId = id, action = if (enabled) "enable" else "disable"))
    }

    /** Removes the record and every version folder. Nothing else on the device is touched. */
    fun uninstall(id: String) {
        val record = find(id) ?: return
        for (version in record.versions) {
            runCatching { File(root, version.dir).deleteRecursively() }
        }
        write(_records.value.filterNot { it.id == id })
        log(InstallAuditEntry(componentId = id, action = "uninstall", commit = record.commit))
    }

    /**
     * Goes back to the version kept before the current one. Returns the updated record, or null
     * when there is nothing to roll back to.
     */
    fun rollback(id: String): InstallRecord? {
        val record = find(id) ?: return null
        if (!record.canRollback) return null
        val current = record.versions.first()
        val previous = record.versions[1]
        val rotated = record.versions.drop(1) + current
        val updated = record.copy(
            commit = previous.commit,
            versions = rotated,
            updatedAt = System.currentTimeMillis()
        )
        save(updated)
        log(
            InstallAuditEntry(
                componentId = id,
                action = "rollback",
                commit = previous.commit,
                detail = "back to ${previous.version}"
            )
        )
        return updated
    }

    private fun save(record: InstallRecord) {
        val without = _records.value.filterNot { it.id == record.id }
        write(without + record.copy(verified = TrustPolicy.isVerified(record.source)))
    }

    /** Keeps at most [MAX_VERSIONS] copies on disk, and only those the record still lists. */
    private fun prune(record: InstallRecord) {
        val keep = record.versions.map { it.dir }.toSet()
        val dir = File(root, safeId(record.id))
        dir.listFiles()?.forEach { child ->
            val relative = "${safeId(record.id)}/${child.name}"
            if (relative !in keep) runCatching { child.deleteRecursively() }
        }
    }

    private fun versionDir(plan: InstallPlan): String =
        "${safeId(plan.id)}/${safeVersion(plan.version)}-${plan.commit.take(7).ifBlank { "local" }}"

    private fun writeFiles(base: File, files: List<PlannedFile>) {
        base.mkdirs()
        val basePath = base.canonicalPath
        for (planned in files) {
            val target = File(base, planned.path)
            val canonical = target.canonicalPath
            // The plan was validated, and it is checked again here: nothing is written outside
            // the component's own folder.
            require(canonical == basePath || canonical.startsWith(basePath + File.separator)) {
                "refusing to write outside the component folder: ${planned.path}"
            }
            target.parentFile?.mkdirs()
            target.writeText(planned.text)
        }
    }

    private fun safeId(id: String): String = id.lowercase().map { ch ->
        if (ch.isLetterOrDigit() || ch == '.' || ch == '-' || ch == '_') ch else '_'
    }.joinToString("")

    private fun safeVersion(version: String): String {
        val cleaned = version.map { ch -> if (ch.isLetterOrDigit() || ch == '.' || ch == '-') ch else '_' }
            .joinToString("")
        return cleaned.ifBlank { "unversioned" }
    }

    private companion object {
        const val MAX_VERSIONS = 3
        const val MAX_READ_BYTES = 128L * 1024
    }
}

/** The name a person sees for an installed component: its own, or the folder it came from. */
fun InstallRecord.shownName(): String = displayName.ifBlank { name }
