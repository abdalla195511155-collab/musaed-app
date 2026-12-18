package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.ArtifactKind
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ContentStore
import dev.musaed.app.data.FileIngestor
import dev.musaed.app.data.FileRecord
import dev.musaed.app.data.FileRecordStore
import dev.musaed.app.data.TurnSteps
import dev.musaed.app.data.reconcile.ReconcileTool
import dev.musaed.app.data.workpaper.DeclaredShape
import dev.musaed.app.data.workpaper.TurnShape
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The approved demo is one statement and one ledger, and both have to be read.
 *
 * The released build was reported taking only one bank file when the singular and plural
 * parameters were both given. The approved path names one of each, so what this proves is narrower
 * and exact: with one statement and one ledger supplied, the tool reads both of them and the
 * workbook it writes is built from both.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReconcileTwoInputTest {

    private lateinit var dir: File
    private lateinit var records: FileRecordStore
    private lateinit var ingestor: FileIngestor
    private lateinit var artifacts: ArtifactStore

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        dir = File(app.cacheDir, "two-input").apply {
            deleteRecursively()
            mkdirs()
        }
        records = FileRecordStore(File(dir, "files.json"))
        ingestor = FileIngestor(records, ContentStore(File(dir, "store")))
        artifacts = ArtifactStore(app)
    }

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/reconciliation/$name")!!.use { it.readBytes() }

    private fun ingest(name: String): FileRecord =
        ingestor.ingest(name, 0L) { ByteArrayInputStream(resource(name)) }

    @Test
    fun `the statement and the ledger are both read, and the workbook is built from both`() {
        ingest("statement-september-2026.pdf")
        ingest("gl-september-2026.xlsx")

        val result = ReconcileTool.run(
            files = records,
            argumentsJson = """{"bank_file":"statement-september-2026.pdf","ledger_file":"gl-september-2026.xlsx"}""",
            artifacts = artifacts,
            conversationId = "chat-1",
            callId = "call-1"
        )

        assertFalse("the run has to succeed: ${result.text.takeLast(900)}", result.isError)
        assertTrue(
            "the statement's own numbers are in the answer: ${result.text.take(300)}",
            result.text.contains("statement: 600 rows rebuilt")
        )
        assertTrue(
            "and the ledger it was matched against is named",
            result.text.contains("gl-september-2026")
        )
        assertNotNull("a workbook was written, and its id came back for the card", result.artifactId)
        val written = artifacts.artifacts.value.first { it.id == result.artifactId }
        assertEquals("call-1", written.callId)
        assertTrue("the file is on disk", artifacts.fileFor(written)?.isFile == true)
    }

    @Test
    fun `a tool that reports its counts as data is trusted, and a parsed one is not`() {
        val structured = TurnSteps.factsOf(
            resultText = "anything at all",
            ok = true,
            structured = listOf("600 سطر", "طابقت 94 من 96")
        )
        assertEquals(listOf("600 سطر", "طابقت 94 من 96"), structured)
        val parsed = TurnSteps.factsOf("600 rows rebuilt", ok = true)
        assertTrue("the same count read from text", parsed.any { it.contains("600") })
    }

    @Test
    fun `an opened step carries counts and a duration, and none of the answer's text`() {
        val long = "statement: 600 rows rebuilt\nmatched 94 of 96\n2 exceptions\n" + "بيانات ".repeat(400)
        val steps = TurnSteps.begin(emptyList(), "مطابقة", 1_000L).first
        val done = TurnSteps.finish(steps, steps.first().id, true, long, 2_400L).first()

        assertTrue("a duration", done.facts.any { it.contains("1.4") })
        assertTrue("the matched pair", done.facts.any { it.contains("94") && it.contains("96") })
        assertTrue("the rows read", done.facts.any { it.contains("600") })
        assertTrue("no prose from the answer", done.facts.none { it.contains("بيانات") })
        assertTrue("and it is short", done.facts.size <= TurnSteps.OPENED_LINES)
        assertTrue(
            "counts read out of the answer's words are marked unverified",
            !done.factsVerified
        )
    }

    @Test
    fun `the route carries the turn's shape, and a request that named its own sheets is measured`() {
        // The fourth route that writes a file. It never received the turn's shape, so a request
        // that asked for its own sheets got the skill's four and nothing noticed. The shape now
        // reaches the writer through this route: the workbook it builds is measured against the
        // sheets the request named, and refused when one of them is not there.
        ingest("statement-september-2026.pdf")
        ingest("gl-september-2026.xlsx")
        // The workbook now carries «المطابقة» and «ملخص» itself, so naming those two no longer
        // proves anything. The shape is asked for a sheet the workbook genuinely does not build,
        // and the refusal has to name it: that is the route carrying the shape, not the sheets.
        val declared = DeclaredShape.from("اعمل ملف فيه ورقة اسمها «المطابقة» وورقة «تباين»")
        assertNotNull("the request's shape was read", declared)

        val refused = ReconcileTool.run(
            files = records,
            argumentsJson = """{"bank_file":"statement-september-2026.pdf","ledger_file":"gl-september-2026.xlsx"}""",
            artifacts = artifacts,
            conversationId = "chat-1",
            callId = "call-1",
            turnShape = TurnShape(declared = declared, allowCsv = false)
        )
        assertTrue("the request's shape reaches this route: ${refused.text.takeLast(900)}", refused.isError)
        assertTrue(
            "the refusal names the sheet the request asked for: ${refused.text.takeLast(900)}",
            refused.text.contains("تباين")
        )

        // And with nothing declared the same call writes, so the refusal above is the shape and
        // not the route failing on its own inputs.
        val written = ReconcileTool.run(
            files = records,
            argumentsJson = """{"bank_file":"statement-september-2026.pdf","ledger_file":"gl-september-2026.xlsx"}""",
            artifacts = artifacts,
            conversationId = "chat-1",
            callId = "call-2",
            turnShape = TurnShape(declared = null, allowCsv = false)
        )
        assertFalse("the same call without a declared shape writes: ${written.text.takeLast(900)}", written.isError)
    }

}
