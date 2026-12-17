package dev.musaed.app.data.extensions

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A Claude plugin: a folder with `.claude-plugin/plugin.json`, skills under `skills/`, and
 * optional MCP servers in `.mcp.json` plus a `CONNECTORS.md` that documents them.
 *
 * Everything in this file is a claim by the author. The importer reads it to know what to look
 * for, then counts and hashes what is actually in the tree; nothing here is trusted as fact.
 */
data class ClaudePlugin(
    val name: String,
    /** `displayName`: what the plugin calls itself in a menu, when it says so. */
    val displayName: String = "",
    /**
     * `defaultEnabled`: Claude installs a plugin enabled or disabled as its manifest declares.
     * Absent means enabled, which is Claude's default.
     */
    val defaultEnabled: Boolean = true,
    val version: String = "",
    val description: String = "",
    val author: String = "",
    val homepage: String = "",
    val license: String = "",
    val keywords: List<String> = emptyList(),
    /**
     * Where the manifest says its components live, when it says so: `skills`, `commands`,
     * `agents`, `hooks`, `mcpServers`. A string or a list of strings; an inline object is a
     * different thing and is not read here.
     */
    val declared: Map<String, List<String>> = emptyMap(),
    /**
     * Components written inside the manifest itself rather than as files: a `commands` or `agents`
     * object holding one definition per entry. Counted, because the review has to say how many
     * there are, and this app does not run them either.
     */
    val inline: Map<String, Int> = emptyMap(),
    /**
     * `userConfig`: the values the plugin expects a person to supply, in the order it declares
     * them. Claude prompts at install and substitutes `${user_config.KEY}` wherever it appears.
     */
    val userConfig: List<UserConfigField> = emptyList(),
    /**
     * `dependencies`: the plugins that must be enabled for this one to work. Each entry is a bare
     * name, `name@marketplace`, or an object naming the marketplace and version as well.
     */
    val dependencies: List<PluginDependency> = emptyList()
)

/** One plugin another plugin says it needs. */
@Serializable
data class PluginDependency(
    val name: String,
    val marketplace: String = "",
    val version: String = ""
) {
    /** What the person sees: the name, and where it comes from when the manifest said. */
    val display: String get() = if (marketplace.isBlank()) name else "$name@$marketplace"
}

/** One value a plugin's manifest asks a person for. */
@Serializable
data class UserConfigField(
    val key: String,
    val description: String = "",
    val type: String = "string",
    val default: String = "",
    val required: Boolean = false
) {
    /** True when the plugin says what this should be, so it can be used without asking. */
    val hasDefault: Boolean get() = default.isNotBlank()
}

/** One skill inside a plugin: its folder, its entry file, and the files that belong to it. */
@Serializable
data class PluginSkill(
    val name: String,
    val description: String,
    val folder: String,
    val entryPath: String,
    val resources: List<String> = emptyList(),
    /**
     * Claude's `user-invocable: false`: the skill is the model's to use and is not offered in the
     * user's `/` list. Absent means true, which is the same default Claude has.
     */
    val userInvocable: Boolean = true,
    /** Claude's `when_to_use`: the situations the skill is for, shown next to the description. */
    val whenToUse: String = "",
    /** Claude's `argument-hint`: what to type after the skill's name. */
    val argumentHint: String = "",
    /** `disable-model-invocation: true`: the model may not reach for this one by itself. */
    val modelInvocable: Boolean = true,
    /** Claude's `model`: the skill runs on this model rather than the conversation's. */
    val model: String = "",
    /** Claude's `allowed-tools`: the tools the skill may use while it runs. */
    val allowedTools: List<String> = emptyList(),
    /** Claude's `context: fork`: the skill runs in its own context, not in the conversation's. */
    val fork: Boolean = false
)

/**
 * One command inside a plugin: a `/name` the user types, and the file behind it.
 *
 * A command is not a skill. Its body is the instruction the turn runs, and the words typed after
 * the name are the arguments the body asks for (`$ARGUMENTS`, or `$1` to `$9` one at a time).
 */
@Serializable
data class PluginCommand(
    val name: String,
    val description: String = "",
    /** `argument-hint`: what the person is expected to type after the name. */
    val argumentHint: String = "",
    val entryPath: String,
    /** `allowed-tools`: named here so the review can say what the app cannot give it. */
    val allowedTools: List<String> = emptyList(),
    /** `model`: the command asks for its own model rather than the conversation's. */
    val model: String = ""
)

