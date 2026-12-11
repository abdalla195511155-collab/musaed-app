package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.ArtifactStore
import dev.musaed.app.data.ArtifactWriter
import dev.musaed.app.data.extract.TextExtraction
import dev.musaed.app.data.reconcile.ReconcileFiles
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Throwaway: renders the four-sheet workbook from the two real fixtures so a person can open it.
 * Runs only on the render-workbook branch; it is deleted with the branch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RenderWorkbookOnce {

    private val xlsxMime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    @Test
    fun render() {
        val dir = File("src/test/resources/reconciliation")
        val outcome = ReconcileFiles.run(
            bankName = "statement-september-2026.pdf",
            bankBytes = File(dir, "statement-september-2026.pdf").readBytes(),
            bankType = "application/pdf",
            ledgerName = "gl-september-2026.xlsx",
            ledgerBytes = File(dir, "gl-september-2026.xlsx").readBytes(),
            ledgerType = xlsxMime,
            windowDays = 3
        )
        val text = outcome.text
        println("=== REPORT HEAD ===")
        println(text.lines().take(14).joinToString("\n"))

        val start = text.lines().indexOfFirst { it.startsWith("## ") }
        assertTrue("the report has to carry the four blocks", start >= 0)
        val content = text.lines().drop(start).joinToString("\n")

        val store = ArtifactStore(ApplicationProvider.getApplicationContext<Application>())
        val result = ArtifactWriter.write(
            store, null, "reconciliation-september-2026.xlsx", "xlsx", content
        )
        assertFalse(result.text, result.isError)
        val artifact = store.artifacts.value.single()
        val written = File(store.pathOf(artifact))
        val bytes = written.readBytes()

        val out = File("/tmp/rendered").apply { mkdirs() }
        File(out, "reconciliation-september-2026.xlsx").writeBytes(bytes)
        File(out, "reconciliation-september-2026-report.txt").writeText(text)
        File(out, "reconciliation-september-2026-blocks.txt").writeText(content)

        val read = TextExtraction.extract(bytes, xlsxMime, artifact.name)
        println("=== READ BACK === status=${read.status} sheets=${read.tables.map { it.name }}")
        assertTrue("the workbook has to be readable: ${read.reason}", read.isUsable)
        println("=== WROTE === ${artifact.name} ${bytes.size} bytes")
        println("=== TOOL SAID === " + result.text)
    }
}
