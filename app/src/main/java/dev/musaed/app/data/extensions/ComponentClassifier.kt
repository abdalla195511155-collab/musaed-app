package dev.musaed.app.data.extensions

/** One blob in the repository tree, as the GitHub trees API returns it. */
data class TreeFile(val path: String, val bytes: Long, val sha: String = "")

/** What a component is, in the app's own vocabulary. */
enum class ComponentKind(val arabic: String) {
    SKILL("مهارة"),
    PLUGIN("إضافة"),
    CONNECTOR("كونكتور"),
    WORKFLOW("سير عمل"),
    CODE("شيفرة"),
    UNKNOWN("مش معروف");

    val isSupported: Boolean get() = this == SKILL || this == PLUGIN || this == CONNECTOR || this == WORKFLOW

    companion object {
        fun fromTag(tag: String?): ComponentKind? = when (tag?.trim()?.lowercase()) {
            "skill", "مهارة" -> SKILL
            "plugin", "addon", "إضافة" -> PLUGIN
            "connector", "mcp", "كونكتور" -> CONNECTOR
            "workflow", "سير عمل" -> WORKFLOW
            "code", "wasm", "شيفرة" -> CODE
            else -> null
        }
    }
}

/** How the component would run, per the design document's table of component types. */
enum class ComponentRuntime(val arabic: String) {
    PROMPT("نص تعليمات"),
    HTTP("طلبات HTTP"),
    MCP("سيرفر MCP"),
    WORKFLOW("خطوات معلنة"),
    WASM("وحدة معزولة"),
    NONE("مفيش");

    companion object {
        fun fromTag(tag: String?): ComponentRuntime? = when (tag?.trim()?.lowercase()) {
            "prompt", "skill" -> PROMPT
            "http", "openapi" -> HTTP
            "mcp" -> MCP
            "workflow" -> WORKFLOW
            "wasm" -> WASM
            else -> null
        }

        fun forKind(kind: ComponentKind): ComponentRuntime = when (kind) {
            ComponentKind.SKILL -> PROMPT
            ComponentKind.PLUGIN -> HTTP
            ComponentKind.CONNECTOR -> MCP
            ComponentKind.WORKFLOW -> WORKFLOW
            ComponentKind.CODE -> WASM
            ComponentKind.UNKNOWN -> NONE
        }
    }
}

/** Why a component cannot be installed, and the closest thing that can. */
data class Refusal(val title: String, val reason: String, val alternative: String)

/**
 * The result of looking at a repository tree: what the component is and, when it cannot be
 * installed, why not in words the screen can show.
 */
data class Detection(
    val kind: ComponentKind,
    val runtime: ComponentRuntime,
    val root: String = "",
    val manifestPath: String = "",
    val entryPath: String = "",
    val reason: String = "",
    val refusal: Refusal? = null,
    val codeFiles: List<String> = emptyList()
) {
    val supported: Boolean get() = refusal == null && kind.isSupported
}

/**
 * Classifies a repository tree, never its content: which component type it holds, and whether
 * anything in it would have to execute (which Android cannot do, so it is refused).
 *
 * The tree is what GitHub returned, so nothing here reads a README, a manifest claim or repo
 * metadata as evidence of trust; classification is about shape, trust is decided elsewhere.
 */
object ComponentClassifier {

    private val MANIFESTS = listOf("musaed.extension.json", "addon.json", ".musaed/manifest.json")
    private val MCP_FILES = listOf("mcp.json", ".mcp.json", "server.json")
    private val API_FILES = listOf("openapi.json", "openapi.yaml", "openapi.yml", "swagger.json")

    private val IGNORED_DIRS = listOf(
        ".git/", "node_modules/", "build/", "dist/", ".gradle/", "vendor/", "__pycache__/"
    )

