package dev.musaed.app

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.python.PythonRuntime
import dev.musaed.app.data.python.PythonTool
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * A real Claude skill script, run on the phone.
 *
 * The script is `skills/data-context-extractor/scripts/package_data_skill.py` from
 * github.com/anthropics/knowledge-work-plugins, copied byte for byte into the test APK's assets
 * and not edited. It is the only script in the finance and data bundles.
 *
 * The test does what the model does: the script arrives as a file in the run, it is executed
 * unmodified through `run_python` on the shipped CPython, and the zip it writes lands in the
 * app's own file store. Nothing here is a fake interpreter, so a green run is the claim
 * "a Claude skill's Python runs inside Musaed", not a claim about the reader.
 */
@RunWith(AndroidJUnit4::class)
class SkillScriptTest {

    private lateinit var app: Context
    private lateinit var dir: File
    private lateinit var records: FileRecordStore
    private lateinit var artifacts: ArtifactStore

    @Before
    fun setUp() {
        app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        dir = File(app.cacheDir, "skill-script-test").apply {
            deleteRecursively()
            mkdirs()
        }
        records = FileRecordStore(File(dir, "files.json"))
        artifacts = ArtifactStore(app)

        val stored = File(dir, "package_data_skill.py")
        InstrumentationRegistry.getInstrumentation().context.assets
            .open("skill-scripts/package_data_skill.py")
            .use { input -> stored.outputStream().use { output -> input.copyTo(output) } }
        records.add(
            FileRecord(
                displayName = "package_data_skill",
                originalName = "package_data_skill.py",
                mime = "text/x-python",
                sizeBytes = stored.length(),
                sha256 = "test",
                storagePath = stored.absolutePath
            )
        )
    }

    private fun run(code: String, timeoutMs: Long = 120_000): dev.musaed.app.data.McpToolResult =
        PythonTool.run(
            files = records.all(),
            artifacts = artifacts,
            conversationId = "skill-script",
            argumentsJson = buildJsonObject {
                put("code", JsonPrimitive(code))
                put("timeout_ms", JsonPrimitive(timeoutMs))
            }.toString(),
            runner = PythonRuntime(app),
            root = File(dir, "python")
        )

    @Test
    fun the_data_bundles_python_runs_unmodified_and_writes_a_file() {
        val result = run(
            """
            import musaed, pathlib, tempfile
            # The skill's own script, as read_skill_file would hand it over.
            source = musaed.read("package_data_skill.py")
            module = {"__name__": "musaed_skill"}
            exec(compile(source, "package_data_skill.py", "exec"), module)
            print("loaded", "package_skill" in module, "validate_skill" in module)

            skill = pathlib.Path(tempfile.mkdtemp()) / "demo-skill"
            (skill / "references").mkdir(parents=True)
            (skill / "SKILL.md").write_text(
                "---\nname: demo-skill\ndescription: A demo skill used by the device test.\n---\n\nDo the thing.\n",
                encoding="utf-8",
            )
            (skill / "references" / "notes.md").write_text("notes\n", encoding="utf-8")

            packed = module["package_skill"](str(skill), musaed.outputs_dir)
            print("PACKED", bool(packed))
            """.trimIndent()
        )

        assertFalse("the run failed: ${result.text}", result.isError)
        assertTrue(
            "the script's own functions are defined: ${result.text}",
            result.text.contains("loaded True True")
        )
        assertTrue(
            "the script's own validation accepted the skill and it zipped it: ${result.text}",
            result.text.contains("Successfully packaged skill to:")
        )
        assertTrue("and the call returned a path: ${result.text}", result.text.contains("PACKED True"))

        val artifact = artifacts.artifacts.value.firstOrNull { it.name == "demo-skill.zip" }
        assertTrue("the zip is a file the user can open: ${result.text}", artifact != null)
        assertTrue("and it has the skill in it", artifact!!.sizeBytes > 100)
    }
}
