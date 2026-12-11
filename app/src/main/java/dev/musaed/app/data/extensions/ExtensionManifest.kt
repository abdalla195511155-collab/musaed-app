package dev.musaed.app.data.extensions

import dev.musaed.app.data.NetSafety
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/** A file the component declares, with the size and hash the review screen shows. */
data class ExtensionResource(val path: String, val bytes: Long = 0, val sha256: String = "")

/** Another component this one needs before it can run. */
data class ExtensionDependency(val id: String, val range: String = "", val optional: Boolean = false)

/**
 * The unified extension manifest (`musaed.extension.json`), as section 5.2 of the design document
 * defines it: one file at the component's folder root that declares what the component is.
 *
 * Install state, granted permissions and run counts are deliberately not here: they belong to
 * the user and live in the install record, so the manifest keeps matching the repository and can
 * be hashed and compared.
 */
data class ExtensionManifest(
    val manifestVersion: Int,
    val id: String,
    val name: String,
    val description: String,
    val version: String,
    val type: ComponentKind,
    val runtime: ComponentRuntime,
    val repo: String,
    val sourcePath: String,
    val sourceRef: String,
    val sourceCommit: String,
    val license: String,
    val entryFile: String,
    val entryEndpoint: String,
    val resources: List<ExtensionResource>,
    val dependencies: List<ExtensionDependency>,
    val permissions: List<ExtensionPermission>,
    val configKeys: List<String>,
    val tools: List<ExtensionTool> = emptyList(),
    val minApp: String,
    val integrity: List<ExtensionResource>
)

sealed interface ManifestResult {
    data class Valid(val manifest: ExtensionManifest) : ManifestResult

    /** Refused with a code and a sentence the screen can show as is. */
    data class Invalid(val code: String, val message: String) : ManifestResult
}

/** SemVer comparison for the two places it matters: minApp and "is this newer". */
object Versions {

    fun compare(a: String, b: String): Int {
        val left = numbers(a)
        val right = numbers(b)
        for (index in 0 until maxOf(left.size, right.size)) {
            val l = left.getOrElse(index) { 0 }
            val r = right.getOrElse(index) { 0 }
            if (l != r) return if (l < r) -1 else 1
        }
        return 0
    }

    fun isNewer(candidate: String, current: String): Boolean = compare(candidate, current) > 0

    private fun numbers(version: String): List<Int> = version.trim()
        .removePrefix("v")
        .substringBefore('-')
        .substringBefore('+')
        .split('.')
        .mapNotNull { it.toIntOrNull() }
}

/**
 * Reads and validates a manifest. Every failure is a code plus an Arabic sentence, so the screen
 * never shows a raw parser exception.
 */
object ManifestParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val ID = Regex("^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+$")
    private val VERSION = Regex("^\\d+\\.\\d+\\.\\d+(?:[-+][0-9A-Za-z.-]+)?$")
    private val SHA256 = Regex("^[a-fA-F0-9]{64}$")
    private val COMMIT = Regex("^[a-fA-F0-9]{7,40}$")

    fun parse(text: String, appVersion: String): ManifestResult {
        val element = runCatching { json.parseToJsonElement(text) }.getOrNull()
        val obj = element as? JsonObject
            ?: return ManifestResult.Invalid("json", "ملف المانيفست مش JSON سليم.")

        val manifestVersion = obj.int("manifestVersion")
            ?: return ManifestResult.Invalid("manifestVersion", "المانيفست مفيهوش manifestVersion.")
        if (manifestVersion > SUPPORTED_MANIFEST) {
            return ManifestResult.Invalid(
                "manifestVersion",
                "المانيفست ده إصدار $manifestVersion، والتطبيق بيفهم لحد $SUPPORTED_MANIFEST. " +
                    "المكوّن ده محتاج إصدار أحدث من التطبيق."
            )
        }

        val id = obj.str("id").orEmpty()
        if (!ID.matches(id)) {
            return ManifestResult.Invalid(
                "id",
                "المعرّف \"$id\" مش صالح. لازم يكون معرّف عكسي بحروف صغيرة، زي io.github.owner.name."
            )
        }

        val name = obj.str("name").orEmpty().trim()
        if (name.isEmpty()) return ManifestResult.Invalid("name", "المانيفست مفيهوش اسم.")
        if (name.length > 80) return ManifestResult.Invalid("name", "الاسم أطول من 80 حرف.")

        val version = obj.str("version").orEmpty().trim()
        if (!VERSION.matches(version)) {
            return ManifestResult.Invalid("version", "الإصدار \"$version\" مش بصيغة x.y.z.")
        }

        val kind = ComponentKind.fromTag(obj.str("type"))
            ?: return ManifestResult.Invalid(
                "type",
                "النوع لازم يكون واحد من: skill, plugin, connector, workflow, code."
            )

        val runtime = obj.str("runtime")?.let { ComponentRuntime.fromTag(it) }
            ?: ComponentRuntime.forKind(kind)
        if (!runtimeAllowed(kind, runtime)) {
            return ManifestResult.Invalid(
                "runtime",
                "النوع ${kind.arabic} مش بيشتغل بـ ${runtime.arabic}."
            )
        }

        val source = obj.obj("source")
        val repo = source?.str("repo").orEmpty().trim()
        if (!repo.matches(Regex("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$"))) {
            return ManifestResult.Invalid("source", "المانيفست لازم يقول مصدره في source.repo بصيغة owner/repo.")
        }
        val sourceCommit = source?.str("commit").orEmpty().trim()
        if (sourceCommit.isNotEmpty() && !COMMIT.matches(sourceCommit)) {
            return ManifestResult.Invalid("source", "الـ commit في المانيفست مش SHA صالح.")
        }

        val entry = obj.obj("entry")
        val entryFile = entry?.str("file").orEmpty().trim()
        val entryEndpoint = entry?.str("endpoint").orEmpty().trim()
        when (kind) {
            ComponentKind.SKILL, ComponentKind.WORKFLOW -> {
                if (!ExtensionUrl.validPath(entryFile)) {
                    return ManifestResult.Invalid("entry", "النوع ${kind.arabic} لازم يحدد entry.file.")
                }
            }

            ComponentKind.PLUGIN, ComponentKind.CONNECTOR -> {
                if (!validEndpoint(entryEndpoint)) {
                    return ManifestResult.Invalid(
                        "entry",
                        "النوع ${kind.arabic} لازم يحدد entry.endpoint بعنوان https."
                    )
                }
            }

            else -> Unit
        }

        val resources = mutableListOf<ExtensionResource>()
        for (item in obj.array("resources")) {
            val path = item.str("path").orEmpty()
            if (!ExtensionUrl.validPath(path)) {
                return ManifestResult.Invalid("resources", "المسار \"$path\" في resources مش سليم.")
            }
            val bytes = item.long("bytes") ?: 0L
            if (bytes < 0) return ManifestResult.Invalid("resources", "حجم الملف \"$path\" مش صالح.")
            val sha = item.str("sha256").orEmpty()
            if (sha.isNotEmpty() && !SHA256.matches(sha)) {
                return ManifestResult.Invalid("resources", "تجزئة الملف \"$path\" مش SHA-256.")
            }
            resources += ExtensionResource(path, bytes, sha.lowercase())
        }

        val dependencies = obj.array("dependencies").mapNotNull { item ->
            val depId = item.str("id").orEmpty()
            if (depId.isBlank()) null
            else ExtensionDependency(depId, item.str("range").orEmpty(), item.bool("optional") ?: false)
        }

        val permissions = mutableListOf<ExtensionPermission>()
        for (item in obj.array("permissions")) {
            val cap = item.str("cap").orEmpty().trim()
            if (cap.isEmpty()) return ManifestResult.Invalid("permissions", "فيه قدرة من غير اسم.")
            if (!Capabilities.isKnown(cap)) {
                return ManifestResult.Invalid(
                    "permissions",
                    "المكوّن بيطلب قدرة مش معروفة للتطبيق: \"$cap\". مش هثبته بقدرة مش مفهومة."
                )
            }
            val reason = item.str("reason").orEmpty().trim()
            if (reason.isEmpty()) {
                return ManifestResult.Invalid(
                    "permissions",
                    "القدرة \"$cap\" من غير سبب مكتوب. كل قدرة لازم يبان سببها."
                )
            }
            permissions += ExtensionPermission(cap, reason, item.str("scope").orEmpty())
        }

        val tools = mutableListOf<ExtensionTool>()
        for (item in obj.array("tools")) {
            val toolName = item.str("name").orEmpty().trim()
            if (!ExtensionTool.NAME.matches(toolName)) {
                return ManifestResult.Invalid(
                    "tools",
                    "اسم الأداة \"$toolName\" مش صالح: حروف إنجليزي صغيرة وأرقام و _ بس."
                )
            }
            val request = item.obj("request")
            val method = (request?.str("method") ?: item.str("method") ?: "GET").trim().uppercase()
            if (method !in ExtensionTool.METHODS) {
                return ManifestResult.Invalid("tools", "الأداة \"$toolName\" بتستخدم طلب $method مش مدعوم.")
            }
            val path = (request?.str("path") ?: item.str("path") ?: "").trim()
            if (!path.startsWith("/")) {
                return ManifestResult.Invalid(
                    "tools",
                    "الأداة \"$toolName\" لازم يكون مسارها نسبي على السيرفر ويبدأ بـ /."
                )
            }
            val sensitivity = (item.str("sensitivity") ?: "read").trim().lowercase()
            if (sensitivity !in ExtensionTool.SENSITIVITIES) {
                return ManifestResult.Invalid(
                    "tools",
                    "حساسية الأداة \"$toolName\" لازم تكون read أو write أو send."
                )
            }
            val headers = stringMap(request?.obj("headers") ?: item.obj("headers"))
            val response = stringMap(item.obj("response"))
            for ((field, value) in response) {
                if (!value.trim().startsWith("$")) {
                    return ManifestResult.Invalid(
                        "tools",
                        "استخراج \"$field\" في الأداة \"$toolName\" لازم يبدأ بـ $."
                    )
                }
            }
            tools += ExtensionTool(
                name = toolName,
                description = item.str("description").orEmpty().trim(),
                sensitivity = sensitivity,
                method = method,
                path = path,
                headers = headers,
                body = request?.str("body") ?: item.str("body") ?: "",
                response = response
            )
        }

        val configKeys = obj.array("config").mapNotNull { it.str("key")?.takeIf { key -> key.isNotBlank() } }

        val minApp = obj.obj("compat")?.str("minApp").orEmpty().trim()
        if (minApp.isNotEmpty() && VERSION.matches(minApp) &&
            appVersion.isNotBlank() && Versions.compare(appVersion, minApp) < 0
        ) {
            return ManifestResult.Invalid(
                "compat",
                "المكوّن ده محتاج تطبيق $minApp أو أحدث، وانت على $appVersion."
            )
        }

        val integrity = obj.obj("integrity")?.array("files").orEmpty().mapNotNull { item ->
            val path = item.str("path").orEmpty()
            if (!ExtensionUrl.validPath(path)) null
            else ExtensionResource(path, item.long("bytes") ?: 0L, item.str("sha256").orEmpty().lowercase())
        }

        return ManifestResult.Valid(
            ExtensionManifest(
                manifestVersion = manifestVersion,
                id = id,
                name = name,
                description = obj.str("description").orEmpty().trim(),
                version = version,
                type = kind,
                runtime = runtime,
                repo = repo,
                sourcePath = source?.str("path").orEmpty(),
                sourceRef = source?.str("ref").orEmpty(),
                sourceCommit = sourceCommit,
                license = source?.str("license").orEmpty(),
                entryFile = entryFile,
                entryEndpoint = entryEndpoint,
                resources = resources,
                dependencies = dependencies,
                permissions = permissions,
                configKeys = configKeys,
                tools = tools,
                minApp = minApp,
                integrity = integrity
            )
        )
    }

    /** A component may only claim the runtime its type actually has. */
    fun runtimeAllowed(kind: ComponentKind, runtime: ComponentRuntime): Boolean = when (kind) {
        ComponentKind.SKILL -> runtime == ComponentRuntime.PROMPT
        ComponentKind.PLUGIN -> runtime == ComponentRuntime.HTTP
        ComponentKind.CONNECTOR -> runtime == ComponentRuntime.MCP
        ComponentKind.WORKFLOW -> runtime == ComponentRuntime.WORKFLOW
        ComponentKind.CODE -> runtime == ComponentRuntime.WASM
        ComponentKind.UNKNOWN -> false
    }

    /** https anywhere, http only where the traffic cannot leave a local network. */
    fun validEndpoint(endpoint: String): Boolean {
        val url = endpoint.trim()
        if (url.isEmpty()) return false
        if (url.startsWith("https://", ignoreCase = true)) return true
        if (url.startsWith("http://", ignoreCase = true)) return !NetSafety.isPublicPlainHttp(url)
        return false
    }

    private const val SUPPORTED_MANIFEST = 1

    private fun JsonObject.str(key: String): String? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        return runCatching { element.jsonPrimitive.content }.getOrNull()
    }

    private fun JsonObject.int(key: String): Int? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        return runCatching { element.jsonPrimitive.intOrNull }.getOrNull()
    }

    private fun JsonObject.long(key: String): Long? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        return runCatching { element.jsonPrimitive.content.toLongOrNull() }.getOrNull()
    }

    private fun JsonObject.bool(key: String): Boolean? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        return runCatching { element.jsonPrimitive.booleanOrNull }.getOrNull()
    }

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun stringMap(obj: JsonObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        return obj.keys.associateWith { key ->
            val element = obj[key]
            if (element is JsonNull) "" else runCatching { element?.jsonPrimitive?.content }.getOrNull().orEmpty()
        }
    }

    private fun JsonObject.array(key: String): List<JsonObject> =
        (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
}