/**
 * One agent inside a plugin: its own instructions, run away from the conversation.
 *
 * Claude runs an agent as a subagent with its own prompt and its own tools. Musaed has one
 * conversation, so an agent is offered to the model as a tool call and answers back in one result,
 * the same way a forked skill is.
 */
@Serializable
data class PluginAgent(
    val name: String,
    val description: String = "",
    val entryPath: String,
    /** `tools`: what it says it needs. Named on the review when this app cannot give it. */
    val tools: List<String> = emptyList(),
    /** `model`: the agent's own model, when it names one. */
    val model: String = ""
)

/** An MCP server a plugin pre-configures. An empty url means declared but not configured. */
@Serializable
data class DeclaredConnector(
    val name: String,
    val url: String = "",
    val type: String = "http",
    /**
     * The header names the server asks for, never their values: a value in a repository is a
     * secret someone published, and this app does not send headers at all.
     */
    val headerNames: List<String> = emptyList(),
    /**
     * True when the server declares `oauth`: it expects to sign the user in. This app has no
     * sign-in for a plugin's server, so the connector is imported as a plain url and the review
     * says the sign-in is missing rather than leaving it to the first failed call.
     */
    val oauth: Boolean = false
) {
    val configured: Boolean get() = url.isNotBlank()
    val host: String get() = if (configured) Hashing.hostOf(url) else ""
}

/** Where a repository that publishes plugins keeps its own catalog. */
const val MARKETPLACE_CATALOG = ".claude-plugin/marketplace.json"

/** A repository's own catalog of the plugins it publishes. */
data class Marketplace(val name: String = "", val plugins: List<MarketplaceEntry> = emptyList())

/** One plugin in that catalog: what it is called, and where its files are. */
data class MarketplaceEntry(
    val name: String,
    val displayName: String = "",
    val description: String = "",
    val path: String = "",
    val url: String = "",
    val elsewherePath: String = "",
    val sha: String = ""
)

/** One plugin a repository holds, as the picker shows it before anything is fetched. */
@Serializable
data class PluginChoice(
    val root: String,
    val name: String,
    val skills: Int,
    val files: Int,
    val hasScripts: Boolean,
    /** What the marketplace's own catalog calls it, when the repository ships one. */
    val displayName: String = "",
    val description: String = "",
    /**
     * Where the plugin really lives, when the catalog points at another repository at a pinned
     * sha. Empty url means its files are in this repository.
     */
    val elsewhereUrl: String = "",
    val elsewherePath: String = "",
    val elsewhereSha: String = ""
) {
    /** True when its files are in another repository. */
    val elsewhere: String
        get() = if (elsewhereUrl.isBlank()) "" else
            listOf(elsewhereUrl, elsewherePath, elsewhereSha).filter { it.isNotBlank() }.joinToString(" ")

    val installable: Boolean get() = elsewhereUrl.isBlank() && skills > 0
    val shownName: String get() = displayName.ifBlank { name }
}

/** What the importer found in a plugin folder, counted from the tree, not from the manifest. */
data class PluginScan(
    val plugin: ClaudePlugin,
    val skills: List<PluginSkill>,
    /** The plugin's `commands/`: `/name` in the composer, a file behind each one. */
    val commands: List<PluginCommand> = emptyList(),
    /** The plugin's `agents/`: offered to the model through one tool. */
    val agents: List<PluginAgent> = emptyList(),
    val connectors: List<DeclaredConnector>,
    val files: List<TreeFile>,
    val documentation: List<String> = emptyList(),
    val codeFiles: List<String> = emptyList(),
    val skippedForSize: Int = 0,
    val totalBytes: Long = 0
) {
    val configuredConnectors: List<DeclaredConnector> get() = connectors.filter { it.configured }
    val unconfiguredConnectors: List<DeclaredConnector> get() = connectors.filterNot { it.configured }
    val referenceCount: Int get() = skills.sumOf { it.resources.size }
}

/**
 * Reads `plugin.json`, `.mcp.json` and the skill folders out of a repository tree.
 *
 * The scan is deliberately built from the tree: the numbers the review screen shows are the
 * numbers of files that would actually be written, so a plugin cannot look smaller than it is.
 */
