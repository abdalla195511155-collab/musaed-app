package dev.musaed.app.data

import dev.musaed.app.data.python.PythonTool
import dev.musaed.app.data.reconcile.ReconcileTool
import dev.musaed.app.data.scale.ScaleTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The routes a failed call can take, held to the tools that actually exist.
 *
 * A map of alternatives is only worth having if every name in it is a tool this build ships and
 * every route reaches the bar of the job it is offered for. Both of those are cheap to break by
 * hand and impossible to notice at runtime until a turn needs the fallback and finds nothing, so
 * they are asserted here.
 */
class CapabilityMapTest {

    private fun exists(tool: String): Boolean =
        ScaleTools.handles(tool) ||
            tool == PythonTool.TOOL ||
            tool == ReconcileTool.TOOL ||
            tool == ArtifactWriter.TOOL

    @Test
    fun `every route names a tool this build has`() {
        CapabilityMap.shapes.forEach { shape ->
            shape.routes.forEach { route ->
                assertTrue(
                    "shape \"${shape.name}\" routes to \"${route.tool}\", which is not a tool here",
                    exists(route.tool)
                )
                assertTrue("a route with no reason is not a route", route.why.length > 20)
            }
        }
    }

    @Test
    fun `no shape offers the same tool twice`() {
        CapabilityMap.shapes.forEach { shape ->
            val tools = shape.routes.map { it.tool }
            assertEquals("shape \"${shape.name}\" repeats a tool", tools.size, tools.toSet().size)
        }
    }

    @Test
    fun `every shape has a route that clears its own floor`() {
        CapabilityMap.shapes.forEach { shape ->
            assertTrue(
                "shape \"${shape.name}\" asks for ${shape.floor} and nothing in it reaches that",
                shape.routes.any { it.meets >= shape.floor }
            )
        }
    }

    @Test
    fun `a workbook that has to match a design never falls back to the values writer`() {
        val shape = CapabilityMap.shapes.single { it.name == "write a workbook to a design" }
        assertEquals(CapabilityMap.Floor.FORMATTED, shape.floor)
        assertTrue(shape.routes.none { it.tool == ScaleTools.WRITE_ROWS })
        // The one route it has is the code path, and it is also the last one.
        assertEquals(PythonTool.TOOL, shape.routes.first().tool)
        assertNull(CapabilityMap.next(PythonTool.TOOL))
    }

    @Test
    fun `a failure names the next call, and the end of a shape names the wall`() {
        assertEquals(PythonTool.TOOL, CapabilityMap.next(ScaleTools.PDF_PAGES)?.tool)
        assertEquals(PythonTool.TOOL, CapabilityMap.next(ScaleTools.READ_ROWS)?.tool)
        assertEquals(PythonTool.TOOL, CapabilityMap.next(ScaleTools.WRITE_ROWS)?.tool)
        assertEquals(ScaleTools.JOIN, CapabilityMap.next(ReconcileTool.TOOL)?.tool)
        assertNull("the last route has nothing behind it", CapabilityMap.next(PythonTool.TOOL))
        assertTrue(CapabilityMap.wall(PythonTool.TOOL).contains("last route"))
        assertTrue(CapabilityMap.wall(ScaleTools.PDF_PAGES).contains("OCR"))
    }

    @Test
    fun `a filter that matched nothing goes back to the file's columns, not to another filter`() {
        val next = CapabilityMap.next(ScaleTools.QUERY_ROWS, McpFailureKind.EMPTY)
        assertNotNull(next)
        assertEquals(ScaleTools.PROFILE, next!!.tool)
        assertTrue(next.why.contains("columns"))
        // The same tool with a real failure does route on, because the tool itself is the problem:
        // the next way to ask the same question is the other reader, not the profile.
        assertEquals(ScaleTools.AGGREGATE, CapabilityMap.next(ScaleTools.QUERY_ROWS, McpFailureKind.UNREADABLE)?.tool)
    }

    @Test
    fun `a tool the map does not know has no invented route`() {
        assertNull(CapabilityMap.shapeOf("github__create_issue"))
        assertNull(CapabilityMap.next("github__create_issue", McpFailureKind.UNAUTHORIZED))
        assertFalse(CapabilityMap.wall("github__create_issue").contains("OCR"))
    }

    @Test
    fun `the prompt tells the model to take the route, and never to lower the bar`() {
        assertTrue(DEFAULT_SYSTEM_PROMPT.contains(FALLBACK_SENTENCE))
        assertTrue(FALLBACK_SENTENCE.contains("do not ask which way to go"))
        assertTrue(FALLBACK_SENTENCE.contains("there is no further route"))
        assertTrue(FALLBACK_SENTENCE.contains("openpyxl"))
        assertTrue("a run the app stopped is told to say so", STOPPED_SENTENCE.contains("stopped by the app"))
    }
}
