package dev.musaed.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/** One tool a connector exposes. [inputSchema] is the raw JSON schema, passed through as-is. */
@Serializable
data class McpTool(
    val name: String,
    val description: String,
    val inputSchema: String,
    /** The server's own claim that this tool does not change anything. A hint, never the decision. */
    val readOnly: Boolean = false
)

/** The text a tool returned, plus whether the server flagged it as an error. */
data class McpToolResult(
    val text: String,
    val isError: Boolean,
    /**
     * The id of the artifact this call wrote, when it wrote one. The chat persists this on the
     * message it belongs to, so a file card is drawn from the store and never from the model's
     * prose: the tool is the only thing that knows a write happened, and it says so here.
     */
    val artifactId: String? = null,
    /**
     * Structured numbers the chat draws as part of the answer, as JSON, when the tool produced
     * any. A reconciliation's table comes from here: the rows are the tool's own, so the chat
     * never has to parse prose to show a figure, and never shows a figure the model typed.
     */
    val preview: String = "",
    /**
     * Why this call came back with nothing to stand on, when it did. The text says what happened,
     * in the words of the tool that knows; this says what kind of thing it was, so a row can be
     * drawn and a screen can be counted without reading the sentence.
     *
     * Null means the call did what it was asked. This is not the same flag as [isError]: a query
     * that matched no rows is not an error to the model, it is an answer, and it is still not
     * success - a row drawn green over it tells the user the work happened when it did not.
     */
    val failure: McpFailureKind? = null,
    /** What was behind [failure] - the exception, the refusal - for the diagnostics view only. */
    val failureDetail: String = "",
    /**
     * The tool to call next, when this one could not do the job. A failure that names no
     * alternative leaves the model with nothing to do but report it, so the route is part of the
     * result: the same call in a different tool, or a different tool that can do the same job.
     */
    val nextTool: String = "",
    /** Why that tool is worth calling, in one sentence. */
    val nextWhy: String = ""
)

/**
 * Why a connector call failed. Every kind carries its own sentence, so a 401, a timeout, a
 * malformed reply and a server that is not there never read the same on screen.
 */
enum class McpFailureKind {
    /** The server answered and said no: 401/403. */
    UNAUTHORIZED,

    /** Nothing answers at that path: 404. */
    NOT_FOUND,

    /** No answer inside the deadline. */
    TIMEOUT,

    /** No connection at all: wrong host, server down, no network. */
    UNREACHABLE,

    /** Something answered, but it was not JSON-RPC. */
    MALFORMED,

    /** Bigger than the cap, refused before the body was read. */
    TOO_LARGE,

    /** A 3xx: the app does not follow it, so credentials stay on the granted host. */
    REDIRECT,

    /** 5xx, or a JSON-RPC error object from the server. */
    SERVER_ERROR,

    /** The server never opened a session. */
    NO_SESSION,

    /** A local tool was handed arguments it could not use. */
    BAD_ARGUMENT,

    /** A file the call named is not on this phone. */
    NO_SUCH_FILE,

    /** The file is here and could not be read: damaged, locked, or not what it claims to be. */
    UNREADABLE,

    /** The call ran and found nothing: no matching rows, no groups, no pairs. */
    EMPTY,

    /** Refused before it ran, because it was over a size or count limit. */
    LIMIT,

    /** The work was done and the file could not be saved, so the user has nothing to open. */
    SAVE_FAILED,

    /** A failure inside the app: a bug, not the user's file and not the model's arguments. */
    INTERNAL,

    UNKNOWN
}

/** The one place a connector failure becomes a sentence the user can read. */
object McpFailureText {

