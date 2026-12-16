package dev.musaed.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Streaming client for two wire protocols:
 *
 *  - [Provider.OPENAI]: POST {base}/v1/chat/completions, SSE `choices[0].delta.content`
 *  - [Provider.ANTHROPIC]: POST {base}/v1/messages, SSE `content_block_delta`
 *
 * Both are plain HTTP, no SDKs. Tool calls are parsed out of the same stream: OpenAI sends
 * `delta.tool_calls` fragments, Anthropic sends a `tool_use` block whose JSON arrives in
 * `input_json_delta` pieces. Fragments are stitched back together and emitted as
 * [StreamEvent.ToolUse] when the stream ends.
 */
class OpenAiClient {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        // A watchdog, not a cap on long answers: if the stream goes quiet this long, the turn
        // fails with a named error instead of spinning forever.
        .readTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    @Volatile
    private var activeCall: Call? = null

    fun cancelActive() {
        activeCall?.cancel()
        activeCall = null
    }

    fun stream(
        key: ApiKey,
        systemPrompt: String,
        messages: List<ChatMessage>,
        tools: Map<String, List<McpTool>> = emptyMap(),
        /** A skill's own model, when it named one: it overrides the key's model for this turn. */
        model: String? = null
    ): Flow<StreamEvent> = flow {
        val history = messages.filter {
            it.role != ChatMessage.Role.SYSTEM &&
                (it.content.isNotBlank() || it.toolCalls.isNotEmpty() || it.role == ChatMessage.Role.TOOL)
        }

        val body: JsonObject = when (key.provider) {
            Provider.OPENAI -> WireBody.openAi(
                model = model ?: key.model,
                systemPrompt = systemPrompt,
                messages = history,
                tools = tools,
                maxTokens = key.outputCeiling,
                reasoning = key.reasoning
            )

            Provider.ANTHROPIC -> WireBody.anthropic(
                model ?: key.model,
                systemPrompt,
                history,
                tools,
                maxTokens = key.outputCeiling
            )
        }
        val request = request(key, body.toString())

        val call = http.newCall(request)
        activeCall = call

        val response = try {
            call.execute()
        } catch (e: IOException) {
            if (!currentCoroutineContext().isActive) return@flow
            throw KeyFailureException(key.label, "Network error: ${e.message ?: "unreachable"}", true)
        }

        // Stitched tool calls, keyed by the provider's block index.
        val toolIds = mutableMapOf<Int, String>()
        val toolNames = mutableMapOf<Int, String>()
        val toolArgs = mutableMapOf<Int, StringBuilder>()
        // Set when the provider says it stopped because it ran out of output tokens.
        var cutByLimit = false

        response.use { resp ->
            if (!resp.isSuccessful) {
                val errorBody = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                throw KeyFailureException(key.label, describeHttpError(resp.code, errorBody), retryableStatus(resp.code))
            }
            val source = resp.body?.source()
                ?: throw KeyFailureException(key.label, "Empty response body", true)

            while (true) {
                currentCoroutineContext().ensureActive()
                val line = try {
                    source.readUtf8Line()
                } catch (e: IOException) {
                    if (!currentCoroutineContext().isActive) return@flow
                    throw KeyFailureException(key.label, "Stream dropped: ${e.message ?: "closed"}", true)
                } ?: break

                if (line.isBlank() || line.startsWith(":") || line.startsWith("event:")) continue
                if (!line.startsWith("data:")) continue

                val data = line.removePrefix("data:").trim()
                if (data == "[DONE]") break

                val chunk = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue

                chunk["error"]?.let { err ->
                    val message = runCatching { err.jsonObject["message"]?.jsonPrimitive?.content }
                        .getOrNull() ?: err.toString()
                    throw KeyFailureException(key.label, message, true)
                }

                when (key.provider) {
                    Provider.OPENAI -> {
                        // An include_usage stream ends with a chunk that carries the count instead of
                        // a delta: prompt and completion tokens as the provider measured them.
                        runCatching { chunk["usage"]?.jsonObject }.getOrNull()?.let { usage ->
                            val prompt = runCatching {
                                usage["prompt_tokens"]?.jsonPrimitive?.content?.toIntOrNull()
                            }.getOrNull()
                            val completion = runCatching {
                                usage["completion_tokens"]?.jsonPrimitive?.content?.toIntOrNull()
                            }.getOrNull()
                            if (prompt != null && completion != null) {
                                emit(StreamEvent.Usage(prompt, completion))
                            }
                        }

                        val delta = runCatching {
                            chunk["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("delta")?.jsonObject
                        }.getOrNull()

                        val text = runCatching { delta?.get("content")?.jsonPrimitive?.content }.getOrNull()
                        if (!text.isNullOrEmpty()) emit(StreamEvent.Delta(text))

                        // The model's thinking arrives on its own channel, and the answer only
                        // starts after it closes. vLLM and NVIDIA's servers call it `reasoning`
                        // (it was `reasoning_content`), and neither is part of the OpenAI schema,
                        // so both are read and neither is guessed at.
                        val reasoning = stringField(delta, "reasoning")
                            ?: stringField(delta, "reasoning_content")
                        if (!reasoning.isNullOrEmpty()) emit(StreamEvent.Reasoning(reasoning))

                        val finish = runCatching {
                            chunk["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                                ?.get("finish_reason")?.jsonPrimitive?.content
                        }.getOrNull()
                        if (finish == "length") cutByLimit = true

                        val calls = runCatching { delta?.get("tool_calls")?.jsonArray }.getOrNull()
                        calls?.forEachIndexed { fallbackIndex, element ->
                            val obj = element as? JsonObject ?: return@forEachIndexed
                            val index = runCatching { obj["index"]?.jsonPrimitive?.content?.toInt() }
                                .getOrNull() ?: fallbackIndex
                            runCatching { obj["id"]?.jsonPrimitive?.content }.getOrNull()
                                ?.takeIf { it.isNotBlank() }?.let { toolIds[index] = it }
                            runCatching {
                                obj["function"]?.jsonObject?.get("name")?.jsonPrimitive?.content
                            }.getOrNull()?.takeIf { it.isNotBlank() }?.let { toolNames[index] = it }
                            runCatching {
                                obj["function"]?.jsonObject?.get("arguments")?.jsonPrimitive?.content
                            }.getOrNull()?.let { piece ->
                                toolArgs.getOrPut(index) { StringBuilder() }.append(piece)
                            }
                        }
                    }

                    Provider.ANTHROPIC -> {
                        val type = runCatching { chunk["type"]?.jsonPrimitive?.content }.getOrNull()
                        val index = runCatching { chunk["index"]?.jsonPrimitive?.content?.toInt() }
                            .getOrNull() ?: 0

                        if (type == "content_block_start") {
                            val block = runCatching { chunk["content_block"]?.jsonObject }.getOrNull()
                            if (block?.get("type")?.jsonPrimitive?.content == "tool_use") {
                                runCatching { block["id"]?.jsonPrimitive?.content }.getOrNull()
                                    ?.let { toolIds[index] = it }
                                runCatching { block["name"]?.jsonPrimitive?.content }.getOrNull()
                                    ?.let { toolNames[index] = it }
                                toolArgs.getOrPut(index) { StringBuilder() }
                            }
                        }

                        if (type == "message_delta") {
                            val stop = runCatching {
                                chunk["delta"]?.jsonObject?.get("stop_reason")?.jsonPrimitive?.content
                            }.getOrNull()
                            if (stop == "max_tokens") cutByLimit = true
                        }

                        if (type == "content_block_delta") {
                            val delta = runCatching { chunk["delta"]?.jsonObject }.getOrNull()
                            when (runCatching { delta?.get("type")?.jsonPrimitive?.content }.getOrNull()) {
                                "text_delta" -> {
                                    val text = runCatching { delta?.get("text")?.jsonPrimitive?.content }
                                        .getOrNull()
                                    if (!text.isNullOrEmpty()) emit(StreamEvent.Delta(text))
                                }

                                "input_json_delta" -> {
                                    runCatching { delta?.get("partial_json")?.jsonPrimitive?.content }
                                        .getOrNull()?.let { piece ->
                                            toolArgs.getOrPut(index) { StringBuilder() }.append(piece)
                                        }
                                }

                                // Anthropic streams an extended-thinking block the same way it
                                // streams text, in its own block, so it is read as thinking and
                                // never appended to the answer.
                                "thinking_delta" -> {
                                    val piece = stringField(delta, "thinking")
                                    if (!piece.isNullOrEmpty()) emit(StreamEvent.Reasoning(piece))
                                }
                            }
                        }
                    }
                }
            }
        }
        activeCall = null

        // A call whose arguments were cut in half is dropped rather than run: half a JSON object
        // becomes a half-written file or a wrong payload, and the user would see it land as if the
        // model had meant it. The truncated event is what tells them the answer stopped short.
        var cutTool: String? = null
        toolNames.forEach { (index, name) ->
            val arguments = toolArgs[index]?.toString()?.takeIf { it.isNotBlank() } ?: "{}"
            // Only a cut reply is judged this way: an ordinary call keeps the lenient handling it
            // always had, and only the call the limit landed inside is dropped.
            if (cutByLimit && runCatching { Json.parseToJsonElement(arguments) }.isFailure) {
                cutTool = cutTool ?: name
                return@forEach
            }
            emit(
                StreamEvent.ToolUse(
                    callId = toolIds[index] ?: "call_$index",
                    name = name,
                    argumentsJson = arguments
                )
            )
        }
        if (cutByLimit) emit(StreamEvent.Truncated(cutTool))
    }.flowOn(Dispatchers.IO)

    private fun request(key: ApiKey, payload: String): Request {
        // The size of what actually went over the wire, recorded so a claim about a request
        // getting smaller is a number on the phone rather than an argument.
        Timings.mark("turn:requestBytes", "${payload.toByteArray().size} bytes")
        val builder = Request.Builder()
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "text/event-stream")
            .post(payload.toRequestBody(JSON_MEDIA))

        return when (key.provider) {
            Provider.OPENAI -> builder
                .url(openAiEndpoint(key.baseUrl))
                .addHeader("Authorization", "Bearer ${key.apiKey.trim()}")
                .build()

            Provider.ANTHROPIC -> builder
                .url(anthropicEndpoint(key.baseUrl))
                .addHeader("x-api-key", key.apiKey.trim())
                .addHeader("anthropic-version", "2023-06-01")
                .build()
        }
    }

    private fun openAiEndpoint(baseUrl: String): String {
        val base = baseUrl.trim().trimEnd('/')
        return when {
            base.endsWith("/chat/completions") -> base
            base.endsWith("/v1") -> "$base/chat/completions"
            else -> "$base/v1/chat/completions"
        }
    }

    private fun anthropicEndpoint(baseUrl: String): String {
        val base = baseUrl.trim().trimEnd('/')
        return when {
            base.endsWith("/messages") -> base
            base.endsWith("/v1") -> "$base/messages"
            else -> "$base/v1/messages"
        }
    }

    // ------------------------------------------------------------------ errors

    private fun retryableStatus(code: Int): Boolean = when (code) {
        400 -> false
        else -> true
    }

    private fun describeHttpError(code: Int, body: String): String {
        val error = runCatching {
            json.parseToJsonElement(body).jsonObject["error"]?.jsonObject
        }.getOrNull()
        val detail = runCatching { error?.get("message")?.jsonPrimitive?.content }.getOrNull()?.take(160)
        // A 429 is two different failures: too many requests right now, or this key has no credit
        // left. Only the body tells them apart, and the second one must not look like the first.
        val quota = runCatching {
            listOfNotNull(
                error?.get("type")?.jsonPrimitive?.content,
                error?.get("code")?.jsonPrimitive?.content
            ).any { it.contains("quota", ignoreCase = true) || it.contains("insufficient", ignoreCase = true) }
        }.getOrDefault(false)

        val base = when {
            code == 429 && quota -> "No credit left on this key (429 quota exhausted)"
            code == 429 -> "Rate limited (429)"
            code == 401 -> "Key rejected (401)"
            code == 402 -> "No credit on this key (402)"
            code == 403 -> "Access denied (403)"
            code == 404 -> "Model or path not found (404)"
            code in setOf(500, 502, 503, 504) -> "Provider unavailable ($code)"
            else -> "HTTP $code"
        }
        return if (detail.isNullOrBlank()) base else "$base: $detail"
    }

    private companion object {
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        /**
         * A string field of a delta, or null when the field is absent or not a string.
         *
         * `jsonPrimitive` on a JSON null would answer the text "null", and a chunk with
         * `"reasoning": null` is exactly what a provider sends before it starts thinking.
         */
        fun stringField(container: JsonObject?, key: String): String? =
            (container?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}