    private val CODE_EXTENSIONS = setOf(
        "kt", "kts", "java", "py", "js", "mjs", "cjs", "ts", "tsx", "jsx", "go", "rs",
        "c", "h", "cc", "cpp", "hpp", "cs", "rb", "php", "swift", "m", "mm", "scala",
        "dart", "lua", "pl", "r", "sh", "bash", "zsh", "ps1", "bat", "cmd",
        "exe", "jar", "so", "dylib", "dll", "wasm", "gradle"
    )

    private val CODE_NAMES = setOf(
        "package.json", "requirements.txt", "pyproject.toml", "dockerfile", "makefile",
        "go.mod", "cargo.toml", "pom.xml", "build.gradle", "settings.gradle", "gemfile",
        "composer.json", "deno.json", "pipfile"
    )

    fun isIgnored(path: String): Boolean = IGNORED_DIRS.any { path.startsWith(it) || path.contains("/$it") }

    fun isCode(path: String): Boolean {
        if (isIgnored(path)) return false
        val name = path.substringAfterLast('/').lowercase()
        if (name in CODE_NAMES) return true
        val ext = name.substringAfterLast('.', "")
        return ext in CODE_EXTENSIONS
    }

    /** Classifies the component that lives at [subpath] (empty means the repository root). */
    fun classify(files: List<TreeFile>, subpath: String = ""): Detection {
        val root = subpath.trim('/')
        val prefix = if (root.isEmpty()) "" else "$root/"
        val scoped = files.filter { it.path.startsWith(prefix) && it.path != root }
        val code = scoped.filter { isCode(it.path) }.map { it.path }.take(20)

        val manifest = MANIFESTS
            .map { prefix + it }
            .firstOrNull { candidate -> scoped.any { it.path == candidate } }
        val skill = scoped.firstOrNull { it.path.equals(prefix + "SKILL.md", ignoreCase = true) }
        val mcp = MCP_FILES.map { prefix + it }.firstOrNull { candidate -> scoped.any { it.path == candidate } }
        val api = API_FILES.map { prefix + it }.firstOrNull { candidate -> scoped.any { it.path == candidate } }

        // A Claude plugin is a bundle: its own manifest, skills in folders, connectors in .mcp.json.
        val claude = prefix + ClaudePluginReader.PLUGIN_MANIFEST
        if (scoped.any { it.path == claude }) {
            return Detection(
                kind = ComponentKind.PLUGIN,
                runtime = ComponentRuntime.PROMPT,
                root = root,
                manifestPath = claude,
                entryPath = claude,
                reason = "فيه .claude-plugin/plugin.json — ده Claude plugin بمهاراته وموصّلاته.",
                codeFiles = code
            )
        }

        if (manifest != null) {
            // The manifest is the author's own declaration of what the component is; it is read
            // and validated by the installer, never trusted for how the app labels it.
            return Detection(
                kind = ComponentKind.PLUGIN,
                runtime = ComponentRuntime.HTTP,
                root = root,
                manifestPath = manifest,
                entryPath = manifest,
                reason = "فيه ملف مانيفست ($manifest) بيعرّف المكوّن.",
                codeFiles = code
            )
        }

        if (mcp != null) {
            return Detection(
                kind = ComponentKind.CONNECTOR,
                runtime = ComponentRuntime.MCP,
                root = root,
                manifestPath = mcp,
                entryPath = mcp,
                reason = "فيه ملف $mcp بيعرّف سيرفر MCP.",
                codeFiles = code
            )
        }

        if (api != null) {
            return Detection(
                kind = ComponentKind.PLUGIN,
                runtime = ComponentRuntime.HTTP,
                root = root,
                manifestPath = api,
                entryPath = api,
                reason = "فيه ملف $api بيعرّف واجهة HTTP.",
                codeFiles = code
            )
        }

        if (skill != null) {
            if (code.isNotEmpty()) {
                return Detection(
                    kind = ComponentKind.SKILL,
                    runtime = ComponentRuntime.PROMPT,
                    root = root,
                    entryPath = skill.path,
                    reason = "فيه SKILL.md، بس الريبو كمان فيه ملفات شيفرة.",
                    refusal = codeInSkillRefusal(code.first()),
                    codeFiles = code
                )
            }
            return Detection(
                kind = ComponentKind.SKILL,
                runtime = ComponentRuntime.PROMPT,
                root = root,
                entryPath = skill.path,
                reason = "فيه SKILL.md في ${if (root.isEmpty()) "جذر الريبو" else root}.",
                codeFiles = code
            )
        }

        if (code.isNotEmpty()) {
            return Detection(
                kind = ComponentKind.CODE,
                runtime = ComponentRuntime.WASM,
                root = root,
                reason = "الريبو فيه شيفرة (${code.first()}) ومفيش مانيفست ولا SKILL.md.",
                refusal = codeRefusal(code.first()),
                codeFiles = code
            )
        }

        return Detection(
            kind = ComponentKind.UNKNOWN,
            runtime = ComponentRuntime.NONE,
            root = root,
            reason = "مفيش أي حاجة معروفة في المسار ده.",
            refusal = Refusal(
                title = "مفيش مكوّن قابل للاستيراد هنا",
                reason = "التطبيق بيدوّر على musaed.extension.json أو addon.json أو SKILL.md " +
                    "أو mcp.json أو openapi.json، ومفيش واحد منهم في المسار ده.",
                alternative = "لو ده سيرفر MCP، ضيف عنوانه من شاشة الكونكتورز. ولو ده مهارة، " +
                    "لازم يكون فيها ملف SKILL.md."
            )
        )
    }