object ClaudePluginReader {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    const val PLUGIN_MANIFEST = ".claude-plugin/plugin.json"
    const val MCP_DESCRIPTOR = ".mcp.json"
    const val CONNECTORS_DOC = "CONNECTORS.md"

    /**
     * How much of a plugin's tree one install may carry.
     *
     * These were 60 files and 256 KB, and a real Claude skill is bigger than that: the pdf skill
     * ships eight scripts, docx and xlsx ship templates, and `small-business` in Anthropic's own
     * marketplace is 214 files across 44 skills. The cap is here so one import cannot fill the
     * phone, not so a real skill arrives half of itself.
     */
    const val MAX_FILES = 400
    const val MAX_FILE_BYTES = 512L * 1024

    /** The manifest keys that can name where a component lives. */
    val COMPONENT_KEYS = listOf("skills", "commands", "agents", "hooks", "mcpServers")

    /** Ignored when counting code, so a vendored folder cannot decide the classification. */
    private val SKIP_DIRS = listOf("node_modules/", ".git/", "dist/", "build/")

    fun parsePlugin(text: String): ClaudePlugin? {
        val element = runCatching { json.parseToJsonElement(text) }.getOrNull()
        val obj = element as? JsonObject ?: return null
        val name = obj.str("name").orEmpty().trim()
        if (name.isEmpty()) return null
        val author = when (val value = obj["author"]) {
            is JsonObject -> value.str("name").orEmpty()
            else -> obj.str("author").orEmpty()
        }
        val keywords = (obj["keywords"] as? JsonArray)
            ?.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
            .orEmpty()
        return ClaudePlugin(
            name = name,
            displayName = obj.str("displayName").orEmpty().trim(),
            defaultEnabled = !obj.str("defaultEnabled").orEmpty().trim()
                .equals("false", ignoreCase = true),
            version = obj.str("version").orEmpty().trim(),
            description = obj.str("description").orEmpty().trim(),
            author = author.trim(),
            homepage = obj.str("homepage").orEmpty().trim(),
            license = obj.str("license").orEmpty().trim(),
            keywords = keywords,
            declared = COMPONENT_KEYS.mapNotNull { key ->
                val paths = when (val value = obj[key]) {
                    is JsonArray -> value.mapNotNull {
                        runCatching { it.jsonPrimitive.content }.getOrNull()?.trim()
                    }
                    else -> obj.str(key).orEmpty().trim().let { if (it.isEmpty()) emptyList() else listOf(it) }
                }.filter { it.isNotEmpty() }
                if (paths.isEmpty()) null else key to paths
            }.toMap(),
            dependencies = (obj["dependencies"] as? JsonArray)?.mapNotNull { item ->
                when (item) {
                    is JsonObject -> {
                        val name = item.str("name").orEmpty().trim()
                        if (name.isEmpty()) null else PluginDependency(
                            name = name,
                            marketplace = item.str("marketplace").orEmpty().trim(),
                            version = item.str("version").orEmpty().trim()
                        )
                    }
                    else -> {
                        // `name` or `name@marketplace`, as a plain string.
                        val raw = runCatching { item.jsonPrimitive.content }.getOrNull().orEmpty().trim()
                        if (raw.isEmpty()) null else PluginDependency(
                            name = raw.substringBefore('@').trim(),
                            marketplace = raw.substringAfter('@', "").trim()
                        )
                    }
                }
            }.orEmpty(),
            userConfig = (obj["userConfig"] as? JsonObject)?.entries?.mapNotNull { (key, value) ->
                val field = value as? JsonObject ?: return@mapNotNull null
                UserConfigField(
                    key = key,
                    description = field.str("description").orEmpty().trim(),
                    type = field.str("type").orEmpty().ifBlank { "string" },
                    default = field.str("default").orEmpty(),
                    required = field.str("required").orEmpty().trim().equals("true", ignoreCase = true)
                )
            }.orEmpty(),
            inline = COMPONENT_KEYS.mapNotNull { key ->
                val count = when (val value = obj[key]) {
                    is JsonObject -> value.size
                    is JsonArray -> value.count { it is JsonObject }
                    else -> 0
                }
                if (count == 0) null else key to count
            }.toMap()
        )
    }

