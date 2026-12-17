package dev.musaed.app.data

import dev.musaed.app.data.extensions.ForkedSkill
import dev.musaed.app.data.python.PythonTool
import dev.musaed.app.data.reconcile.ReconcileTool
import dev.musaed.app.data.scale.ScaleTools
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app's own tools, checked where the model actually reads them: the request body.
 *
 * Two failures are silent and both cost a whole turn. A tool the app declares but never sends is
 * invisible to the model, which then works around it by hand. A description that arrives cut short
 * is a tool picked for the wrong reason, or not picked at all, which is exactly what the thin
 * one-line route reasons caused. So the checks below run on the JSON that goes on the wire, not on
 * the declarations in memory.
 *
 * The length floor is deliberate rather than arbitrary: a description shorter than this cannot say
 * what the tool does and when to prefer it over the tool next to it, which is the whole job.
 */
class OfferedToolsTest {

    private val MIN_DESCRIPTION = 120

    /** Every tool the app offers itself, in the shape ChatRepository puts on the wire. */
    private fun offered(): Map<String, List<McpTool>> {
        val local = buildList {
            add(PythonTool.declaration)
            add(ReconcileTool.declaration)
            add(ArtifactWriter.declaration)
            add(PlanSteps.declaration)
            add(WebSearch.declaration)
            add(WebSearch.readDeclaration)
            add(SkillScripts.declaration)
            add(SkillFiles.declaration)
            add(AddOnSkills.declaration)
            add(ForkedSkill.declaration)
            MemoryTools.declarations.forEach { add(it) }
            ScaleTools.declarations.forEach { add(McpTool(it.name, it.description, it.inputSchema, it.readOnly)) }
        }
        return mapOf(PythonTool.SERVER to local)
    }

    private fun flat(): List<McpTool> = offered().values.flatten()

    @Test
    fun `every offered tool says what it does and when to prefer it`() {
        val short = flat().filter { it.description.trim().length < MIN_DESCRIPTION }
            .map { "${it.name} (${it.description.trim().length} chars)" }
        assertTrue("too thin to be picked for the right reason: $short", short.isEmpty())
    }

    @Test
    fun `no two tools are described the same way`() {
        val seen = mutableMapOf<String, String>()
        val clashes = mutableListOf<String>()
        flat().forEach { tool ->
            val previous = seen.put(tool.description.trim(), tool.name)
            if (previous != null) clashes.add("$previous and ${tool.name}")
        }
        assertTrue("one description for two tools: $clashes", clashes.isEmpty())
    }

    @Test
    fun `the openai body carries every tool with its whole description`() {
        val tools = offered()
        val body = WireBody.openAi("m", "sys", emptyList(), tools)
        val declared = body["tools"]!!.jsonArray.map { it.jsonObject["function"]!!.jsonObject }
        val expected = flat()
        assertEquals("the body must carry every offered tool", expected.size, declared.size)
        expected.forEach { tool ->
            val sent = declared.firstOrNull {
                it["name"]!!.jsonPrimitive.content == ToolBridge.qualified(PythonTool.SERVER, tool.name)
            } ?: error("${tool.name} is declared and not sent")
            assertEquals("${tool.name} arrived with a different description", tool.description, sent["description"]!!.jsonPrimitive.content)
            assertEquals(
                "${tool.name} arrived with a different schema",
                Json.parseToJsonElement(tool.inputSchema),
                sent["parameters"]!!
            )
        }
    }

    @Test
    fun `the anthropic body carries every tool with its whole description`() {
        val body = WireBody.anthropic("m", "sys", emptyList(), offered())
        val declared = body["tools"]!!.jsonArray.map { it.jsonObject }
        val expected = flat()
        assertEquals("the body must carry every offered tool", expected.size, declared.size)
        expected.forEach { tool ->
            val sent = declared.firstOrNull {
                it["name"]!!.jsonPrimitive.content == ToolBridge.qualified(PythonTool.SERVER, tool.name)
            } ?: error("${tool.name} is declared and not sent")
            assertEquals("${tool.name} arrived with a different description", tool.description, sent["description"]!!.jsonPrimitive.content)
        }
    }
}
