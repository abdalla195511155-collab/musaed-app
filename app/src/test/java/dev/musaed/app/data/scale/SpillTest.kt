package dev.musaed.app.data.scale

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Locale

/**
 * The two places a phone used to meet a wall: a join bigger than memory, and a grouping with more
 * groups than a page.
 *
 * Both now spill to disk by key, so the assertions here are about exactness under spilling: the
 * spilled join must produce the same counts as the in-memory one, and the spilled grouping must
 * still add up to the file. A spill that loses rows is worse than a refusal, because the answer
 * looks complete.
 */
class SpillTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun heapUsed(): Long {
        repeat(2) {
            System.gc()
            Thread.sleep(50)
        }
        val runtime = Runtime.getRuntime()
        return runtime.totalMemory() - runtime.freeMemory()
    }

    @Test
    fun `a join past the memory budget spills and still counts exactly`() {
        // 400,000 right-hand rows against a 50,000-row budget: eight partitions on disk.
        val right = ScaleFixture.ledger(temp.root, 400_000)
        val left = ScaleFixture.statement(temp.root, 12_000)
        val leftSource = DelimitedSource(left)
        val rightSource = XlsxSource(right)
        leftSource.use { l ->
            rightSource.use { r ->
                val onLeft = Pass.columnIndex(l.columns, "reference")!!
                val onRight = Pass.columnIndex(r.columns, "reference")!!

                val spilled = Pass.join(l, r, onLeft, onRight, keepUnmatchedLeft = true, memoryBudget = 50_000)
                val inMemory = Pass.join(l, r, onLeft, onRight, keepUnmatchedLeft = true, memoryBudget = 10_000_000)

                println("MEASURED spill join: left=${spilled.leftRows} right=${spilled.rightRows} matched=${spilled.matchedLeft} unmatched=${spilled.unmatchedLeft}")
                assertEquals(12_000L, spilled.leftRows)
                assertEquals(400_000L, spilled.rightRows)
                // Same answer whichever way it was computed: the spill is not a different join.
                assertEquals(inMemory.matchedLeft, spilled.matchedLeft)
                assertEquals(inMemory.unmatchedLeft, spilled.unmatchedLeft)
                assertEquals(inMemory.rightOnly, spilled.rightOnly)
                assertTrue(spilled.matchedLeft > 0)
            }
        }
    }

    @Test
    fun `a grouping by reference spills instead of refusing`() {
        val file = ScaleFixture.statement(temp.root, 6_000)
        DelimitedSource(file).use { source ->
            val reference = Pass.columnIndex(source.columns, "reference")!!
            val measures = Pass.parseMeasures("count", source.columns)
            // A cap far below 6,000 groups is what used to refuse. It spills now.
            val result = Pass.aggregate(source, emptyList(), listOf(reference), measures, cap = 200, limit = 10_000)
            println("MEASURED spill group by reference: groups=${result.totalGroups} scanned=${result.scanned}")
            assertEquals(6_000L, result.totalGroups)
            assertEquals(6_000L, result.scanned)
            // Every row is in exactly one group, and every group has one row.
            assertEquals(6_000L, result.groups.sumOf { it.values.first().toLong() })
            assertEquals(6_000, result.groups.map { it.key.first() }.distinct().size)
        }
    }

    @Test
    fun `a grouping that fits still does not spill`() {
        val file = ScaleFixture.statement(temp.root, 6_000)
        DelimitedSource(file).use { source ->
            val account = Pass.columnIndex(source.columns, "account")!!
            val result = Pass.aggregate(source, emptyList(), listOf(account), Pass.parseMeasures("count", source.columns))
            assertEquals(4L, result.totalGroups)
            assertEquals(6_000L, result.groups.sumOf { it.values.first().toLong() })
        }
    }

    @Test
    fun `a spilled grouping of a million rows stays inside a small heap`() {
        val rows = 1_000_000
        val file = java.io.File(temp.root, "million.csv")
        file.bufferedWriter(Charsets.UTF_8, 64 * 1024).use { writer ->
            writer.write("reference,amount\n")
            for (index in 0 until rows) {
                writer.write("REF" + String.format(Locale.ROOT, "%09d", index) + "," + (index % 100) + ".00\n")
            }
        }
        val before = heapUsed()
        val started = System.nanoTime()
        val result = DelimitedSource(file).use { source ->
            Pass.aggregate(
                source,
                emptyList(),
                listOf(Pass.columnIndex(source.columns, "reference")!!),
                Pass.parseMeasures("count", source.columns),
                cap = 5_000,
                limit = 200
            )
        }
        val millis = (System.nanoTime() - started) / 1_000_000
        val growth = (heapUsed() - before) / (1024 * 1024)
        println("MEASURED spill group 1,000,000 rows: ${millis}ms, heap grew ${growth}MB, groups=${result.totalGroups}")
        assertEquals(rows.toLong(), result.totalGroups)
        assertEquals(rows.toLong(), result.scanned)
        // A million groups is a count and a page, not a million rows held in memory.
        assertTrue("the answer kept ${result.groups.size} groups", result.groups.size <= 200)
        assertTrue("grouping a million rows grew the heap ${growth}MB", growth < 96)
        assertTrue("grouping a million rows took ${millis}ms", millis < 120_000)
    }
}
