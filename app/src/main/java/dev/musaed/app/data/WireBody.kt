package dev.musaed.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Builds the request body for each provider and nothing else.
 *
 * Pure on purpose: tool calls and tool results are the fiddliest part of the wire format and
 * the part most likely to break silently, so they are unit tested here without a network.
 */
object WireBody {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * The model sees the message text plus one block per attachment: extracted text for
     * documents, a marker for images (sent as image content), and an explicit note when a
     * file could not be read, so nothing disappears silently.
     */
    /**
     * Tool output is labelled on its way to the model. A connector result is untrusted text from
     * someone else's server, and the system prompt tells the model that anything inside this
     * block is data rather than instructions.
     */
    fun toolText(message: ChatMessage): String =
        "<tool_output>\n" + textFor(message) + "\n</tool_output>"

    fun textFor(message: ChatMessage): String {
        if (message.attachments.isEmpty()) return message.content
        val builder = StringBuilder(message.content)
        message.attachments.forEach { attachment ->
            builder.append("\n\n")
            when (attachment.kind) {
                AttachmentKind.TEXT ->
                    builder.append("[File: ${attachment.name} (${attachment.mime}, ${attachment.readableSize})]\n")
                        .append(attachment.text)

                AttachmentKind.IMAGE -> {
                    val size = if (attachment.width > 0 && attachment.height > 0) {
                        "${attachment.width}x${attachment.height} px, ${attachment.readableSize}"
                    } else {
                        attachment.readableSize
                    }
                    builder.append("[Image attached: ${attachment.name} ($size)")
                    if (attachment.imageBase64.isEmpty()) {
                        builder.append(" - the image data is no longer stored in this conversation")
                    }
                    builder.append("]")
                }

                AttachmentKind.UNREADABLE ->
                    builder.append(
                        "[File: ${attachment.name} (${attachment.mime}, ${attachment.readableSize}) " +
                            "- contents not read: ${attachment.note}]"
                    )
            }
        }
        return builder.toString().trim()
    }

    fun openAi(
        model: String,
        systemPrompt: String,
        messages: List<ChatMessage>,
        tools: Map<String, List<McpTool>>,
        // Same ceiling and the same reason as the Anthropic path below: without it the provider
        // applies its own output limit, a whole file written through write_file is cut mid-call,
        // and the app only finds out from finish_reason afterwards.
        maxTokens: Int = 8192
    ): JsonObject = buildJsonObject {
        put("model", model)
        put("stream", true)
        put("temperature", 0.7)
        put("max_tokens", maxTokens)
        if (tools.isNotEmpty()) {
            put("tools", json.parseToJsonElement(ToolBridge.openAiTools(tools)))
            put("tool_choice", "auto")
        }
        putJsonArray("messages") {
            if (systemPrompt.isNotBlank()) {
                addJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                }
            }
            messages.forEach { message ->
                addJsonObject {
                    when {
                        message.role == ChatMessage.Role.TOOL -> {
                            put("role", "tool")
                            put("tool_call_id", message.toolCallId.orEmpty())
                            put("content", toolText(message))
                        }

                        message.role == ChatMessage.Role.ASSISTANT && message.toolCalls.isNotEmpty() -> {
                            put("role", "assistant")
                            put("content", textFor(message))
                            putJsonArray("tool_calls") {
                                message.toolCalls.forEach { call ->
                                    addJsonObject {
                                        put("id", call.id)
                                        put("type", "function")
                                        putJsonObject("function") {
                                            put("name", call.name)
                                            put("arguments", call.argumentsJson.ifBlank { "{}" })
                                        }
                                    }
                                }
                            }
                        }

                        else -> {
                            put("role", message.role.wire)
                            // An image with no bytes would produce "data:;base64," and a request
                            // the provider rejects, so only images that carry data are sent.
                            val images = message.attachments.filter {
                                it.kind == AttachmentKind.IMAGE && it.imageBase64.isNotEmpty()
                            }
                            if (images.isEmpty()) {
                                put("content", textFor(message))
                            } else {
                                putJsonArray("content") {
                                    addJsonObject {
                                        put("type", "text")
                                        put("text", textFor(message))
                                    }
                                    images.forEach { image ->
                                        addJsonObject {
                                            put("type", "image_url")
                                            putJsonObject("image_url") {
                                                put("url", "data:${image.mime.ifBlank { "image/jpeg" }};base64,${image.imageBase64}")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun anthropic(
        model: String,
        systemPrompt: String,
        messages: List<ChatMessage>,
        tools: Map<String, List<McpTool>>,
        // A whole file written through write_file does not fit in 4096 output tokens, and the
        // reply is cut mid-call instead of failing, so the ceiling sits at the largest output the
        // current models accept.
        maxTokens: Int = 8192
    ): JsonObject = buildJsonObject {
        put("model", model)
        put("max_tokens", maxTokens)
        put("stream", true)
        if (systemPrompt.isNotBlank()) put("system", systemPrompt)
        if (tools.isNotEmpty()) put("tools", json.parseToJsonElement(ToolBridge.anthropicTools(tools)))
        putJsonArray("messages") {
            var index = 0
            while (index < messages.size) {
                val message = messages[index]
                if (message.role == ChatMessage.Role.TOOL) {
                    // Anthropic carries tool results in a user turn, one block per call, so
                    // consecutive results are grouped into a single message.
                    addJsonObject {
                        put("role", "user")
                        putJsonArray("content") {
                            while (index < messages.size && messages[index].role == ChatMessage.Role.TOOL) {
                                val result = messages[index]
                                addJsonObject {
                                    put("type", "tool_result")
                                    put("tool_use_id", result.toolCallId.orEmpty())
                                    put("content", toolText(result))
                                }
                                index += 1
                            }
                        }
                    }
                    continue
                }

                addJsonObject {
                    put("role", if (message.role == ChatMessage.Role.ASSISTANT) "assistant" else "user")
                    val images = message.attachments.filter {
                        it.kind == AttachmentKind.IMAGE && it.imageBase64.isNotEmpty()
                    }
                    if (message.role == ChatMessage.Role.ASSISTANT && message.toolCalls.isNotEmpty()) {
                        putJsonArray("content") {
                            if (textFor(message).isNotBlank()) {
                                addJsonObject {
                                    put("type", "text")
                                    put("text", textFor(message))
                                }
                            }
                            message.toolCalls.forEach { call ->
                                addJsonObject {
                                    put("type", "tool_use")
                                    put("id", call.id)
                                    put("name", call.name)
                                    put(
                                        "input",
                                        runCatching { json.parseToJsonElement(call.argumentsJson) }
                                            .getOrDefault(buildJsonObject { })
                                    )
                                }
                            }
                        }
                    } else if (images.isEmpty()) {
                        put("content", textFor(message))
                    } else {
                        putJsonArray("content") {
                            images.forEach { image ->
                                addJsonObject {
                                    put("type", "image")
                                    putJsonObject("source") {
                                        put("type", "base64")
                                        put("media_type", image.mime.ifBlank { "image/jpeg" })
                                        put("data", image.imageBase64)
                                    }
                                }
                            }
                            addJsonObject {
                                put("type", "text")
                                put("text", textFor(message))
                            }
                        }
                    }
                }
                index += 1
            }
        }
    }
}
