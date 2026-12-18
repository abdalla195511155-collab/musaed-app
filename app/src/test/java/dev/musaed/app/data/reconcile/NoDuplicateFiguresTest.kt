package dev.musaed.app.data.reconcile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The same label may not carry two different figures without a window saying why.
 *
 * «قيود الدفتر» means 3,000 over the file and 1,350 over September; both are true and neither is
 * wrong, but a workbook that prints both under one label, with no window on either, teaches its
 * reader that the figures are unreliable. The rule this test enforces is the one the owner set:
 * a figure either has one value or says which period it is over.
 *
 * Everything here is derived from the workbook's own text. Nothing is typed in.
 */
class NoDuplicateFiguresTest {

    private fun statement(vararg rows: Pair<String, Double>) = StatementTable(
        rows = rows.mapIndexed { i, (date, amount) ->
            StatementRow(i + 1, 1, date, "", "", "حركة $i", "", amount, 0.0)
        },
        problems = emptyList(),
        pageCount = 1,
        headerLinesDropped = 0,
        account = null,
        periodFrom = rows.minOf { it.first },
        periodTo = rows.maxOf { it.first },
        chainBreaks = 0,
        openingBalance = null,
        closingBalance = null
    )

    private fun ledger(vararg rows: Pair<String, Double>) = LedgerTable(
        rows = rows.mapIndexed { i, (date, signed) ->
            LedgerRow(
                index = i + 1,
                sheetRow = i + 2,
                date = date,
                description = "قيد $i",
                debit = if (signed > 0) signed else 0.0,
                credit = if (signed < 0) -signed else 0.0
            )
        },
        layout = null,
        opening = null,
        closing = null,
        problems = emptyList()
    )


    /** The same rule the report uses for a figure: money or an integer, never a date. */
    private fun isFigure(field: String): Boolean {
        if (field.startsWith("=")) return true
        val bare = field.replace(",", "")
        if (bare.isEmpty() || bare.count { it == '.' } > 1) return false
        if (bare.indexOf('-') > 0) return false
        return bare.all { it.isDigit() || it == '.' || it == '-' } && bare.any { it.isDigit() }
    }

    @Test
    fun `no label carries two figures unless a window is named`() {
        // A ledger that runs outside the statement's period, so the same label really does have
        // two defensible values: the period's and the file's.
        val st = statement("2026-09-10" to 100.0, "2026-09-30" to -40.0)
        val lg = ledger("2026-02-01" to 500.0, "2026-09-10" to 100.0, "2026-09-25" to -7.0)
        val result = Reconciler.match(st, lg, windowDays = 2)
        val text = ReconcileReport.text("statement.pdf", st, "gl.xlsx", lg, result)

        // label -> every figure written beside it, with whether that row named a window
        val seen = LinkedHashMap<String, MutableList<Pair<String, Boolean>>>()
        for (block in text.split("\n## ").map { it.trim() }.filter { it.isNotEmpty() }) {
            if (block.startsWith("مصادر الأرقام والمعادلات")) continue
            val lines = block.lines()
            val sheetWindow = lines.firstOrNull { it.startsWith("الفترة:") }.orEmpty()
            for (line in lines.drop(1)) {
                val fields = line.split(",")
                if (fields.size < 2) continue
                val label = fields[0].trim()
                val figure = fields[1].trim()
                // Only a row whose first cell is a label counts: in a data sheet the first cell is
                // a row number or a date, and two different figures beside "1" say nothing about a
                // duplicated label. This test is about labels, so it reads only label rows.
                if (label.isEmpty() || figure.isEmpty()) continue
                if (isFigure(label)) continue
                if (!isFigure(figure)) continue
                val named = sheetWindow.isNotBlank() ||
                    label.contains("فترة") || label.contains("الفترة") ||
                    fields.drop(2).any { it.contains("فترة") }
                seen.getOrPut(label) { ArrayList() } += figure to named
            }
        }

        val unexplained = seen.filter { (_, values) ->
            values.map { it.first }.distinct().size > 1 && values.none { it.second }
        }
        assertEquals(
            "these labels carry more than one figure and no row names a window: $unexplained",
            0,
            unexplained.size
        )
        assertTrue("the workbook has labels to check", seen.isNotEmpty())
    }
}
