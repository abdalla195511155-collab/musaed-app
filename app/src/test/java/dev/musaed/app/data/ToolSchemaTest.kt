package dev.musaed.app.data

import dev.musaed.app.data.extensions.ExtensionTool
import dev.musaed.app.data.extensions.ForkedSkill
import dev.musaed.app.data.extensions.ToolSchema
import dev.musaed.app.data.python.PythonTool
import dev.musaed.app.data.reconcile.ReconcileTool
import dev.musaed.app.data.scale.ScaleTools
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The request body must survive being built with every tool this app offers.
 *
 * A tool schema is never read as a value until a request is built: ToolBridge writes each
 * declaration into the tools array verbatim and WireBody parses that array while assembling the
 * body. A schema that is not JSON therefore throws there, before a socket is written, and the
 * catch around it returns with nothing logged. The turn ends having made no request at all, which
 * from the outside reads like a provider fault or a dead network rather than a typo in a string.
 *
 * write_rows shipped that way once: a JSON object written inside the schema's own JSON string with
 * its quotes unescaped, and a closing brace missing behind it. Both are fixed in ScaleTools.kt and
 * both are guarded here.
 *
 * The body tests come first on purpose. They exercise the real offered set through the same two
 * functions that build a real request, so they cover declarations this test cannot name - a
 * connector's schema, an installed extension's - with one assertion. The per-declaration loop comes
 * second, because a body that fails to parse does not say which tool did it.
 */
class ToolSchemaTest {

    /** The app's own tools, in the order ChatRepository offers them. */
    private fun builtIn(): List<McpTool> = buildList {
        add(SkillFiles.declaration)
        add(ArtifactWriter.declaration)
        add(ReconcileTool.declaration)
        add(PlanSteps.declaration)
        add(PythonTool.declaration)
        add(ForkedSkill.declaration)
        ScaleTools.declarations.forEach {
            add(McpTool(it.name, it.description, it.inputSchema, it.readOnly))
        }
    }

    private fun offered(): Map<String, List<McpTool>> =
        ToolBridge.offered(mapOf(SkillFiles.SERVER to builtIn()), emptyMap())

    private fun expectedNames(): List<String> =
        builtIn().map { ToolBridge.qualified(SkillFiles.SERVER, it.name) }

    private val messages = listOf(ChatMessage(role = ChatMessage.Role.USER, content = "اكتب الملف"))

    @Test
    fun `the openAi body parses with every offered tool`() {
        val body = WireBody.openAi(
            model = "test-model",
            systemPrompt = "system",
            messages = messages,
            tools = offered()
        )
        val names = body["tools"]?.jsonArray?.map {
            it.jsonObject["function"]?.jsonObject?.get("name")?.jsonPrimitive?.content
        }
        assertEquals("every offered tool must reach the body, not a truncated list", expectedNames(), names)
    }

    @Test
    fun `the anthropic body parses with every offered tool`() {
        val body = WireBody.anthropic(
            model = "test-model",
            systemPrompt = "system",
            messages = messages,
            tools = offered()
        )
        val names = body["tools"]?.jsonArray?.map { it.jsonObject["name"]?.jsonPrimitive?.content }
        assertEquals("every offered tool must reach the body, not a truncated list", expectedNames(), names)
    }

    @Test
    fun `every declaration's input schema parses as an object schema`() {
        // The extension schema is built at runtime from a declared path, so it is not a literal in
        // the tree and the body tests above only reach it when an extension is installed.
        val extension = ToolSchema.forTool(ExtensionTool(name = "test", path = "/things/{id}"))
        val schemas = builtIn().map { it.name to it.inputSchema } + ("test_extension" to extension)
        assertTrue("the list must cover the built-in tools, not an empty list", schemas.size >= 15)
        val broken = mutableListOf<String>()
        for ((name, schema) in schemas) {
            try {
                val parsed = Json.parseToJsonElement(schema).jsonObject
                if (parsed["type"]?.jsonPrimitive?.content != "object") {
                    broken += "$name: type is ${parsed["type"]}, not object"
                }
                if (parsed["properties"] !is JsonObject) {
                    broken += "$name: no properties object"
                }
            } catch (e: Exception) {
                broken += "$name: ${e.message}"
            }
        }
        assertEquals(
            "a schema that is not JSON throws while the request body is built, so the turn makes no request at all",
            emptyList<String>(),
            broken
        )
    }
}
