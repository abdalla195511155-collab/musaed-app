package dev.musaed.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One tool a connector exposes. [inputSchema] is the raw JSON schema, passed through as-is. */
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
    val isError: Boolean
)

class McpException(message: String) : Exception(message)

/**
 * Minimal MCP client over the Streamable HTTP transport.
 *
 * Handshake: `initialize` (protocol 2025-06-18) -> capture `Mcp-Session-Id` -> `notifications/initialized`
 * Then `tools/list` and `tools/call`. Responses may be plain JSON or an SSE stream; both are
 * handled. Nothing is cached on disk: a connector is only reachable while the app is running.
 */
class McpClient(
    private val http: OkHttpClient = defaultHttp()
) {

    private val sessions = mutableMapOf<String, String>()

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
            ?: throw McpException("Tool arguments must be a JSON object")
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
    }

    private fun ensureSession(endpoint: String, headers: Map<String, String>) {
        if (sessions.containsKey(endpoint)) return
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
        val sessionId = response.header("Mcp-Session-Id")
        if (sessionId.isNullOrBlank()) {
            throw McpException("This connector did not open a session")
        }
        sessions[endpoint] = sessionId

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
        val response = execute(endpoint, headers, payload, session)
        return response.body?.string().orEmpty()
    }

    private fun execute(
        endpoint: String,
        headers: Map<String, String>,
        payload: String,
        session: String?
    ): okhttp3.Response {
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

        val response = try {
            http.newBuilder().callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build().newCall(builder.build()).execute()
        } catch (e: IOException) {
            throw McpException("Could not reach this connector: ${e.message ?: "network error"}")
        }
        if (!response.isSuccessful) {
            response.use {
                throw McpException("Connector answered HTTP ${it.code}")
            }
        }
        return response
    }

    private var idCounter = 0

    private fun nextId(): Int {
        idCounter += 1
        return idCounter
    }

    private companion object {
        const val PROTOCOL_VERSION = "2025-06-18"
        const val MAX_TOOLS = 200
        const val CALL_TIMEOUT_SECONDS = 30L
        val JSON_MEDIA = "application/json".toMediaType()

        fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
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
        val payload = payload(body) ?: throw McpException("Empty response from connector")
        payload["error"]?.let { throw McpException(errorMessage(it.toString())) }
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
        val payload = payload(body) ?: throw McpException("Empty response from connector")
        payload["error"]?.let { throw McpException(errorMessage(it.toString())) }
        val result = payload["result"]?.jsonObject
            ?: return McpToolResult("", false)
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