    /**
     * Every component the repository seems to hold, the root first. Used when the pasted link
     * has no path: the screen shows what was found instead of guessing one.
     */
    fun discover(files: List<TreeFile>): List<Detection> {
        val roots = linkedSetOf<String>()
        roots += ""
        for (file in files) {
            val name = file.path.substringAfterLast('/')
            val dir = if (file.path.endsWith(ClaudePluginReader.PLUGIN_MANIFEST)) {
                file.path.removeSuffix("/" + ClaudePluginReader.PLUGIN_MANIFEST)
                    .removeSuffix(ClaudePluginReader.PLUGIN_MANIFEST)
                    .trimEnd('/')
            } else {
                file.path.substringBeforeLast('/', "")
            }
            val matches = name.equals("SKILL.md", true) ||
                name in MANIFESTS.map { it.substringAfterLast('/') } ||
                name in MCP_FILES || name in API_FILES ||
                file.path.endsWith("/" + ClaudePluginReader.PLUGIN_MANIFEST) ||
                file.path == ClaudePluginReader.PLUGIN_MANIFEST
            if (matches && !isIgnored(file.path)) roots += dir
        }
        return roots.take(20).map { classify(files, it) }
    }

    private fun codeInSkillRefusal(file: String) = Refusal(
        title = "الريبو ده فيه شيفرة، ومش هشغّلها",
        reason = "لقيت ملف شيفرة زي $file. أندرويد مش بيشغّل كود من ريبو GitHub، والتطبيق " +
            "مش هينزّل الكود ده ولا هينفّذه، ومش هيثبّت نص المهارة وأنا عارف إنها محتاجة سكربت.",
        alternative = "أقرب طريق: المؤلف ينشر المهارة بمانيفست runtime=prompt من غير سكربتات، " +
            "أو الشيفرة تتحوّل لسيرفر MCP بعيد وتستورد عنوانه ككونكتور."
    )

    private fun codeRefusal(file: String) = Refusal(
        title = "ده كود برنامج، مش مكوّن قابل للاستيراد",
        reason = "الريبو فيه شيفرة ($file) ومفيش SKILL.md ولا مانيفست بيقول إنه مكوّن. " +
            "التطبيق مش بيشغّل كود من GitHub على أندرويد.",
        alternative = "لو ده سيرفر MCP، شغّله عندك أو عند مزوّده واستورد عنوانه ككونكتور. " +
            "ولو ده مهارة، لازم يكون فيها SKILL.md."
    )
}
