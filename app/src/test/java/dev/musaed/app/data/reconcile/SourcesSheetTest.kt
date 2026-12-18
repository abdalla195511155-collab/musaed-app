package dev.musaed.app.data.reconcile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The eighth sheet, «مصادر الأرقام والمعادلات», documents every numeric cell of the seven above it.
 *
 * It is built from their own text - each line is read back out of a row that already exists - so a
 * row cannot be added without being documented, and a figure cannot be documented as something it
 * is not. This test does the same walk independently: it reads the sheets, collects every field
 * that is a figure, and requires the documentation to have exactly one line for each of them,
 * naming the same sheet, the same cell and the same value. No expected count is typed in here; the
 * number comes from the sheets themselves.
 */
class SourcesSheetTest {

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
        openingBalance = 1_000.0,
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
        opening = 900.0,
        closing = null,
        problems = emptyList()
    )

    /** The report's own CSV rule, restated here so the test does not lean on the code it checks. */
    private fun fields(line: String): List<String> {
        val out = ArrayList<String>()
        val current = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quoted && c == '"' && line.getOrNull(i + 1) == '"' -> { current.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out += current.toString(); current.clear() }
                else -> current.append(c)
            }
            i++
        }
        out += current.toString()
        return out
    }

    private fun isFigure(field: String): Boolean {
        if (field == "غير متاح" || field.startsWith("=")) return true
        val bare = field.replace(",", "")
        if (bare.isEmpty() || bare.count { it == '.' } > 1) return false
        if (bare.indexOf('-') > 0) return false
        return bare.all { it.isDigit() || it == '.' || it == '-' } && bare.any { it.isDigit() }
    }

    private fun column(index: Int): String {
        var value = index
        val name = StringBuilder()
        while (value > 0) {
            name.insert(0, ('A' + (value - 1) % 26))
            value = (value - 1) / 26
        }
        return name.toString()
    }

    @Test
    fun `every figure in the workbook has exactly one line in the documentation sheet`() {
        val st = statement("2026-09-01" to 100.0, "2026-09-30" to -40.0)
        val lg = ledger("2026-09-05" to 100.0, "2026-09-20" to -40.0, "2026-09-25" to -7.0)
        val result = Reconciler.match(st, lg, windowDays = 2)
        val text = ReconcileReport.text("statement.pdf", st, "gl.xlsx", lg, result)

        val blocks = text.split("\n## ").map { it.removePrefix("## ").trim() }
            .filter { it.isNotEmpty() }
        val docTitle = "مصادر الأرقام والمعادلات"
        val doc = blocks.firstOrNull { it.startsWith(docTitle) }
            ?: error("the workbook has no documentation sheet; sheets were: " +
                blocks.map { it.lines().first() })

        // What the sheets themselves hold: sheet -> cell -> figure.
        val expected = LinkedHashMap<String, LinkedHashMap<String, String>>()
        for (block in blocks) {
            val title = block.lines().first().removePrefix("## ").trim()
            if (title == docTitle) continue
            val cells = LinkedHashMap<String, String>()
            block.lines().drop(1).forEachIndexed { lineIndex, line ->
                fields(line).forEachIndexed { index, field ->
                    if (isFigure(field)) cells[column(index + 1) + (lineIndex + 1)] = field
                }
            }
            expected[title] = cells
        }

        // What the documentation says.
        val documented = HashMap<String, String>()
        // drop(1) is the title line; the column header under it names no cell either.
        val rows = doc.lines().drop(1).filter { it.isNotBlank() && !it.startsWith("الشيت,") }
        for (line in rows) {
            val f = fields(line)
            if (f.size < 4) continue
            documented[f[0] + "!" + f[1]] = f[3]
        }

        val wanted = expected.flatMap { (sheet, cells) -> cells.map { (cell, value) -> "$sheet!$cell" to value } }
        assertTrue("the sheets carry figures to document", wanted.isNotEmpty())
        // Report the difference by name rather than only by count: a count says a line is wrong,
        // the two lists say which line and on which side.
        val missing = wanted.filter { (key, value) -> documented[key] != value }
        val extra = documented.filterKeys { key -> wanted.none { it.first == key } }
        assertEquals(
            "every figure in the sheets has a documentation line, and every line names one: " +
                "missing=$missing extra=$extra",
            0,
            missing.size + extra.size
        )
    }

    @Test
    fun `the documentation names the sheet, the cell, the kind and the window`() {
        val st = statement("2026-09-01" to 100.0, "2026-09-30" to -40.0)
        val lg = ledger("2026-09-05" to 100.0, "2026-09-20" to -40.0)
        val result = Reconciler.match(st, lg, windowDays = 2)
        val text = ReconcileReport.text("statement.pdf", st, "gl.xlsx", lg, result)
        val doc = text.split("\n## ").first { it.startsWith("مصادر الأرقام والمعادلات") }

        assertTrue("the header names every column it fills: $doc",
            doc.contains("الشيت") && doc.contains("الخلية") && doc.contains("البند") &&
                doc.contains("القيمة") && doc.contains("النوع") && doc.contains("الفترة") &&
                doc.contains("الحالة"))
        assertTrue("a formula is named as a formula", doc.contains("معادلة"))
        assertTrue("a computed figure is named as computed", doc.contains("رقم محسوب"))
        assertTrue("and the sheet's own window is carried onto each line",
            doc.contains("2026-09-01"))
    }
}
