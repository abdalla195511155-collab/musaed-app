package dev.musaed.app.data.extensions

/**
 * Who the app trusts, and what the badge means.
 *
 * The list ships inside the APK. A component can never put itself in it: the manifest's own
 * `verified` field is ignored everywhere, which is the defect the audit found in the add-on code
 * (a repo could write `"verified": true` into its manifest and show up with the badge).
 */
object TrustPolicy {

    /** Publishers whose repositories ship with the app. Add to this list in code, never from a repo. */
    private val PUBLISHERS = setOf(
        "musaed/addons",
        "musaed/skills"
    )

    fun isVerified(repoFullName: String): Boolean {
        val name = repoFullName.trim().lowercase()
        if (name.isEmpty()) return false
        return name in PUBLISHERS
    }

    /** Shown next to the badge, because a badge without this sentence overclaims. */
    const val BADGE_NOTE =
        "العلامة دي معناها إن الناشر في قائمة التطبيق الموثوقة، مش إن الكود اتراجع أمنيًا."

    const val COMMUNITY_NOTE =
        "المكوّن ده من ناشر مش في قائمة التطبيق، فبيتثبت كمجتمع: بيانات بس، من غير تنفيذ أي كود."
}

/** One file that will be written, with the exact text that will be written. */
data class PlannedFile(
    val path: String,
    val bytes: Long,
    val sha256: String,
    val text: String,
    val role: String
)

/**
 * Everything the review screen shows and the install writes. The plan is built before anything
 * touches the disk, so what is displayed is what gets installed.
 */
data class InstallPlan(
    val source: ExtensionSource,
    val commit: String,
    val kind: ComponentKind,
    val runtime: ComponentRuntime,
    val name: String,
    /** What the plugin calls itself, when its manifest says. Empty means use [name]. */
    val displayName: String = "",
    val description: String = "",
    val version: String = "",
    val componentId: String = "",
    val license: String = "",
    /** The values the plugin expects a person to supply, as its manifest declares them. */
    val userConfig: List<UserConfigField> = emptyList(),
    /** The plugins this one says it needs, as its manifest declares them. */
    val pluginDependencies: List<PluginDependency> = emptyList(),
    /** Whether the plugin asked to start enabled; a new install follows it. */
    val defaultEnabled: Boolean = true,
    /** Where the plugin's own page is, when its manifest says. */
    val homepage: String = "",
    /** The words the plugin tags itself with, shown in its details. */
    val keywords: List<String> = emptyList(),
    val reason: String = "",
    val files: List<PlannedFile> = emptyList(),
    val permissions: List<ExtensionPermission> = emptyList(),
    val endpoint: String = "",
    val tools: List<ExtensionTool> = emptyList(),
    /** Skills a Claude plugin brought, with the folder each one owns. */
    val skills: List<PluginSkill> = emptyList(),
    /** Commands a Claude plugin brought: a `/name` the user types, and its file. */
    val commands: List<PluginCommand> = emptyList(),
    /** Agents a Claude plugin brought: their own instructions, run through one tool. */
    val agents: List<PluginAgent> = emptyList(),
    /** MCP servers the plugin pre-configured, configured or not. */
    val connectors: List<DeclaredConnector> = emptyList(),
    val dependencies: List<ExtensionDependency> = emptyList(),
    val warnings: List<String> = emptyList(),
    /**
     * Things the plugin ships that this app reads but cannot yet run.
     *
     * The review says so before the install, because a person who installs a plugin expecting its
     * commands to work and finds out afterwards has been told the wrong thing by the screen.
     */
    val notImported: List<NotImported> = emptyList(),
    val risks: List<String> = emptyList(),
    val verified: Boolean = false,
    val refusal: Refusal? = null,
    /** Components found elsewhere in the repository when the pasted link pointed at its root. */
    val candidates: List<String> = emptyList(),
    /** Plugins a multi-plugin repository holds, with the counts the picker shows. */
    val pluginChoices: List<PluginChoice> = emptyList(),
    val existing: InstallRecord? = null
) {
    val id: String get() = componentId.ifBlank { source.componentId }
    val installable: Boolean get() = refusal == null && files.isNotEmpty()
    val totalBytes: Long get() = files.sumOf { it.bytes }
    val sensitive: List<ExtensionPermission>
        get() = permissions.filter { Capabilities.isSensitive(it.cap) }
    val shortCommit: String get() = commit.take(7)
}

enum class Change { ADDED, MODIFIED, REMOVED, SAME }

data class FileChange(val path: String, val change: Change, val bytes: Long = 0)

