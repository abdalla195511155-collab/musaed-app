package dev.musaed.app.data

import dev.musaed.app.data.python.CodeRequest
import dev.musaed.app.data.python.CodeRunner
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Running a skill's own script, not only reading it.
 *
 * A skill that ships a script used to reach the model as text: the body said "run scripts/x.py" and
 * the model had to retype it, which is where a file's behaviour drifts from the file. This runs the
 * file itself, in the sandbox the app already has, with the script's own folder as the working
 * directory so its relative paths resolve the way they do for the person who wrote it.
 */
object SkillScripts {

    const val SERVER = "musaed"
    const val TOOL = "run_skill_script"

    /** A script may run this long; the app's own limit for one Python call is the same order. */
    const val TIMEOUT_MS = 5 * 60 * 1000L

    val declaration = McpTool(
        name = TOOL,
        description = "Run a script that belongs to an installed skill, by its path, for example " +
            "arabic-style/scripts/clean.py. Optional args are passed as command-line arguments. " +
            "The script runs on the phone in the app's Python sandbox, its folder is the working " +
            "directory, and what it writes is returned. Use this instead of retyping a script " +
            "that a skill already ships.",
        inputSchema = """{"type":"object","properties":{""" +
            """"path":{"type":"string","description":"script path inside the skills folder"},""" +
            """"args":{"type":"string","description":"optional space-separated arguments"}},""" +
            """"required":["path"]}""",
        readOnly = false
    )

    fun qualifiedName(): String = ToolBridge.qualified(SERVER, TOOL)

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Reads the script and runs it.
     *
     * The preamble sets `__file__` and `sys.argv`, so a script that reads its own folder or parses
     * arguments behaves as it would outside the app. A path that leaves the skills folder is
     * refused before anything runs.
     */
    suspend fun run(
        root: File,
        argumentsJson: String,
        runner: CodeRunner
    ): McpToolResult = withContext(Dispatchers.IO) {
        val args = runCatching { json.parseToJsonElement(argumentsJson).jsonObject }.getOrNull()
        val path = args?.get("path")?.jsonPrimitive?.content.orEmpty()
        if (path.isBlank()) return@withContext McpToolResult("path is required.", true)
        val script = SkillFiles.resolve(root, path)
            ?: return@withContext McpToolResult(
                "مفيش سكربت بالمسار ده جوه المهارات: $path",
                true
            )
        val code = runCatching { script.readText() }.getOrNull()
            ?: return@withContext McpToolResult("مش قادر أقرا السكربت: $path", true)
        if (code.length > SkillFiles.MAX_CHARS * 5) {
            return@withContext McpToolResult("السكربت أكبر من إنه يتشغّل من هنا: $path", true)
        }
        val extra = args?.get("args")?.jsonPrimitive?.content.orEmpty()
        val argv = listOf(script.name) + extra.split(' ').filter { it.isNotBlank() }
        val preamble = buildString {
            appendLine("import sys")
            appendLine("sys.argv = ${argv.joinToString(", ", "[", "]") { "\"" + it.replace("\"", "\\\"") + "\"" }}")
            appendLine("__file__ = ${"\"\"\""}${script.absolutePath}${"\"\"\""}")
            appendLine()
        }
        val outcome = runner.run(
            CodeRequest(
                code = preamble + code,
                workDir = script.parentFile?.absolutePath ?: root.absolutePath,
                timeoutMs = TIMEOUT_MS,
                maxOutputChars = 20_000,
                // A skill script is ordinary code the user installed; the sandbox still has no
                // network unless the app's own policy gives it one.
                allowNetwork = false
            )
        )
        val text = buildString {
            appendLine("ran ${script.name} from ${script.parentFile?.name ?: ""}")
            outcome.stdout.takeIf { it.isNotBlank() }?.let { appendLine(it) }
            outcome.stderr.takeIf { it.isNotBlank() }?.let { appendLine(it) }
            outcome.error.takeIf { it.isNotBlank() }?.let { appendLine("error:\n$it") }
            outcome.failure.takeIf { it.isNotBlank() }?.let { appendLine(it) }
        }.trim()
        McpToolResult(text.ifBlank { "السكربت خلص من غير أي مخرجات." }, outcome.failure.isNotBlank())
    }
}
