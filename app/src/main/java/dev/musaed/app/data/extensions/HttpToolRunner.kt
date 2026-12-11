package dev.musaed.app.data.extensions

import dev.musaed.app.data.McpToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Runs a plugin's declared tool: builds the request the component declared, sends it inside the
 * hosts the user granted, and shapes the answer for the model.
 *
 * Nothing here executes component code. The request is built from data, and three things are
 * enforced before it leaves the device: the host is one the user granted, every secret the tool
 * needs exists, and a missing argument is an error rather than a request with a blank in it.
 */
class HttpToolRunner(
    private val client: OkHttpClient = defaultClient(),
    private val secrets: (String) -> String? = { null }
) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun run(record: InstallRecord, tool: ExtensionTool, arguments: JsonObject): McpToolResult =
        withContext(Dispatchers.IO) {
            val base = record.endpoint.trim()
            if (base.isEmpty()) return@withContext fail("المكوّن ده مفيهوش عنوان سيرفر.")
            val host = Hashing.hostOf(base)
            if (!record.granted.contains(Capabilities.hostCap(host))) {
                return@withContext fail("القدرة net.host:$host مش ممنوحة للمكوّن ده.")
            }
            if (tool.method.uppercase() !in ExtensionTool.METHODS) {
                return@withContext fail("الطلب ${tool.method} مش مدعوم.")
            }

            val path = tool.path.trim()
            if (path.isEmpty() || !path.startsWith("/")) {
                return@withContext fail("مسار الأداة لازم يبدأ بـ /.")
            }
            val missing = mutableListOf<String>()
            val filledPath = Regex("\\{([a-zA-Z0-9_]+)\\}").replace(path) { match ->
                val name = match.groupValues[1]
                val value = (arguments[name] as? JsonPrimitive)?.content
                if (value == null) {
                    missing += name
                    ""
                } else {
                    URLEncoder.encode(value, "UTF-8")
                }
            }
            if (missing.isNotEmpty()) {
                return@withContext fail("ناقص مدخلات: ${missing.joinToString("، ")}")
            }

            val headers = mutableMapOf<String, String>()
            for ((key, value) in tool.headers) {
                val resolved = resolveSecrets(value) ?: return@withContext fail(
                    "الأداة محتاجة سر مش محفوظ: $value"
                )
                headers[key] = resolved
            }

            val bodyText = when {
                tool.method.uppercase() in setOf("GET", "DELETE") -> null
                tool.body.isNotBlank() -> resolveSecrets(tool.body) ?: return@withContext fail(
                    "جسم الطلب محتاج سر مش محفوظ."
                )

                else -> arguments.toString()
            }

            val builder = Request.Builder().url(base.trimEnd('/') + filledPath)
            headers.forEach { (key, value) -> builder.addHeader(key, value) }
            val mediaType = "application/json; charset=utf-8".toMediaType()
            when (tool.method.uppercase()) {
                "GET" -> builder.get()
                "DELETE" -> builder.delete()
                "POST" -> builder.post((bodyText ?: "").toRequestBody(mediaType))
                "PUT" -> builder.put((bodyText ?: "").toRequestBody(mediaType))
                else -> builder.patch((bodyText ?: "").toRequestBody(mediaType))
            }

            val response = try {
                client.newCall(builder.build()).execute()
            } catch (e: IOException) {
                return@withContext fail("مفيش اتصال بالسيرفر: ${e.message ?: "مش معروف"}")
            }

            response.use { resp ->
                val raw = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                if (resp.isRedirect) {
                    val target = resp.header("Location").orEmpty()
                    return@withContext fail(
                        "السيرفر حاول يحوّل الطلب لمكان تاني (${resp.code} $target)، ومش هتبع خطوة " +
                            "زي دي لأن المكان التاني مش ممنوح."
                    )
                }
                if (!resp.isSuccessful) {
                    return@withContext McpToolResult(
                        "السيرفر رد ${resp.code}: ${raw.take(300)}",
                        true
                    )
                }
                val declared = resp.body?.contentLength() ?: -1L
                if (declared > MAX_RESPONSE_BYTES) {
                    return@withContext fail("رد السيرفر أكبر من الحد المسموح.")
                }
                McpToolResult(shape(raw, tool), false)
            }
        }

    /** Only the declared fields, so a chat is not handed an entire API response. */
    private fun shape(raw: String, tool: ExtensionTool): String {
        if (tool.response.isEmpty()) return raw.take(MAX_CHARS)
        val element = runCatching { json.parseToJsonElement(raw) }.getOrNull()
            ?: return raw.take(MAX_CHARS)
        val lines = tool.response.mapNotNull { (field, path) ->
            JsonPath.text(element, path)?.let { "$field: $it" }
        }
        return if (lines.isEmpty()) raw.take(MAX_CHARS) else lines.joinToString("\n").take(MAX_CHARS)
    }

    /** `${secret.name}` comes from the user's encrypted settings and is never written to a log. */
    private fun resolveSecrets(template: String): String? {
        var missing = false
        val resolved = Regex("\\$\\{secret\\.([A-Za-z0-9_.-]+)\\}").replace(template) { match ->
            val value = secrets(match.groupValues[1])
            if (value == null) {
                missing = true
                ""
            } else {
                value
            }
        }
        return if (missing) null else resolved
    }

    private fun fail(message: String) = McpToolResult(message, true)

    private companion object {
        const val MAX_CHARS = 8_000
        const val MAX_RESPONSE_BYTES = 1_000_000L

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            // A redirect would carry the tool's headers, secrets included, to a host the user
            // never granted. The request goes where the manifest said, or it does not go.
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}
