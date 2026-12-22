package dev.musaed.app.data.reconcile

import dev.musaed.app.data.ArtifactWriter
import dev.musaed.app.data.extract.WorkbookWriter
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reconciliation engine's workbook, written out as a real file on these three fixtures.
 *
 * The device run that would write it through the chat has been red at the attachment picker, so the
 * comparison against another assistant's workbook has nothing to hold up on the app side. This
 * produces the same document the tool would: the engine's own render, through the same sheet reader
 * and the same workbook writer the tool uses, with no UI and no model in the path.
 *
 * It is an engine artefact and nothing more. It says nothing about the chat, the picker or the
 * attachment flow - those are the device test's to prove, and they are not proven.
 *
 * The fixtures are the generated test pair the device harness stages, never anyone's real
 * statements. The file lands in `build/engine-bench/` and the fast gate uploads that folder.
 */
class EngineWorkbookExportTest {

    private fun fixture(name: String): ByteArray {
        val candidates = listOf(
            File("src/androidTest/assets/$name"),
            File("app/src/androidTest/assets/$name")
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("fixture $name not found from ${File(".").absolutePath}")
        return file.readBytes()
    }

    @Test
    fun theEngineWritesItsWorkbookForTheseThreeFixtures() {
        val outcome = ReconcileFiles.run(
            banks = listOf(
                ReconcileFiles.BankFile(
                    "statement-september-2026.pdf",
                    fixture("statement-september-2026.pdf"),
                    "application/pdf"
                ),
                ReconcileFiles.BankFile(
                    "statement-august-september-2026.pdf",
                    fixture("statement-august-september-2026.pdf"),
                    "application/pdf"
                )
            ),
            ledgerName = "gl-september-2026.xlsx",
            ledgerBytes = fixture("gl-september-2026.xlsx"),
            ledgerType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            windowDays = 3
        )
        assertTrue("the engine refused these fixtures: ${outcome.text.take(300)}", !outcome.failed)

        // Exactly what the tool renders: the uncapped workbook, cut to the first sheet block.
        val rendered = outcome.workbook.ifBlank { outcome.text }
        val marker = rendered.indexOf("\n## ")
        val content = if (marker >= 0) rendered.substring(marker + 1) else rendered
        val sheets = ArtifactWriter.sheetsOf(content, ArtifactWriter.WorkbookStyle.RECONCILIATION)
        assertTrue("the engine's render has to name sheets", sheets.isNotEmpty())

        val bytes = WorkbookWriter.write(sheets)
        val dir = File("build/engine-bench").apply { mkdirs() }
        val target = File(dir, "reconciliation-gl-september-2026.xlsx")
        target.writeBytes(bytes)

        println("ENGINE_WORKBOOK ${target.absolutePath} ${bytes.size} bytes sheets=${sheets.map { it.name }}")
        assertTrue("the workbook has to hold bytes", bytes.size > 1000)
        assertTrue(
            "the workbook has to carry the statement and the ledger, not only a summary: " +
                sheets.map { it.name },
            sheets.size >= 4
        )
    }
}