    const val UNAUTHORIZED = "السيرفر رفض بيانات الدخول (401): التوكن أو الهيدر اللي اتبعت مش مقبول عنده."
    const val NOT_FOUND = "مفيش سيرفر MCP على العنوان ده (404)، فراجع الرابط."
    const val TIMEOUT = "السيرفر مخدش رد في المهلة المسموحة، فالاتصال اتقفل من عندنا."
    const val UNREACHABLE = "مش قادر أوصل للسيرفر خالص: العنوان غلط، أو السيرفر واقف، أو الشبكة قطعت."
    const val MALFORMED = "السيرفر رد بحاجة مش MCP: الرد مش JSON-RPC سليم، فمش هعتبره متصل."
    const val TOO_LARGE = "رد السيرفر أكبر من الحد المسموح (١ ميجا)، فاترفض قبل ما يتقرا."
    const val REDIRECT = "السيرفر حاول يحوّل الطلب على عنوان تاني، والتطبيق مش بيتبع تحويلات في الكونكتورز."
    const val NO_SESSION = "السيرفر طلب جلسة (session) والتطبيق معندوش واحدة، فمش هنكمّل."

    fun serverError(code: Int): String = "السيرفر رد بخطأ من عنده (HTTP $code)."

    fun refused(message: String): String =
        if (message.isBlank()) "السيرفر رفض الطلب من غير ما يقول السبب." else message

    // The local tools refuse in their own words, and those words are what the row shows. These
    // sentences are the fallback for a call that failed without one, so a failure is never a
    // silent red row and never a class name from the JVM.
    const val BAD_ARGUMENT = "الأداة رفضت المدخلات اللي اتبعتت لها، فما اشتغلتش."
    const val NO_SUCH_FILE = "الملف اللي طلبته الأداة مش موجود على الجهاز."
    const val UNREADABLE = "الملف موجود، بس ما قدرتش أقراه."
    const val EMPTY = "الأداة اشتغلت ومالقتش حاجة تطابق اللي اتطلب."
    const val LIMIT = "الطلب أكبر من الحد المسموح، فاترفض قبل ما يشتغل."
    const val SAVE_FAILED = "الشغل خلص، بس الملف ما اتحفظش على الجهاز."
    const val INTERNAL = "حصل خطأ جوه التطبيق، مش في ملفك ولا في طلبك."
    const val NO_REASON = "الأداة ما رجعتش بنتيجة، ومن غير سبب واضح."

    /** The one sentence for a kind, when the call itself did not say anything better. */
    fun of(kind: McpFailureKind): String = when (kind) {
        McpFailureKind.UNAUTHORIZED -> UNAUTHORIZED
        McpFailureKind.NOT_FOUND -> NOT_FOUND
        McpFailureKind.TIMEOUT -> TIMEOUT
        McpFailureKind.UNREACHABLE -> UNREACHABLE
        McpFailureKind.MALFORMED -> MALFORMED
        McpFailureKind.TOO_LARGE -> TOO_LARGE
        McpFailureKind.REDIRECT -> REDIRECT
        McpFailureKind.SERVER_ERROR -> "السيرفر رد بخطأ من عنده، مش من عندنا."
        McpFailureKind.NO_SESSION -> NO_SESSION
        McpFailureKind.BAD_ARGUMENT -> BAD_ARGUMENT
        McpFailureKind.NO_SUCH_FILE -> NO_SUCH_FILE
        McpFailureKind.UNREADABLE -> UNREADABLE
        McpFailureKind.EMPTY -> EMPTY
        McpFailureKind.LIMIT -> LIMIT
        McpFailureKind.SAVE_FAILED -> SAVE_FAILED
        McpFailureKind.INTERNAL -> INTERNAL
        McpFailureKind.UNKNOWN -> NO_REASON
    }
}

class McpException(
    message: String,
    val kind: McpFailureKind = McpFailureKind.UNKNOWN
) : Exception(message)

/**
 * Minimal MCP client over the Streamable HTTP transport.
 *
 * Handshake: `initialize` (protocol 2025-06-18) -> capture `Mcp-Session-Id` -> `notifications/initialized`
 * Then `tools/list` and `tools/call`. Responses may be plain JSON or an SSE stream; both are
 * handled. Nothing is cached on disk: a connector is only reachable while the app is running.
 *
 * Three rules are enforced here rather than trusted to the server:
 * - a redirect is never followed, so the headers (a token lives in one) stay on the host the
 *   user configured;
 * - a reply larger than [maxResponseBytes] is refused before it is read into memory;
 * - every failure is classified, so the screen can say what actually happened.
 */
