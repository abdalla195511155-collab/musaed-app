package dev.musaed.app.data.scale

import dev.musaed.app.data.McpFailureKind
import dev.musaed.app.data.McpFailureText
import dev.musaed.app.data.McpToolResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * What a tool says when it comes back with nothing, and what the row is allowed to draw from it.
 *
 * The failure this pins down is not a crash. It is the quiet one: a filter that matched no row
 * drawn as a green step, a file the store never kept named "" in an answer that read "Wrote : 12
 * rows", a reader's own bug reported as a problem with the user's file. The model is told what it
 * needs to act; the row is told what actually happened; and the two are not the same flag.
 */
class ToolFailureTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var statement: File

    private fun lookup(name: String): SourceFile? =
        if (name == "statement.csv") SourceFile("statement.csv", statement) else null

    private val artifacts: (String, File, String) -> String? = { name, file, mime ->
        val extension = if (mime == "text/csv") "csv" else "xlsx"
        val stored = if (name.endsWith(".$extension")) name else "$name.$extension"
        file.copyTo(File(temp.root, stored), overwrite = true)
        stored
    }

    private fun call(
        tool: String,
        json: String,
        store: (String, File, String) -> String? = artifacts
    ): Answer = ScaleTools.run(tool, json, ::lookup, store)

    @Test
    fun `a query that matched no row is an answer, and is still not drawn as success`() {
        statement = ScaleFixture.statement(temp.root, 200)
        val answer = call(
            ScaleTools.QUERY_ROWS,
            """{"file":"statement.csv","where":"account = 999999"}"""
        )
        // Not an error: the tool did its job, and the count is the answer the model asked for.
        assertFalse(answer.text, answer.isError)
        assertTrue(answer.text.contains("No row matched"))
        // But the row may not be drawn as work that happened.
        assertEquals(McpFailureKind.EMPTY, answer.failure)
    }

    @Test
    fun `a filter that matched nothing writes no file, and says which`() {
        statement = ScaleFixture.statement(temp.root, 200)
        val answer = call(
            ScaleTools.WRITE_QUERY,
            """{"file":"statement.csv","name":"nothing","where":"account = 999999"}"""
        )
        assertTrue(answer.isError)
        assertEquals(McpFailureKind.EMPTY, answer.failure)
        assertTrue(answer.text.contains("Nothing was written"))
    }

    @Test
    fun `a file that is not there is named, not blamed on the app`() {
        statement = ScaleFixture.statement(temp.root, 10)
        val answer = call(ScaleTools.READ_ROWS, """{"file":"missing.csv"}""")
        assertTrue(answer.isError)
        assertEquals(McpFailureKind.NO_SUCH_FILE, answer.failure)
        assertTrue(answer.text, answer.text.contains("missing.csv"))
        assertFalse(answer.text, answer.text.contains("Exception"))
    }

    @Test
    fun `a store that keeps nothing is a failure, never an empty file name`() {
        val answer = call(
            ScaleTools.WRITE_ROWS,
            """{"name":"قيود","sheets":[{"name":"قيد","columns":["البيان"],"rows":[["إجمالي"]]}]}""",
            store = { _, _, _ -> null }
        )
        assertTrue(answer.isError)
        assertEquals(McpFailureKind.SAVE_FAILED, answer.failure)
        assertTrue(answer.text.contains("could not be saved"))
        assertFalse("the answer must not claim a file: " + answer.text, answer.text.startsWith("Wrote "))
    }

    @Test
    fun `a written file that saved is still a success with no reason attached`() {
        val answer = call(
            ScaleTools.WRITE_ROWS,
            """{"name":"قيود","sheets":[{"name":"قيد","columns":["البيان"],"rows":[["إجمالي"]]}]}"""
        )
        assertFalse(answer.text, answer.isError)
        assertNull(answer.failure)
        assertTrue(answer.text.startsWith("Wrote "))
    }

    @Test
    fun `every kind carries a sentence, so no failure is a red row with nothing on it`() {
        McpFailureKind.values().forEach { kind ->
            assertTrue("no sentence for $kind", McpFailureText.of(kind).isNotBlank())
        }
    }

    @Test
    fun `a reason and an error flag are two different things`() {
        val done = McpToolResult("done", false)
        assertNull(done.failure)
        val empty = McpToolResult("no row matched", false, failure = McpFailureKind.EMPTY)
        assertEquals(McpFailureKind.EMPTY, empty.failure)
        assertFalse(empty.isError)
        val failed = McpToolResult("could not be saved", true, failure = McpFailureKind.SAVE_FAILED)
        assertEquals(McpFailureKind.SAVE_FAILED, failed.failure)
        assertTrue(failed.isError)
    }
}