    /** Server names and urls, in file order, from a `.mcp.json`. */
    fun parseMcpServers(text: String): List<DeclaredConnector> {
        val element = runCatching { json.parseToJsonElement(text) }.getOrNull()
        val root = element as? JsonObject ?: return emptyList()
        val servers = (root["mcpServers"] as? JsonObject) ?: return emptyList()
        return servers.entries.mapNotNull { (name, value) ->
            val server = value as? JsonObject ?: return@mapNotNull null
            DeclaredConnector(
                name = name,
                url = server.str("url").orEmpty().trim(),
                type = server.str("type").orEmpty().ifBlank { "http" },
                headerNames = (server["headers"] as? JsonObject)?.keys.orEmpty().toList(),
                oauth = server["oauth"] is JsonObject
            )
        }
    }

    /**
     * The paths a manifest declares for one kind, resolved against the plugin root.
     *
     * A declared path is relative to the plugin, so `../shared/skills` is a real thing a plugin
     * may say. It is clamped to the repository: a path that climbs out of the tree is refused
     * rather than followed, and the caller is told by getting an empty list back.
     */
    fun declaredPaths(root: String, declared: List<String>, allPaths: Collection<String>): List<String> {
        val base = root.trim('/').split('/').filter { it.isNotEmpty() }
        return declared.mapNotNull { raw ->
            val parts = base.toMutableList()
            var escaped = false
            for (segment in raw.trim().trim('/').split('/')) {
                when (segment) {
                    "", "." -> Unit
                    ".." -> if (parts.isEmpty()) escaped = true else parts.removeAt(parts.size - 1)
                    else -> parts.add(segment)
                }
            }
            if (escaped) return@mapNotNull null
            val resolved = parts.joinToString("/")
            // A declared folder is real when something in the tree lives under it.
            if (allPaths.any { it == resolved || it.startsWith("$resolved/") }) resolved else null
        }.distinct()
    }