class McpClient(
    private val http: OkHttpClient = defaultHttp(),
    private val maxResponseBytes: Long = MAX_RESPONSE_BYTES,
    private val callTimeoutSeconds: Long = CALL_TIMEOUT_SECONDS
) {

    private val sessions = mutableMapOf<String, String>()
    private val initialized = mutableSetOf<String>()

    suspend fun listTools(
        endpoint: String,
        headers: Map<String, String> = emptyMap()
    ): List<McpTool> = withContext(Dispatchers.IO) {
        ensureSession(endpoint, headers)
        val tools = mutableListOf<McpTool>()
        var cursor: String? = null
        // Follow nextCursor to the end, capped so a broken server cannot loop forever.
        do {
            val params = cursor?.let { value -> buildJsonObject { put("cursor", value) } }
            val body = post(
                endpoint = endpoint,
                headers = headers,
                payload = McpJson.request(id = nextId(), method = "tools/list", params = params)
            )
            tools += McpJson.parseTools(body)
            cursor = McpJson.nextCursor(body)
        } while (cursor != null && tools.size < MAX_TOOLS)
        tools.take(MAX_TOOLS)
    }

    suspend fun callTool(
        endpoint: String,
        toolName: String,
        argumentsJson: String,
        headers: Map<String, String> = emptyMap()
    ): McpToolResult = withContext(Dispatchers.IO) {
        ensureSession(endpoint, headers)
        val arguments = runCatching { McpJson.asObject(argumentsJson) }.getOrNull()
            ?: throw McpException(McpFailureText.MALFORMED, McpFailureKind.MALFORMED)
        val params = buildJsonObject {
            put("name", toolName)
            put("arguments", arguments)
        }
        val body = post(
            endpoint = endpoint,
            headers = headers,
            payload = McpJson.request(id = nextId(), method = "tools/call", params = params)
        )
        McpJson.parseToolResult(body)
    }

    fun forget(endpoint: String) {
        sessions.remove(endpoint)
        initialized.remove(endpoint)
    }

    private fun ensureSession(endpoint: String, headers: Map<String, String>) {
        if (endpoint in initialized) return
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", nextId())
            put("method", "initialize")
            put(
                "params",
                buildJsonObject {
                    put("protocolVersion", PROTOCOL_VERSION)
                    put(
                        "capabilities",
                        buildJsonObject { }
                    )
                    put(
                        "clientInfo",
                        buildJsonObject {
                            put("name", "musaed-android")
                            put("version", "1.0")
                        }
                    )
                }
            )
        }
        val response = execute(endpoint, headers, payload.toString(), session = null)
        initialized += endpoint
        // The session id is optional in the transport: a stateless server sends none, and then
        // the client must simply not send one back. Requiring it would refuse every stateless
        // server, including most public ones.
        val sessionId = response.sessionId?.takeIf { it.isNotBlank() }
        if (sessionId != null) sessions[endpoint] = sessionId

        // Best effort: some servers want the notification before tools/list.
        runCatching {
            execute(
                endpoint = endpoint,
                headers = headers,
                payload = """{"jsonrpc":"2.0","method":"notifications/initialized"}""",
                session = sessionId
            )
        }
    }

    private fun post(endpoint: String, headers: Map<String, String>, payload: String): String {
        val session = sessions[endpoint]
        return execute(endpoint, headers, payload, session).body
    }

    private class Reply(val body: String, val sessionId: String?)

    private fun execute(
        endpoint: String,
        headers: Map<String, String>,
        payload: String,
        session: String?
    ): Reply {
        val builder = Request.Builder()
            .url(endpoint)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json, text/event-stream")
            .post(payload.toRequestBody(JSON_MEDIA))
        headers.forEach { (key, value) -> builder.addHeader(key, value) }
        session?.let {
            builder.addHeader("Mcp-Session-Id", it)
            builder.addHeader("MCP-Protocol-Version", PROTOCOL_VERSION)
        }

        val call = http.newBuilder()
            .callTimeout(callTimeoutSeconds, TimeUnit.SECONDS)
            // A redirect would carry the connector's headers, token included, to a host the user
            // never configured. The request goes where the user pointed it, or it does not go.
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
            .newCall(builder.build())

        val response = try {
            call.execute()
        } catch (e: SocketTimeoutException) {
            throw McpException(McpFailureText.TIMEOUT, McpFailureKind.TIMEOUT)
        } catch (e: InterruptedIOException) {
            throw McpException(McpFailureText.TIMEOUT, McpFailureKind.TIMEOUT)
        } catch (e: IOException) {
            throw McpException(McpFailureText.UNREACHABLE, McpFailureKind.UNREACHABLE)
        }

        response.use { reply ->
            when {
                reply.code in 300..399 ->
                    throw McpException(McpFailureText.REDIRECT, McpFailureKind.REDIRECT)

                reply.code == 401 || reply.code == 403 ->
                    throw McpException(McpFailureText.UNAUTHORIZED, McpFailureKind.UNAUTHORIZED)

                reply.code == 404 ->
                    throw McpException(McpFailureText.NOT_FOUND, McpFailureKind.NOT_FOUND)

                reply.code == 400 && session == null && mentionsSession(reply.body) ->
                    throw McpException(McpFailureText.NO_SESSION, McpFailureKind.NO_SESSION)

                reply.code == 408 || reply.code == 504 ->
                    throw McpException(McpFailureText.TIMEOUT, McpFailureKind.TIMEOUT)

                !reply.isSuccessful ->
                    throw McpException(
                        McpFailureText.serverError(reply.code),
                        McpFailureKind.SERVER_ERROR
                    )
            }
            return Reply(
                body = readCapped(reply.body),
                sessionId = reply.header("Mcp-Session-Id")
            )
        }
    }

    /** True when a 400 body is the server asking for a session we do not have. */
    private fun mentionsSession(body: ResponseBody?): Boolean = runCatching {
        val text = readCapped(body).lowercase()
        text.contains("session")
    }.getOrDefault(false)

    /**
     * Reads the body only up to the cap. A declared length over the cap is refused without
     * touching the stream at all; a chunked reply that grows past it is cut off mid-read.
     */
    private fun readCapped(body: ResponseBody?): String {
        if (body == null) return ""
        if (body.contentLength() > maxResponseBytes) {
            throw McpException(McpFailureText.TOO_LARGE, McpFailureKind.TOO_LARGE)
        }
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(8 * 1024)
        var total = 0L
        try {
            body.byteStream().use { stream ->
                while (true) {
                    val read = stream.read(chunk)
                    if (read <= 0) break
                    total += read
                    if (total > maxResponseBytes) {
                        throw McpException(McpFailureText.TOO_LARGE, McpFailureKind.TOO_LARGE)
                    }
                    out.write(chunk, 0, read)
                }
            }
        } catch (e: SocketTimeoutException) {
            throw McpException(McpFailureText.TIMEOUT, McpFailureKind.TIMEOUT)
        } catch (e: InterruptedIOException) {
            throw McpException(McpFailureText.TIMEOUT, McpFailureKind.TIMEOUT)
        } catch (e: IOException) {
            throw McpException(McpFailureText.UNREACHABLE, McpFailureKind.UNREACHABLE)
        }
        return out.toString("UTF-8")
    }

    private var idCounter = 0

    private fun nextId(): Int {
        idCounter += 1
        return idCounter
    }

    companion object {
        const val PROTOCOL_VERSION = "2025-06-18"
        const val MAX_TOOLS = 200
        const val CALL_TIMEOUT_SECONDS = 30L

        /** Same ceiling the component tool runner uses, so one rule covers every outbound tool. */
        const val MAX_RESPONSE_BYTES = 1_000_000L

        private val JSON_MEDIA = "application/json".toMediaType()

        fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}

