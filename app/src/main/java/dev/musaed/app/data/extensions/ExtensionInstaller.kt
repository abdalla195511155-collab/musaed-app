package dev.musaed.app.data.extensions

import dev.musaed.app.BuildConfig
import dev.musaed.app.data.GitHubClient
import dev.musaed.app.data.GitHubException
import dev.musaed.app.data.GitHubText
import dev.musaed.app.data.RepoRef
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest

/**
 * Steps 1 to 5 of the import lifecycle: parse the link, read the repository, decide what it is,
 * fetch only what would be installed, and hand back a plan for the review screen.
 *
 * Nothing here writes to the device and nothing here executes a file from the repository. The
 * only writes happen later, in [ExtensionStore.install], from the very plan that was shown.
 */
class ExtensionInstaller(
    private val github: GitHubClient,
    private val appVersion: String = BuildConfig.VERSION_NAME,
    private val store: ExtensionStore? = null
) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun analyse(input: String): InstallPlan {
        // `plugin@owner/repo` is the install unit Claude uses. This app has no list of
        // marketplaces, so the repository is named outright and the plugin is resolved in its
        // catalog below.
        val spec = ExtensionUrl.parsePluginSpec(input)
        var source = spec?.source ?: ExtensionUrl.parseOrThrow(input)
        val repoRef = RepoRef(source.owner, source.repo)

        val info = try {
            github.repo(repoRef)
        } catch (e: GitHubException) {
            throw ExtensionException(arabicFor(e))
        }

        val branch = source.ref.ifBlank { info.defaultBranch }
        val commit = try {
            github.resolveCommit(repoRef, branch)
        } catch (e: GitHubException) {
            throw ExtensionException(arabicFor(e))
        } ?: throw ExtensionException("مفيش فرع اسمه \"$branch\" في الريبو ده.")

        val tree = try {
            github.tree(repoRef, commit)
        } catch (e: GitHubException) {
            throw ExtensionException(arabicFor(e))
        }
        val files = tree.filter { !it.isDir }.map { TreeFile(it.path, it.size, it.sha) }
        if (files.isEmpty()) throw ExtensionException("الريبو ده فاضي.")

        if (spec != null) {
            val catalog = marketplace(repoRef, commit, files)
            val choices = ClaudePluginReader.catalog(files, catalog)
            val wanted = choices.firstOrNull { it.name.equals(spec.plugin, ignoreCase = true) }
                ?: choices.firstOrNull { it.shownName.equals(spec.plugin, ignoreCase = true) }
            // Its files are in another repository at a pinned sha. That is a source, not a
            // refusal: read it there, at exactly that commit, and plan from it.
            if (wanted != null && wanted.elsewhereUrl.isNotBlank()) {
                val follow = followSource(wanted)
                if (follow != null) return analyse(follow)
            }

            val refusal = when {
                wanted == null -> Refusal(
                    title = "مفيش بلجن اسمه \"${spec.plugin}\" في الريبو ده",
                    reason = if (choices.isEmpty()) {
                        "الريبو ده مفيش فيه كتالوج بلجنات ولا فولدرات بلجن، فمفيش اسم يتنفذ."
                    } else {
                        "الكتالوج فيه: " + choices.take(12).joinToString("، ") { it.name } + "."
                    },
                    alternative = "الصق لينك الريبو وهتلاقي القائمة، أو اكتب الاسم زي ما هو في الكتالوج."
                )
                wanted.elsewhereUrl.isNotBlank() -> Refusal(
                    title = "مش عارف أوصل لبلجن ${spec.plugin}",
                    reason = "الكتالوج بيشير لـ ${wanted.elsewhere}، واللينك ده مش ريبو GitHub ينفع نقراه.",
                    alternative = "هات لينك الريبو اللي فيه ملفاته بنفسك."
                )
                else -> null
            }
            if (refusal != null) {
                val looked = ComponentClassifier.classify(files, source.path)
                return basePlan(source, commit, looked.copy(refusal = refusal), files = emptyList())
                    .copy(
                        name = info.fullName.substringAfter('/'),
                        description = info.description.orEmpty(),
                        existing = store?.find(source.componentId),
                        pluginChoices = choices
                    )
            }
            // Its own folder in this repository: install that folder, as if it were picked.
            source = source.copy(path = wanted!!.root)
        }

        val detection = ComponentClassifier.classify(files, source.path)
        val byPath = files.associateBy { it.path }
        val warnings = mutableListOf<String>()
        val risks = mutableListOf<String>()

        if (detection.refusal != null) {
            // A repository that holds Claude plugins answers with the plugins, counted from the
            // tree, so the screen can offer them instead of refusing the whole repository.
            // A repository that publishes a catalog says what its plugins are called and where
            // they live; the tree is still counted, because that is what would be fetched.
            val catalog = marketplace(repoRef, commit, files)
            val choices = ClaudePluginReader.catalog(files, catalog)
            if (choices.isNotEmpty() && !ClaudePluginReader.hasPlugin(files, source.path)) {
                val named = choices.take(12).joinToString("، ") { "${it.name} (${it.skills} مهارة)" } +
                    if (choices.size > 12) " وغيرها" else ""
                return basePlan(source, commit, detection, files = emptyList()).copy(
                    name = info.fullName.substringAfter('/'),
                    description = info.description.orEmpty(),
                    warnings = warnings,
                    risks = risks,
                    existing = store?.find(source.componentId),
                    pluginChoices = choices,
                    refusal = Refusal(
                        title = "الريبو ده فيه ${choices.size} بلجن، مش بلجن واحد",
                        reason = "اللينك بيشير لجذر الريبو، والبلجنات جواه فولدرات منفصلة. " +
                            "اللي لقيتها: $named.",
                        alternative = if (choices.any { it.installable }) {
                            "اختار بلجن من القائمة تحت وهتلاقي كل ملفاته وأذوناته قبل التثبيت."
                        } else {
                            "مفيش بلجن في الريبو ده فيه SKILL.md، فمفيش مهارة تتستورد منه. " +
                                "لو ده سيرفر MCP، استورد عنوانه من شاشة الكونكتورز."
                        }
                    )
                )
            }

            // Any other repository root: name the folders that can be imported, but never offer a
            // skill folder that belongs to a plugin as if it were a separate component.
            val candidates = if (source.path.isBlank()) {
                ComponentClassifier.discover(files)
                    .filter { it.supported && it.root.isNotBlank() }
                    .filterNot { ClaudePluginReader.insideAnyPlugin(files, it.root) }
                    .map { it.root }
                    .take(8)
            } else {
                emptyList()
            }
            val refusal = if (candidates.isNotEmpty()) {
                Refusal(
                    title = "الريبو ده فيه ${candidates.size} مكوّن جوه فولدرات",
                    reason = "مفيش مكوّن واحد في جذر الريبو. المكوّنات اللي لقيتها: " +
                        candidates.joinToString("، ") + ".",
                    alternative = "الصق لينك الفولدر اللي عايزه، زي " +
                        "https://github.com/${source.fullName}/tree/${source.ref.ifBlank { info.defaultBranch }}/${candidates.first()}"
                )
            } else {
                detection.refusal
            }
            return basePlan(source, commit, detection.copy(refusal = refusal), files = emptyList())
                .copy(
                    name = info.fullName.substringAfter('/'),
                    description = info.description.orEmpty(),
                    warnings = warnings,
                    risks = risks,
                    candidates = candidates,
                    existing = store?.find(source.componentId)
                )
        }

        val manifestPath = detection.manifestPath
        val plan = when {
            manifestPath.endsWith(ClaudePluginReader.PLUGIN_MANIFEST) ->
                planFromClaudePlugin(source, commit, detection, repoRef, byPath, warnings)

            manifestPath.endsWith("musaed.extension.json") || manifestPath.endsWith("addon.json") ||
                manifestPath.endsWith("manifest.json") ->
                planFromManifest(source, commit, detection, repoRef, byPath, warnings, risks)

            detection.kind == ComponentKind.CONNECTOR ->
                planFromMcp(source, commit, detection, repoRef, byPath, warnings)

            detection.kind == ComponentKind.SKILL ->
                planFromSkill(source, commit, detection, repoRef, byPath, warnings)

            else -> basePlan(source, commit, detection, files = emptyList())
                .copy(
                    name = info.fullName.substringAfter('/'),
                    description = info.description.orEmpty()
                )
        }

        return plan.copy(
            warnings = (plan.warnings + warnings).distinct(),
            risks = (plan.risks + risks).distinct(),
            existing = store?.find(plan.id)
        )
    }

    // --- manifest ----------------------------------------------------------------

    private suspend fun planFromManifest(
        source: ExtensionSource,
        commit: String,
        detection: Detection,
        repoRef: RepoRef,
        byPath: Map<String, TreeFile>,
        warnings: MutableList<String>,
        risks: MutableList<String>
    ): InstallPlan {
        val text = fetch(repoRef, detection.manifestPath, commit, byPath)
        val parsed = ManifestParser.parse(text, appVersion)
        if (parsed is ManifestResult.Invalid) {
            return basePlan(source, commit, detection, files = emptyList()).copy(
                name = source.repo,
                refusal = Refusal(
                    title = "المانيفست مرفوض",
                    reason = parsed.message,
                    alternative = "اطلب من المؤلف يصلّح المانيفست. ولو الريبو فيه SKILL.md، " +
                        "ممكن يتستورد كمهارة نصية من غير مانيفست."
                )
            )
        }
        val manifest = (parsed as ManifestResult.Valid).manifest
        if (manifest.type == ComponentKind.CODE) {
            return basePlan(source, commit, detection, files = emptyList()).copy(
                name = manifest.name,
                refusal = Refusal(
                    title = "المكوّن ده شيفرة",
                    reason = "المانيفست بيقول إن النوع code، والتطبيق مش بيشغّل شيفرة من ريبو GitHub.",
                    alternative = "أقرب طريق: المؤلف ينشر المكوّن كسيرفر MCP بعيد، وتستورد عنوانه ككونكتور."
                )
            )
        }

        val needed = mutableListOf<String>()
        if (manifest.entryFile.isNotBlank()) needed += manifest.entryFile
        needed += manifest.resources.map { it.path }

        val planned = mutableListOf<PlannedFile>()
        for (path in needed.distinct()) {
            val body = fetch(repoRef, path, commit, byPath)
            val sha = Hashing.sha256(body)
            val declared = manifest.integrity.firstOrNull { it.path == path }
            if (declared != null && declared.sha256.isNotBlank() && declared.sha256 != sha) {
                return basePlan(source, commit, detection, files = emptyList()).copy(
                    name = manifest.name,
                    refusal = Refusal(
                        title = "التجزئة مش مطابقة",
                        reason = "الملف $path تجزئته مختلفة عن اللي في المانيفست، فمش هثبته.",
                        alternative = "اطلب من المؤلف يعيد نشر المكوّن بتجزئة صح."
                    )
                )
            }
            planned += PlannedFile(
                path = path,
                bytes = body.toByteArray(Charsets.UTF_8).size.toLong(),
                sha256 = sha,
                text = body,
                role = if (path == manifest.entryFile) "entry" else "resource"
            )
        }

        planned += PlannedFile(
            path = detection.manifestPath,
            bytes = text.toByteArray(Charsets.UTF_8).size.toLong(),
            sha256 = Hashing.sha256(text),
            text = text,
            role = "manifest"
        )

        if (manifest.repo.isNotBlank() && !manifest.repo.equals(source.fullName, ignoreCase = true)) {
            warnings += "المصدر المكتوب في المانيفست (${manifest.repo}) مش نفس الريبو اللي بتستورده."
        }
        if (manifest.sourceCommit.isNotBlank() && !commit.startsWith(manifest.sourceCommit)) {
            warnings += "الـ commit في المانيفست (${manifest.sourceCommit.take(7)}) مش نفس الـ commit اللي هيتثبت (${commit.take(7)})."
        }
        if (manifest.license.isBlank()) warnings += "المكوّن مش بيقول ترخيصه."
        if (detection.codeFiles.isNotEmpty()) {
            warnings += "الريبو فيه ملفات شيفرة (${detection.codeFiles.first()}) ومش هتتثبت ومش هتتنفذ."
        }
        addDependencyWarnings(manifest.dependencies, warnings)

        val plan = basePlan(
            source = source,
            commit = commit,
            detection = detection.copy(kind = manifest.type, runtime = manifest.runtime),
            files = planned
        ).copy(
            name = manifest.name,
            description = manifest.description,
            version = manifest.version,
            componentId = manifest.id,
            license = manifest.license,
            permissions = manifest.permissions,
            endpoint = manifest.entryEndpoint,
            tools = manifest.tools,
            dependencies = manifest.dependencies
        )
        addCommonRisk(plan, risks)
        return plan
    }

    // --- Claude plugin -----------------------------------------------------------

    /**
     * A Claude plugin: `.claude-plugin/plugin.json`, every SKILL.md under it with its own
     * references, and the MCP servers `.mcp.json` pre-configures.
     *
     * The counts on the review screen come from the tree, never from the manifest: a plugin
     * cannot claim to be smaller than it is. Code anywhere in the plugin is a refusal, because
     * the app will not install a skill whose scripts it cannot run.
     */
    private suspend fun planFromClaudePlugin(
        source: ExtensionSource,
        commit: String,
        detection: Detection,
        repoRef: RepoRef,
        byPath: Map<String, TreeFile>,
        warnings: MutableList<String>
    ): InstallPlan {
        val pluginText = fetch(repoRef, detection.manifestPath, commit, byPath)
        val plugin = ClaudePluginReader.parsePlugin(pluginText)
            ?: return basePlan(source, commit, detection, files = emptyList()).copy(
                name = source.repo,
                refusal = Refusal(
                    title = "ملف plugin.json مش مفهوم",
                    reason = "الملف ${detection.manifestPath} مش JSON سليم أو مفيهوش اسم للبلجن.",
                    alternative = "اطلب من المؤلف يصلّح الملف، أو استورد الريبو كمهارة عادية لو فيه SKILL.md."
                )
            )

        val rootPrefix = detection.manifestPath
            .removeSuffix(ClaudePluginReader.PLUGIN_MANIFEST)
            .trimEnd('/')
        val mcpPath = if (rootPrefix.isEmpty()) ClaudePluginReader.MCP_DESCRIPTOR
        else "$rootPrefix/${ClaudePluginReader.MCP_DESCRIPTOR}"

        val connectors = if (byPath.containsKey(mcpPath)) {
            val text = fetch(repoRef, mcpPath, commit, byPath)
            ClaudePluginReader.parseMcpServers(text)
        } else {
            emptyList()
        }

        val scan = ClaudePluginReader.scan(
            files = byPath.values.map { TreeFile(it.path, it.bytes, it.sha) },
            root = rootPrefix,
            plugin = plugin,
            connectors = connectors
        )

        // A plugin with scripts is installed, not refused. What its code can actually do on a
        // phone is said in one line, per language, instead of the whole bundle being turned away:
        // the pdf, docx, pptx and xlsx skills all ship Python, and Python is the one runtime this
        // app has.
        if (scan.codeFiles.isNotEmpty()) {
            warnings += scriptsLine(scan.codeFiles)
        }

        if (scan.skills.isEmpty()) {
            return basePlan(source, commit, detection, files = emptyList()).copy(
                name = plugin.name,
                description = plugin.description,
                version = plugin.version,
                refusal = Refusal(
                    title = "البلجن مفيهوش مهارات",
                    reason = "plugin.json موجود، بس مفيش أي SKILL.md في أي فولدر تحته.",
                    alternative = "اتأكد إن اللينك بيشير لفولدر البلجن نفسه، زي " +
                        "https://github.com/${source.fullName}/tree/${source.ref.ifBlank { "main" }}/${rootPrefix.ifBlank { "finance" }}"
                )
            )
        }

        val planned = mutableListOf<PlannedFile>()
        var total = 0L
        var binary = 0
        for (file in scan.files) {
            // A real skill's folder also holds things that are not text: a template image, a
            // font, a sample workbook. Those cannot be written as text, so they are counted and
            // named rather than stopping the whole install on the first one.
            val body = runCatching { fetch(repoRef, file.path, commit, byPath) }.getOrNull()
            if (body == null) {
                binary++
                continue
            }
            val bytes = body.toByteArray(Charsets.UTF_8).size.toLong()
            if (total + bytes > MAX_PLUGIN_BYTES) {
                warnings += "وقفنا عند ${MAX_PLUGIN_BYTES / (1024 * 1024)} م.ب: الباقي مش هيتثبت."
                break
            }
            total += bytes
            planned += PlannedFile(
                path = file.path,
                bytes = bytes,
                sha256 = Hashing.sha256(body),
                text = body,
                role = when {
                    file.path.endsWith("SKILL.md", true) -> "skill"
                    file.path.endsWith(ClaudePluginReader.PLUGIN_MANIFEST) -> "manifest"
                    file.path.endsWith(ClaudePluginReader.MCP_DESCRIPTOR) -> "connector"
                    file.path.substringAfterLast('/') in setOf("README.md", ClaudePluginReader.CONNECTORS_DOC, "LICENSE") -> "doc"
                    else -> "resource"
                }
            )
        }

        if (binary > 0) {
            warnings += "$binary ملف مش نصي (صورة أو قالب) ومش هيتثبت مع البلجن."
        }

        // The skill's own name and description come from its front matter, now that it is fetched.
        val fetched = planned.associate { it.path to it.text }
        val refined = ClaudePluginReader.refineSkills(scan.skills, fetched)
        // A command and an agent describe themselves the same way, in their own front matter.
        val refinedCommands = ClaudePluginReader.refineCommands(scan.commands, fetched)
        val refinedAgents = ClaudePluginReader.refineAgents(scan.agents, fetched)

        // An agent says which tools it wants. Those names are Claude's, not this app's, so the
        // review says which ones the agent asks for instead of quietly handing it none: an agent
        // that silently loses its tools answers worse, and the person would have no way to know.
        val agentTools = refinedAgents.flatMap { it.tools }.filter { it.isNotBlank() }.distinct()
        if (agentTools.isNotEmpty()) {
            warnings += "الوكلاء بيطلبوا أدوات: ${agentTools.joinToString("، ")}. " +
                "الأدوات دي مش موجودة جوه التطبيق، فالوكيل بيشتغل من غيرها وبيقلك لو النتيجة ناقصة."
        }

        val permissions = scan.configuredConnectors
            .map { ExtensionPermission(Capabilities.hostCap(it.host), "الاتصال بسيرفر ${it.name}") }
            .distinctBy { it.cap }

        if (scan.unconfiguredConnectors.isNotEmpty()) {
            warnings += "فيه ${scan.unconfiguredConnectors.size} موصّل معلن من غير عنوان " +
                "(${scan.unconfiguredConnectors.joinToString("، ") { it.name }}): بيتسجل كإعلان، " +
                "ومش بيتفعّل قبل ما تحط عنوانه."
        }
        if (scan.skippedForSize > 0) {
            warnings += "${scan.skippedForSize} ملف مش هيتثبت (الحد ${ClaudePluginReader.MAX_FILES} " +
                "ملف و${ClaudePluginReader.MAX_FILE_BYTES / 1024} ك.ب للملف الواحد)."
        }
        if (scan.configuredConnectors.isNotEmpty()) {
            warnings += "الموصّلات بتتسجل مع البلجن، وبتتفعّل من شاشة الكونكتورز زي أي كونكتور."
        }

        // What the plugin brings and this app does not run. Counted from the files it actually
        // has, and named on the review before anything is written.
        // Counted from the plugin's own tree, not from the files the scan selected: commands,
        // agents and hooks are not among the files this app installs at all, which is exactly what
        // the review has to say before the install rather than after.
        val pluginPrefix = rootPrefix.trim('/').let { if (it.isEmpty()) "" else "$it/" }
        // Commands and agents are imported now, so the only kind left to name here is hooks.
        val declaredOther = (listOf(NotImported.HOOKS))
            .flatMap { kind ->
                ClaudePluginReader.declaredPaths(
                    root = rootPrefix,
                    declared = plugin.declared[kind].orEmpty(),
                    allPaths = byPath.keys
                )
            }
        val inPlugin = (byPath.keys.filter { it.startsWith(pluginPrefix) } + byPath.keys.filter { path ->
            declaredOther.any { path.startsWith("$it/") }
        }).distinct()
        val notImported = listOf(NotImported.HOOKS)
            .mapNotNull { kind ->
                val hits = inPlugin.filter { path ->
                    path.removePrefix(pluginPrefix).startsWith("$kind/")
                }
                // A definition written inside the manifest is as real as a file, and just as
                // unrunnable here: it is counted with the rest rather than left out.
                val inline = plugin.inline[kind] ?: 0
                val total = hits.size + inline
                when {
                    total == 0 -> null
                    hits.isEmpty() -> NotImported(kind, inline, "plugin.json")
                    else -> NotImported(kind, total, hits.first())
                }
            }

        val plan = basePlan(source, commit, detection, planned).copy(
            name = plugin.name,
            displayName = plugin.displayName,
            description = plugin.description,
            version = plugin.version,
            componentId = "${source.fullName.lowercase()}/${rootPrefix.ifBlank { "root" }}",
            license = plugin.license,
            homepage = plugin.homepage,
            defaultEnabled = plugin.defaultEnabled,
            userConfig = plugin.userConfig,
            pluginDependencies = plugin.dependencies,
            keywords = plugin.keywords,
            permissions = permissions,
            skills = refined,
            commands = refinedCommands,
            agents = refinedAgents,
            connectors = connectors,
            notImported = notImported
        )
        return plan
    }

    // --- MCP connector -----------------------------------------------------------

    private suspend fun planFromMcp(
        source: ExtensionSource,
        commit: String,
        detection: Detection,
        repoRef: RepoRef,
        byPath: Map<String, TreeFile>,
        warnings: MutableList<String>
    ): InstallPlan {
        val text = fetch(repoRef, detection.manifestPath, commit, byPath)
        val descriptor = parseMcp(text)
        if (descriptor == null) {
            return basePlan(source, commit, detection, files = emptyList()).copy(
                name = source.repo,
                refusal = Refusal(
                    title = "ملف MCP مش مفهوم",
                    reason = "الملف ${detection.manifestPath} مفيهوش عنوان سيرفر (url) أقدر أوصله.",
                    alternative = "اطلب من المؤلف ينشر عنوان السيرفر في mcp.json بصيغة {\"mcpServers\": " +
                        "{\"name\": {\"url\": \"https://...\"}}}."
                )
            )
        }
        if (descriptor.url.isBlank()) {
            return basePlan(source, commit, detection, files = emptyList()).copy(
                name = descriptor.name.ifBlank { source.repo },
                refusal = Refusal(
                    title = "سيرفر MCP بيشتغل على جهازك، مش هنا",
                    reason = "الوصف بيشغّل عملية محلية (${descriptor.command.ifBlank { "command" }})، " +
                        "وأندرويد مش بيشغّل كود من ريبو GitHub.",
                    alternative = "شغّل السيرفر بنفسك أو عند مزوّده، وبعدين استورد عنوانه ككونكتور."
                )
            )
        }
        if (!ManifestParser.validEndpoint(descriptor.url)) {
            return basePlan(source, commit, detection, files = emptyList()).copy(
                name = descriptor.name.ifBlank { source.repo },
                refusal = Refusal(
                    title = "عنوان السيرفر مش آمن",
                    reason = "الكونكتور لازم يكون https، أو http على شبكة محلية.",
                    alternative = "اطلب من المؤلف عنوان https."
                )
            )
        }

        val host = Hashing.hostOf(descriptor.url)
        val permissions = listOf(
            ExtensionPermission(Capabilities.hostCap(host), "الاتصال بسيرفر MCP")
        )
        val planned = listOf(
            PlannedFile(
                path = detection.manifestPath,
                bytes = text.toByteArray(Charsets.UTF_8).size.toLong(),
                sha256 = Hashing.sha256(text),
                text = text,
                role = "descriptor"
            )
        )
        warnings += "الكونكتور ده مش هيتفعّل لوحده: بيتظبط ويتجرّب مرة من شاشة الكونكتورز."
        if (detection.codeFiles.isNotEmpty()) {
            warnings += "الريبو فيه شيفرة سيرفر، بس الشيفرة دي مش هتتثبت ولا هتتنفذ على الجهاز."
        }
        return basePlan(source, commit, detection, planned).copy(
            name = descriptor.name.ifBlank { source.repo },
            description = "كونكتور MCP على $host",
            permissions = permissions
        )
    }

    // --- skill -------------------------------------------------------------------

    private suspend fun planFromSkill(
        source: ExtensionSource,
        commit: String,
        detection: Detection,
        repoRef: RepoRef,
        byPath: Map<String, TreeFile>,
        warnings: MutableList<String>
    ): InstallPlan {
        val entry = detection.entryPath
        val body = fetch(repoRef, entry, commit, byPath)
        val meta = frontMatter(body)
        val root = detection.root
        val prefix = if (root.isEmpty()) "" else "$root/"

        val resourcePaths = byPath.keys
            .filter { path ->
                path != entry &&
                    path.startsWith(prefix) &&
                    !ComponentClassifier.isIgnored(path)
            }
            .sorted()
            .take(MAX_FILES - 2)

        val planned = mutableListOf(
            PlannedFile(
                path = entry,
                bytes = body.toByteArray(Charsets.UTF_8).size.toLong(),
                sha256 = Hashing.sha256(body),
                text = body,
                role = "entry"
            )
        )
        var total = planned.first().bytes
        for (path in resourcePaths) {
            val resourceBody = runCatching { fetch(repoRef, path, commit, byPath) }.getOrNull() ?: continue
            val size = resourceBody.toByteArray(Charsets.UTF_8).size.toLong()
            if (total + size > MAX_TOTAL_BYTES) {
                warnings += "فيه ملفات مرجعية كتير؛ اللي دخل في الحد الأقصى بس هو اللي هيتثبت."
                break
            }
            total += size
            planned += PlannedFile(
                path = path,
                bytes = size,
                sha256 = Hashing.sha256(resourceBody),
                text = resourceBody,
                role = "resource"
            )
        }

        val name = meta["name"]?.takeIf { it.isNotBlank() } ?: source.repo
        val scripts = resourcePaths.filter { ComponentClassifier.isCode(it) }
        if (scripts.isNotEmpty()) warnings += scriptsLine(scripts)
        return basePlan(source, commit, detection, planned).copy(
            name = name,
            description = meta["description"].orEmpty(),
            version = meta["version"].orEmpty(),
            componentId = source.componentId
        )
    }

    // --- shared ------------------------------------------------------------------

    private fun basePlan(
        source: ExtensionSource,
        commit: String,
        detection: Detection,
        files: List<PlannedFile>
    ): InstallPlan = InstallPlan(
        source = source,
        commit = commit,
        kind = detection.kind,
        runtime = detection.runtime,
        name = detection.root.substringAfterLast('/').ifBlank { source.repo },
        reason = detection.reason,
        files = files,
        verified = TrustPolicy.isVerified(source.fullName),
        refusal = detection.refusal,
        warnings = buildList {
            add("مفيش توقيع رقمي من المؤلف: التطبيق بيتحقق من كل ملف بالتجزئة، والتجزئة دي من التطبيق نفسه.")
            if (!TrustPolicy.isVerified(source.fullName)) add(TrustPolicy.COMMUNITY_NOTE)
        }
    )

    private fun addCommonRisk(plan: InstallPlan, risks: MutableList<String>) {
        if (plan.permissions.isNotEmpty()) {
            risks += "بيطلب ${plan.permissions.size} قدرة: " + plan.permissions.joinToString("، ") { it.cap }
        }
        if (plan.files.size > 20) risks += "عدد الملفات كبير (${plan.files.size} ملف)."
        if (plan.totalBytes > 1_000_000) risks += "الحجم الإجمالي أكبر من 1 م.ب."
    }

    /**
     * The link for a plugin whose files live in another repository at a pinned sha.
     *
     * Claude reads those at exactly the sha the catalog pins, so the sha goes in the ref position
     * and the subdirectory after it. Null when the catalog's url is not a repository we can read.
     */
    private fun followSource(choice: PluginChoice): String? {
        val url = choice.elsewhereUrl.trim()
        if (url.isEmpty()) return null
        val repo = ExtensionUrl.parse(url) ?: return null
        val ref = choice.elsewhereSha.ifBlank { repo.ref }
        if (ref.isBlank()) return null
        val path = listOf(choice.elsewherePath, repo.path)
            .map { it.trim('/') }
            .filter { it.isNotBlank() }
            .joinToString("/")
        val base = "https://github.com/${repo.fullName}/tree/$ref"
        return if (path.isBlank()) base else "$base/$path"
    }

    /**
     * The repository's own catalog, when it ships one. One call, and only when the tree says the
     * file is there; a catalog that fails to load is no catalog, not a failed import.
     */
    private suspend fun marketplace(
        repoRef: RepoRef,
        commit: String,
        files: List<TreeFile>
    ): Marketplace? {
        if (files.none { it.path == MARKETPLACE_CATALOG }) return null
        val text = runCatching { github.file(repoRef, MARKETPLACE_CATALOG, commit).text }.getOrNull()
        return text?.let { ClaudePluginReader.parseMarketplace(it) }
    }

    private fun addDependencyWarnings(dependencies: List<ExtensionDependency>, warnings: MutableList<String>) {
        for (dependency in dependencies) {
            if (dependency.optional) continue
            if (store?.find(dependency.id) == null) {
                warnings += "محتاج مكوّن ${dependency.id} مش متثبت على الجهاز."
            }
        }
    }

    private suspend fun fetch(
        repoRef: RepoRef,
        path: String,
        commit: String,
        byPath: Map<String, TreeFile>
    ): String {
        val entry = byPath[path]
            ?: throw ExtensionException("المكوّن بيشير لملف مش موجود في الريبو: $path")
        if (entry.bytes > MAX_FILE_BYTES) {
            throw ExtensionException("الملف $path أكبر من ${MAX_FILE_BYTES / 1024} ك.ب، ومش هينزل على الجهاز.")
        }
        val blob = try {
            github.file(repoRef, path, commit)
        } catch (e: GitHubException) {
            throw ExtensionException(arabicFor(e))
        }
        if (blob.isBinary) throw ExtensionException("الملف $path باينري، والاستيراد بيقبل ملفات نصية بس.")
        return blob.text
    }

    private fun arabicFor(e: GitHubException): String = GitHubText.arabic(e.message)

    /** YAML front matter of a SKILL.md: name, description, and anything else the author wrote. */
    fun frontMatter(raw: String): Map<String, String> {
        val normalized = raw.replace("\r\n", "\n")
        if (!normalized.startsWith("---")) return emptyMap()
        val end = normalized.indexOf("\n---", startIndex = 3)
        if (end <= 0) return emptyMap()
        return normalized.substring(3, end).lineSequence().mapNotNull { line ->
            val index = line.indexOf(':')
            if (index <= 0) null
            else line.substring(0, index).trim() to line.substring(index + 1).trim().trim('"', '\'')
        }.toMap()
    }

    private data class McpDescriptor(val name: String, val url: String, val command: String)

    private fun parseMcp(text: String): McpDescriptor? {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        fun fromServer(name: String, obj: JsonObject): McpDescriptor = McpDescriptor(
            name = obj.str("name") ?: name,
            url = obj.str("url") ?: obj.str("endpoint") ?: obj.str("baseUrl").orEmpty(),
            command = obj.str("command").orEmpty()
        )
        (root["mcpServers"] as? JsonObject)?.let { servers ->
            servers.entries.firstOrNull()?.let { entry ->
                (entry.value as? JsonObject)?.let { return fromServer(entry.key, it) }
            }
        }
        (root["servers"] as? JsonArray)?.firstOrNull()?.let { first ->
            (first as? JsonObject)?.let { return fromServer(it.str("name").orEmpty(), it) }
        }
        if (root.str("url") != null || root.str("command") != null) {
            return fromServer(root.str("name").orEmpty(), root)
        }
        return null
    }

    private fun JsonObject.str(key: String): String? = runCatching {
        this[key]?.jsonPrimitive?.content
    }.getOrNull()

    /**
     * What a bundle's code files mean on this phone, in one line.
     *
     * Python runs: the app carries CPython and `run_python` executes a skill's script on the
     * device. Shell, Node and compiled code have no runtime here, so those files are installed
     * and readable but never executed. Saying which is which at the review is the difference
     * between a plugin that works and one that only looks like it does.
     */
    private fun scriptsLine(code: List<String>): String {
        val python = code.filter { it.endsWith(".py", ignoreCase = true) }
        val other = code.filterNot { it.endsWith(".py", ignoreCase = true) }
        val parts = mutableListOf<String>()
        if (python.isNotEmpty()) {
            parts += "${python.size} سكربت بايثون بيتثبت وبيتشغّل بـ run_python"
        }
        if (other.isNotEmpty()) {
            val kinds = other.map { it.substringAfterLast('.', "").lowercase() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(4)
            parts += "${other.size} ملف شيفرة (${kinds.joinToString("/")}) بيتثبت بس مش بيتنفّذ: " +
                "مفيش shell ولا Node على أندرويد"
        }
        return "شيفرة البلجن: " + parts.joinToString("، ") + "."
    }

    private companion object {
        const val MAX_FILE_BYTES = 512L * 1024
        const val MAX_TOTAL_BYTES = 20L * 1024 * 1024
        const val MAX_FILES = 400
        const val MAX_PLUGIN_BYTES = 20L * 1024 * 1024
    }
}

/** SHA-256 of the exact text that will be written, and small URL helpers used by the plan. */
object Hashing {

    fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val builder = StringBuilder(digest.size * 2)
        for (byte in digest) {
            val value = byte.toInt() and 0xFF
            builder.append(HEX[value shr 4]).append(HEX[value and 0x0F])
        }
        return builder.toString()
    }

    fun hostOf(url: String): String {
        val afterScheme = url.trim().substringAfter("://", url.trim())
        val host = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        return host.substringAfterLast('@').substringBefore(':').lowercase()
    }

    private const val HEX = "0123456789abcdef"
}