    /**
     * Everything the plugin holds under [root], from the tree alone. Resources are attached to
     * the skill whose folder they sit in, so the folder structure survives the install.
     */
    fun scan(
        files: List<TreeFile>,
        root: String,
        plugin: ClaudePlugin,
        connectors: List<DeclaredConnector>,
        maxFiles: Int = MAX_FILES,
        maxFileBytes: Long = MAX_FILE_BYTES
    ): PluginScan {
        val prefix = if (root.isBlank()) "" else "$root/"
        val scoped = files.filter { it.path.startsWith(prefix) && it.path != root }
        val byPath = scoped.associateBy { it.path }
        val code = scoped.filter { isCode(it.path) }.map { it.path }.take(20)

        // A manifest may put its skills somewhere other than `skills/`, including outside the
        // plugin's own folder. Those files are in the tree all the same, and a plugin whose skills
        // are declared elsewhere used to install with none.
        val declaredSkills = declaredPaths(root, plugin.declared["skills"].orEmpty(), files.map { it.path })
        val declaredSkillFiles = files.filter { file ->
            declaredSkills.any { file.path.startsWith("$it/") }
        }
        val considered = (scoped + declaredSkillFiles).distinctBy { it.path }
        val skillEntries = considered
            .filter { it.path.substringAfterLast('/').equals("SKILL.md", ignoreCase = true) }
            .sortedBy { it.path }
        val folders = skillEntries.map { it.path.substringBeforeLast('/') }

        // A file belongs to the deepest skill folder that holds it, so a skill's references stay
        // with that skill instead of being pooled at the plugin level.
        val skills = skillEntries.map { entry ->
            val folder = entry.path.substringBeforeLast('/')
            val resources = considered.filter { file ->
                file.path != entry.path &&
                    file.path.startsWith(if (folder.isEmpty()) "" else "$folder/") &&
                    folders.none { other -> other != folder && file.path.startsWith("$other/") } &&
                    !ComponentClassifier.isIgnored(file.path) &&
                    file.bytes <= maxFileBytes
            }.map { it.path }
            PluginSkill(
                name = folder.substringAfterLast('/').ifBlank { plugin.name },
                description = "",
                folder = folder,
                entryPath = entry.path,
                resources = resources
            )
        }

        // Commands and agents are files of their own, in `commands/` and `agents/` beside the
        // skills, or wherever the manifest says those two kinds live. Their names come from the
        // file here and from the front matter once the file is fetched, the same as a skill's.
        val commandFiles = componentFiles(considered, NotImported.COMMANDS, root, plugin)
        val agentFiles = componentFiles(considered, NotImported.AGENTS, root, plugin)
        val commands = commandFiles.map { path ->
            PluginCommand(name = path.substringAfterLast('/').removeSuffix(".md"), entryPath = path)
        }
        val agents = agentFiles.map { path ->
            PluginAgent(name = path.substringAfterLast('/').removeSuffix(".md"), entryPath = path)
        }

        val documentation = scoped
            .filter { it.path.substringAfterLast('/') in setOf("README.md", CONNECTORS_DOC, "LICENSE") }
            .map { it.path }
        val manifestPath = scoped.firstOrNull { it.path == prefix + PLUGIN_MANIFEST }?.path
        // `mcpServers` may be a path to a file rather than the default `.mcp.json`.
        val declaredMcp = declaredPaths(root, plugin.declared["mcpServers"].orEmpty(), files.map { it.path })
            .firstOrNull { it.endsWith(".json", ignoreCase = true) }
        val mcpPath = declaredMcp ?: scoped.firstOrNull { it.path == prefix + MCP_DESCRIPTOR }?.path

        // Files that belong to the plugin rather than to one skill. Anthropic's small-business
        // bundle keeps `shared/` at the plugin root and most of its 44 skills point into it; those
        // files are installed once, at the path the skill's own instructions name.
        val shared = scoped
            .filter { file ->
                folders.none { folder -> folder.isNotEmpty() && file.path.startsWith("$folder/") } &&
                    file.path.substringAfterLast('/') !in setOf("README.md", CONNECTORS_DOC, "LICENSE") &&
                    file.path != manifestPath &&
                    file.path != mcpPath &&
                    file.path.split('/').none { it.startsWith(".") } &&
                    !ComponentClassifier.isIgnored(file.path) &&
                    file.bytes <= maxFileBytes
            }
            .map { it.path }

        val ordered = buildList {
            skills.forEach { skill ->
                add(skill.entryPath)
                addAll(skill.resources)
            }
            addAll(shared)
            // Skills first on purpose. The install is capped by file count, and a plugin with forty
            // commands must not be able to push its own skills out of the install: the thing that
            // makes the plugin useful is the skill, and a command whose skill is missing is a
            // button that does nothing.
            addAll(commands.map { it.entryPath })
            addAll(agents.map { it.entryPath })
            addAll(documentation)
            if (mcpPath != null) add(mcpPath)
            if (manifestPath != null) add(manifestPath)
        }.distinct().filter { (byPath[it]?.bytes ?: 0L) <= maxFileBytes }

        val budgeted = ordered.take(maxFiles)
        val totalBytes = budgeted.sumOf { byPath[it]?.bytes ?: 0L }

        return PluginScan(
            plugin = plugin,
            skills = skills,
            commands = commands,
            agents = agents,
            connectors = connectors,
            files = budgeted.mapNotNull { byPath[it] },
            documentation = documentation,
            codeFiles = code,
            skippedForSize = (ordered.size - budgeted.size).coerceAtLeast(0),
            totalBytes = totalBytes
        )
    }

    /**
     * The `.md` files of one component kind: under `<root>/<kind>/`, or under a folder the manifest
     * declares for that kind. Only that kind's own folder is widened, so a `commands` path cannot
     * quietly pull a plugin's skills in as commands.
     */
    private fun componentFiles(
        considered: List<TreeFile>,
        kind: String,
        root: String,
        plugin: ClaudePlugin
    ): List<String> {
        val prefix = if (root.isBlank()) "" else "$root/"
        val declared = declaredPaths(root, plugin.declared[kind].orEmpty(), considered.map { it.path })
        return considered
            .filter { file ->
                file.path.endsWith(".md", ignoreCase = true) &&
                    (file.path.startsWith("$prefix$kind/") ||
                        declared.any { base -> file.path.startsWith("$base/") })
            }
            .map { it.path }
            .sorted()
    }

    /** True when the tree holds a Claude plugin manifest at [root]. */
    fun hasPlugin(files: List<TreeFile>, root: String): Boolean {
        val prefix = if (root.isBlank()) "" else "$root/"
        return files.any { it.path == prefix + PLUGIN_MANIFEST }
    }