/** JSON-RPC framing for MCP, kept pure so it can be unit tested without a network. */
object McpJson {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun request(id: Int, method: String, params: JsonObject?): String = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("method", method)
        if (params != null) put("params", params)
    }.toString()

    fun asObject(text: String): JsonObject? =
        runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()

    /** Pulls the JSON-RPC payload out of a plain JSON body or an SSE stream. */
    fun payload(body: String): JsonObject? {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("{")) return asObject(trimmed)

        // SSE: take the last data: line that parses as an object with a result or error.
        var candidate: JsonObject? = null
        trimmed.lineSequence().forEach { line ->
            if (!line.startsWith("data:")) return@forEach
            val data = line.removePrefix("data:").trim()
            if (data.isEmpty() || data == "[DONE]") return@forEach
            val parsed = asObject(data) ?: return@forEach
            if (parsed["result"] != null || parsed["error"] != null) candidate = parsed
        }
        return candidate
    }

    fun parseTools(body: String): List<McpTool> {
        val payload = payload(body) ?: throw McpException(
            McpFailureText.MALFORMED,
            McpFailureKind.MALFORMED
        )
        payload["error"]?.let {
            throw McpException(errorMessage(it.toString()), McpFailureKind.SERVER_ERROR)
        }
        val tools = payload["result"]?.jsonObject?.get("tools") as? JsonArray
            ?: return emptyList()
        return tools.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val readOnly = runCatching {
                obj["annotations"]?.jsonObject?.get("readOnlyHint")?.jsonPrimitive?.content
                    ?.toBooleanStrictOrNull()
            }.getOrNull() ?: false
            McpTool(
                name = name,
                description = obj["description"]?.jsonPrimitive?.content.orEmpty(),
                inputSchema = obj["inputSchema"]?.toString()
                    ?: """{"type":"object","properties":{}}""",
                readOnly = readOnly
            )
        }
    }

    fun parseToolResult(body: String): McpToolResult {
        val payload = payload(body) ?: throw McpException(
            McpFailureText.MALFORMED,
            McpFailureKind.MALFORMED
        )
        payload["error"]?.let {
            throw McpException(errorMessage(it.toString()), McpFailureKind.SERVER_ERROR)
        }
        // A call reply that carries neither a result object nor an error is not a result: it is a
        // reply this client cannot read. It used to come back as an empty, non-error result, which
        // the panel closed as a finished step - a tick over nothing, the same silent success the
        // tools were fixed for.
        val result = payload["result"]?.jsonObject
            ?: throw McpException(
                "السيرفر رد على الأداة برد مفيهوش نتيجة ولا خطأ، فمفيش حاجة أتأكدت إنها اشتغلت.",
                McpFailureKind.MALFORMED
            )
        val isError = result["isError"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false
        val content = result["content"] as? JsonArray
        val text = content?.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            when (obj["type"]?.jsonPrimitive?.content) {
                "text" -> obj["text"]?.jsonPrimitive?.content
                else -> null
            }
        }?.joinToString("\n").orEmpty()
        val full = text.ifBlank { result.toString() }
        val trimmed = if (full.length > MAX_RESULT_CHARS) {
            full.take(MAX_RESULT_CHARS) + "\n… (اتقصّ: النتيجة أطول من ${MAX_RESULT_CHARS} حرف)"
        } else {
            full
        }
        return McpToolResult(text = trimmed, isError = isError)
    }

    /** The pagination cursor a tools/list page ends with, if any. */
    fun nextCursor(body: String): String? {
        val payload = payload(body) ?: return null
        val result = payload["result"]?.jsonObject ?: return null
        return runCatching { result["nextCursor"]?.jsonPrimitive?.content }
            .getOrNull()?.takeIf { it.isNotBlank() }
    }

    private const val MAX_RESULT_CHARS = 32_000

    private fun errorMessage(raw: String): String =
        asObject(raw)?.get("message")?.jsonPrimitive?.content ?: raw.take(200)
}
