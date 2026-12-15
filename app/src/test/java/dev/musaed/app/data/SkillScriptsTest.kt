package dev.musaed.app.data

import dev.musaed.app.data.python.CodeOutcome
import dev.musaed.app.data.python.CodeRequest
import dev.musaed.app.data.python.CodeRunner
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A skill's script runs as the file it is.
 *
 * The two things that have to hold: what runs is the file on disk (not a retyped copy), and its
 * own folder is the working directory, so the relative paths it was written with still resolve.
 */
class SkillScriptsTest {

    private val root: File = Files.createTempDirectory("skills").toFile()

    private class RecordingRunner : CodeRunner {
        var last: CodeRequest? = null
        override suspend fun run(request: CodeRequest): CodeOutcome {
            last = request
            return CodeOutcome(stdout = "done", durationMs = 5)
        }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `the file on disk is what runs, from its own folder`() = runBlocking {
        val script = File(root, "arabic-style/scripts/clean.py").apply {
            parentFile?.mkdirs()
            writeText("print('from the file')\n")
        }
        val runner = RecordingRunner()

        val result = SkillScripts.run(
            root = root,
            argumentsJson = """{"path":"arabic-style/scripts/clean.py","args":"--strict x"}""",
            runner = runner
        )

        assertFalse("it ran: ${result.text}", result.isError)
        val request = runner.last ?: error("nothing ran")
        assertTrue("the file's own code is there", request.code.contains("from the file"))
        assertTrue("its folder is the working directory", request.workDir.endsWith("scripts"))
        assertTrue("the arguments arrive as argv", request.code.contains("--strict"))
        assertTrue("and the output comes back", result.text.contains("done"))
        assertEquals(script.name, "clean.py")
    }

    @Test
    fun `a path outside the skills folder never runs`() = runBlocking {
        val runner = RecordingRunner()
        val result = SkillScripts.run(
            root = root,
            argumentsJson = """{"path":"../../etc/passwd"}""",
            runner = runner
        )
        assertTrue("it is refused", result.isError)
        assertTrue("and nothing ran", runner.last == null)
    }
}