    /**
     * The plugins in a repository, counted from the tree: folder name, skills, files, and whether
     * the plugin ships scripts. No manifest is fetched here, so a repository with twenty plugins
     * costs one call, and nothing is claimed that was not counted.
     */
    fun choices(files: List<TreeFile>): List<PluginChoice> {
        val roots = pluginRoots(files)
        return roots.map { root ->
            val prefix = "$root/"
            val scoped = files.filter { it.path.startsWith(prefix) }
            PluginChoice(
                root = root,
                name = root.substringAfterLast('/'),
                skills = scoped.count { it.path.substringAfterLast('/').equals("SKILL.md", true) },
                files = scoped.size,
                hasScripts = scoped.any { isCode(it.path) }
            )
        }.sortedBy { it.name.lowercase() }
    }

    /** True when [root] sits inside a plugin folder, so it is part of one rather than its own. */
    fun insideAnyPlugin(files: List<TreeFile>, root: String): Boolean =
        pluginRoots(files).any { plugin -> plugin.isNotEmpty() && root.startsWith("$plugin/") }

    /** Every folder in the tree that holds a Claude plugin manifest. */
    fun pluginRoots(files: List<TreeFile>): List<String> = files
        .filter { it.path.endsWith("/$PLUGIN_MANIFEST") || it.path == PLUGIN_MANIFEST }
        .map { it.path.removeSuffix("/$PLUGIN_MANIFEST").removeSuffix(PLUGIN_MANIFEST).trimEnd('/') }
        .distinct()
        .sorted()

    fun isCode(path: String): Boolean {
        if (SKIP_DIRS.any { path.startsWith(it) || path.contains("/$it") }) return false
        return ComponentClassifier.isCode(path)
    }

    /**
     * The name and description each skill's own front matter declares, once its file is in hand.
     *
     * The tree only knows folder names; the front matter is what the skill calls itself, and it
     * is what the skills list shows. Kept here so the importer and the composer's list agree.
     */
    fun refineSkills(
        skills: List<PluginSkill>,
        contents: Map<String, String>
    ): List<PluginSkill> = skills.map { skill ->
        val meta = contents[skill.entryPath]?.let { frontMatter(it) }.orEmpty()
        val invocable = meta["user-invocable"] ?: meta["user_invocable"]
        skill.copy(
            name = meta["name"]?.takeIf { it.isNotBlank() } ?: skill.name,
            // A skill that declares no description is described by the first thing its body says,
            // the same way the app's own skills are, instead of by the whole plugin's description.
            description = meta["description"]?.takeIf { it.isNotBlank() }
                ?: contents[skill.entryPath]?.let { FrontMatter.firstLine(it) }.orEmpty(),
            userInvocable = !invocable.orEmpty().trim().equals("false", ignoreCase = true),
            whenToUse = meta["when_to_use"] ?: meta["when-to-use"].orEmpty(),
            argumentHint = meta["argument-hint"] ?: meta["argument_hint"].orEmpty(),
            modelInvocable = !(meta["disable-model-invocation"] ?: meta["disable_model_invocation"])
                .orEmpty().trim().equals("true", ignoreCase = true),
            model = (meta["model"] ?: "").trim(),
            fork = (meta["context"] ?: "").trim().equals("fork", ignoreCase = true),
            allowedTools = (meta["allowed-tools"] ?: meta["allowed_tools"]).orEmpty()
                .split(',')
                .map { it.trim().trim('[', ']', '"', '\'') }
                .filter { it.isNotEmpty() }
        )
    }

    /** A command's own front matter, now that its file is fetched. */
    fun refineCommands(
        commands: List<PluginCommand>,
        contents: Map<String, String>
    ): List<PluginCommand> = commands.map { command ->
        val raw = contents[command.entryPath]
        val meta = raw?.let { frontMatter(it) }.orEmpty()
        command.copy(
            name = meta["name"]?.takeIf { it.isNotBlank() } ?: command.name,
            description = meta["description"]?.takeIf { it.isNotBlank() }
                ?: raw?.let { FrontMatter.firstLine(it) }.orEmpty(),
            argumentHint = (meta["argument-hint"] ?: meta["argument_hint"]).orEmpty(),
            model = (meta["model"] ?: "").trim(),
            allowedTools = listOfTools(meta["allowed-tools"] ?: meta["allowed_tools"])
        )
    }