/** What an update would change: the files, and any capability that is new and must be asked again. */
data class InstallDiff(
    val added: List<FileChange> = emptyList(),
    val modified: List<FileChange> = emptyList(),
    val removed: List<FileChange> = emptyList(),
    val newPermissions: List<String> = emptyList(),
    val droppedPermissions: List<String> = emptyList(),
    val versionChange: String = ""
) {
    val hasChanges: Boolean
        get() = added.isNotEmpty() || modified.isNotEmpty() || removed.isNotEmpty() ||
            newPermissions.isNotEmpty()

    val fileCount: Int get() = added.size + modified.size + removed.size

    companion object {

        fun compute(record: InstallRecord?, plan: InstallPlan): InstallDiff {
            if (record == null) {
                return InstallDiff(
                    added = plan.files.map { FileChange(it.path, Change.ADDED, it.bytes) },
                    newPermissions = plan.permissions.map { it.cap },
                    versionChange = plan.version
                )
            }
            val active = record.active
            val old = (active?.files ?: emptyList()).associateBy { it.path }
            val fresh = plan.files.associateBy { it.path }

            val added = plan.files.filter { it.path !in old }
                .map { FileChange(it.path, Change.ADDED, it.bytes) }
            val modified = plan.files.filter { file ->
                val previous = old[file.path] ?: return@filter false
                previous.sha256.isNotEmpty() && previous.sha256 != file.sha256
            }.map { FileChange(it.path, Change.MODIFIED, it.bytes) }
            val removed = old.values.filter { it.path !in fresh }
                .map { FileChange(it.path, Change.REMOVED, it.bytes) }

            val oldCaps = record.permissions.map { it.cap }.toSet()
            val newCaps = plan.permissions.map { it.cap }
            return InstallDiff(
                added = added,
                modified = modified,
                removed = removed,
                newPermissions = newCaps.filter { it !in oldCaps },
                droppedPermissions = oldCaps.filter { it !in newCaps.toSet() }.toList(),
                versionChange = "${record.active?.version.orEmpty()} → ${plan.version}"
            )
        }
    }
}

/** A kind of file the plugin brings that the app does not run yet, and how many there are. */
data class NotImported(
    val kind: String,
    val count: Int,
    val example: String
) {
    /** The line the review screen shows, and the test asserts. */
    fun line(): String = when (kind) {
        COMMANDS -> "الأوامر: $count — مش بتتستورد لسه"
        AGENTS -> "الوكلاء: $count — مش بيتستوردوا لسه"
        HOOKS -> "الهوكس: $count — مش بيتستوردوا لسه"
        else -> "$kind: $count — مش مدعوم لسه"
    }

    companion object {
        const val COMMANDS = "commands"
        const val AGENTS = "agents"
        const val HOOKS = "hooks"
    }
}

/** The name a person sees: the plugin's own display name when it has one, its folder name otherwise. */
fun InstallPlan.shownName(): String = displayName.ifBlank { name }

/**
 * What the review says about the values a plugin expects.
 *
 * The app does not prompt for them yet, so the honest line names them and says so. A plugin whose
 * instructions depend on one of these would otherwise read as ready to use.
 */
fun InstallPlan.userConfigLines(): List<String> = userConfig.map { field ->
    val what = field.description.ifBlank { field.type }
    when {
        field.hasDefault -> "بيسأل عن ${field.key}: $what (القيمة الافتراضية ${field.default})"
        field.required -> "بيسأل عن ${field.key}: $what — مفيش قيمة افتراضية، ومش بيتسأل لسه"
        else -> "بيسأل عن ${field.key}: $what (اختياري)"
    }
}

/**
 * One line per plugin this one says it needs, said against what is installed here.
 *
 * A dependency the person does not have is the difference between a plugin that works and one
 * that half works, so the review names it before the install instead of after the first failure.
 */
fun InstallPlan.dependencyLines(installed: Set<String>): List<String> {
    val here = installed.map { it.trim().lowercase() }.toSet()
    return pluginDependencies.map { dependency ->
        if (dependency.name.lowercase() in here) {
            "بيعتمد على ${dependency.display} — متسطّب عندك"
        } else {
            "بيعتمد على ${dependency.display} — مش متسطّب، والإضافة مش هتشتغل من غيره"
        }
    }
}

/**
 * One line per server that expects headers this app cannot send.
 *
 * A server behind `Authorization` is a server that answers 401 here, so the review says which
 * ones before the install rather than letting the first tool call be the discovery. The values
 * themselves are never read: a header value in a repository is a published secret.
 */
fun InstallPlan.headerLines(): List<String> = connectors
    .filter { it.headerNames.isNotEmpty() }
    .map { connector ->
        "المخدم ${connector.name} بيطلب هيدرز (${connector.headerNames.joinToString("، ")}) " +
            "والتطبيق مش بيبعتها، فممكن يرفض الاتصال"
    }

/**
 * One line per server that expects to sign the user in.
 *
 * `oauth` on a server means Claude opens a sign-in and keeps the token. This app does not, so the
 * connector works only if the server answers without one; the review says which ones those are
 * instead of letting the person find out on the first tool call.
 */
fun InstallPlan.signInLines(): List<String> = connectors
    .filter { it.oauth }
    .map { connector ->
        "المخدم ${connector.name} بيسجّل الدخول بـ OAuth، والتطبيق مش بيعمل تسجيل دخول، " +
            "فممكن يرفض الاتصال"
    }

/** The lines for every kind the plugin brings and the app does not run. */
fun InstallPlan.notImportedLines(): List<String> = notImported.map { it.line() }

/** What the install brings that the app runs, said before the install rather than after. */
fun InstallPlan.commandLines(): List<String> = commands.map { command ->
    val hint = command.argumentHint.trim()
    if (hint.isEmpty()) "/${command.name}" else "/${command.name} $hint"
}

fun InstallPlan.agentLines(): List<String> = agents.map { agent ->
    val tools = agent.tools.filter { it.isNotBlank() }
    if (tools.isEmpty()) agent.name
    else "${agent.name} (بيسأل على: ${tools.joinToString("، ")})"
}