    /**
     * An agent's own front matter. A description written as a folded block keeps its line breaks
     * here; the catalog is where it is cut to one line, so nothing is lost from the file.
     */
    fun refineAgents(
        agents: List<PluginAgent>,
        contents: Map<String, String>
    ): List<PluginAgent> = agents.map { agent ->
        val raw = contents[agent.entryPath]
        val meta = raw?.let { frontMatter(it) }.orEmpty()
        agent.copy(
            name = meta["name"]?.takeIf { it.isNotBlank() } ?: agent.name,
            description = (meta["description"] ?: "").trim(),
            model = (meta["model"] ?: "").trim(),
            tools = listOfTools(meta["tools"])
        )
    }

    /** A list written in front matter: `[Read, Grep]`, `Read, Grep`, or one name per line. */
    fun listOfTools(raw: String?): List<String> = raw.orEmpty()
        .trim().trim('[', ']')
        .split(',', '\n')
        .map { it.trim().trim('[', ']', '"', '\'') }
        .filter { it.isNotEmpty() }

    /** YAML front matter of a SKILL.md: quoted values, block scalars, lists, nested keys. */
    fun frontMatter(raw: String): Map<String, String> = FrontMatter.parse(raw)

    /**
     * `.claude-plugin/marketplace.json`: the repository's own list of the plugins it publishes.
     *
     * A plugin entry's `source` is either a folder in this repository (`./finance`) or another
     * repository pinned to a sha (`git-subdir` with url, path, ref and sha). The catalog says what
     * the repository intends, which is more than folder names can: a display name, a description,
     * and which of the entries are not here at all.
     */
    fun parseMarketplace(text: String): Marketplace? {
        val obj = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
        val plugins = (obj["plugins"] as? JsonArray)?.mapNotNull { item ->
            val entry = item as? JsonObject ?: return@mapNotNull null
            val name = entry.str("name").orEmpty().trim()
            if (name.isEmpty()) return@mapNotNull null
            val source = entry["source"]
            val local = when (source) {
                is JsonObject -> ""
                else -> runCatching { source?.jsonPrimitive?.content }.getOrNull().orEmpty().trim()
            }
            val git = source as? JsonObject
            MarketplaceEntry(
                name = name,
                displayName = entry.str("displayName").orEmpty().trim(),
                description = entry.str("description").orEmpty().trim(),
                path = local.removePrefix("./").trimEnd('/'),
                url = if (git != null && git.str("source").orEmpty() == "git-subdir") {
                    git.str("url").orEmpty()
                } else {
                    ""
                },
                elsewherePath = if (git != null) git.str("path").orEmpty() else "",
                sha = if (git != null) {
                    git.str("sha").orEmpty().ifBlank { git.str("ref").orEmpty() }
                } else {
                    ""
                }
            )
        }.orEmpty()
        return Marketplace(name = obj.str("name").orEmpty().trim(), plugins = plugins)
    }

    /**
     * The picker's list, from the catalog when the repository ships one and from the tree when it
     * does not. Counts always come from the tree, because the catalog is a claim and the tree is
     * what will actually be fetched.
     */
    fun catalog(files: List<TreeFile>, marketplace: Marketplace?): List<PluginChoice> {
        val scanned = choices(files).associateBy { it.root }
        if (marketplace == null || marketplace.plugins.isEmpty()) return choices(files)
        val fromCatalog = marketplace.plugins.map { entry ->
            val here = scanned[entry.path]
            PluginChoice(
                root = entry.path.ifBlank { entry.name },
                name = entry.name,
                skills = here?.skills ?: 0,
                files = here?.files ?: 0,
                hasScripts = here?.hasScripts ?: false,
                displayName = entry.displayName,
                description = entry.description,
                elsewhereUrl = entry.url,
                elsewherePath = entry.elsewherePath,
                elsewhereSha = entry.sha
            )
        }
        // A folder the catalog never mentions is still in the repository, so it is still offered.
        val named = fromCatalog.map { it.root }.toSet()
        val rest = scanned.values.filter { it.root !in named }
        return fromCatalog + rest
    }

    private fun JsonObject.str(key: String): String? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        return runCatching { element.jsonPrimitive.content }.getOrNull()
    }
}
