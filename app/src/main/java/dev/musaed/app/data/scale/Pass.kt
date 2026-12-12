package dev.musaed.app.data.scale

import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.Locale
import java.util.PriorityQueue

/** The comparisons a filter can make. */
enum class Op { EQ, NE, GT, GTE, LT, LTE, CONTAINS, STARTS, ENDS, BLANK, NOT_BLANK }

/** One test on one column. */
data class Condition(val column: Int, val name: String, val op: Op, val value: String)

/** `order_by`: a column and a direction. */
data class SortKey(val column: Int, val ascending: Boolean)

/**
 * The passes over the data: filter, count, page, sort, group, join, write.
 *
 * Every one of them streams. A filter reads the file and keeps a counter; a sort keeps the rows it
 * was asked to return, not the rows it looked at; a group keeps one accumulator per group and
 * refuses past its cap instead of quietly dropping the tail; a join keeps the smaller side. None of
 * them hands rows back to the model in bulk, which is the rule this whole package exists for.
 */
object Pass {

    /** What a filter saw: rows read, rows that matched. */
    data class Counts(val scanned: Long, val matched: Long)

    /** A page of rows plus the count it came from, so a caller can say "20 of 6,000". */
    data class Page(val rows: List<Row>, val matched: Long, val scanned: Long)

    data class Measure(val function: String, val column: Int, val name: String)

    data class Group(val key: List<String>, val values: List<String>)

    /**
     * [groups] is at most the caller's limit, the largest groups first; [totalGroups] is the exact
     * number of groups there were. A million groups is a real answer to "group by reference" and
     * holding all of them would defeat the point of spilling, so the pass keeps the top of the
     * list and the count of the rest.
     */
    data class Aggregation(val groups: List<Group>, val totalGroups: Long, val scanned: Long, val measures: List<Measure>)

    data class JoinResult(
        val leftRows: Long,
        val rightRows: Long,
        val matchedLeft: Long,
        val unmatchedLeft: Long,
        val sample: List<Pair<List<String>, List<String>>>,
        val rightOnly: Long
    )

    data class Written(val rows: Long, val bytes: Long, val file: File)

    // -----------------------------------------------------------------------------------------
    // Filters
    // -----------------------------------------------------------------------------------------

    /**
     * `where` as a model writes it: `amount < 0 and date >= 2026-03-01 and description contains ATM`.
     * Conditions are joined by `and` (or a comma); there is no `or`, because a list of alternatives
     * is better expressed as two calls than as a syntax nobody reads twice.
     */
    fun parseWhere(text: String?, columns: List<String>): List<Condition> {
        if (text.isNullOrBlank()) return emptyList()
        val parts = text.split(Regex("""\s+and\s+|;""", RegexOption.IGNORE_CASE))
        val conditions = ArrayList<Condition>(parts.size)
        for (raw in parts) {
            val part = raw.trim().trim(',').trim()
            if (part.isEmpty()) continue
            val condition = parseCondition(part, columns)
                ?: throw Refused(
                    "Refused, and nothing was cut: the filter \"$part\" is not something this tool " +
                        "understands. The columns are: " + columns.joinToString(", ") +
                        ". Write conditions like `amount < 0`, `date >= 2026-03-01`, " +
                        "`description contains ATM`, `account = 1001`, joined with `and`."
                )
            conditions.add(condition)
        }
        return conditions
    }

    private fun parseCondition(text: String, columns: List<String>): Condition? {
        val operators = listOf(
            " is not blank" to Op.NOT_BLANK,
            " is blank" to Op.BLANK,
            " starts with " to Op.STARTS,
            " ends with " to Op.ENDS,
            " contains " to Op.CONTAINS,
            ">=" to Op.GTE,
            "<=" to Op.LTE,
            "!=" to Op.NE,
            "<>" to Op.NE,
            "==" to Op.EQ,
            "=" to Op.EQ,
            ">" to Op.GT,
            "<" to Op.LT
        )
        for ((token, op) in operators) {
            val index = text.lowercase(Locale.ROOT).indexOf(token)
            if (index <= 0) continue
            val name = text.substring(0, index).trim().trim('`', '"', '\'')
            val value = text.substring(index + token.length).trim().trim('`', '"', '\'')
            val column = columnIndex(columns, name) ?: continue
            return Condition(column, columns[column], op, value)
        }
        // A bare column name is a test for "has a value".
        val column = columnIndex(columns, text.trim())
        if (column != null) return Condition(column, columns[column], Op.NOT_BLANK, "")
        return null
    }

    /** A column by name, case-insensitively, or by its 1-based position. */
    fun columnIndex(columns: List<String>, name: String): Int? {
        columns.indexOfFirst { it.equals(name, ignoreCase = true) }.let { if (it >= 0) return it }
        val number = name.trim().toIntOrNull()
        if (number != null && number in 1..columns.size) return number - 1
        columns.indexOfFirst { it.contains(name, ignoreCase = true) && name.length >= 3 }
            .let { if (it >= 0) return it }
        return null
    }

    fun matches(row: Row, conditions: List<Condition>): Boolean {
        for (condition in conditions) {
            if (!matches(row.cell(condition.column), condition)) return false
        }
        return true
    }

    private fun matches(cell: String, condition: Condition): Boolean {
        val left = cell.trim()
        return when (condition.op) {
            Op.BLANK -> left.isEmpty()
            Op.NOT_BLANK -> left.isNotEmpty()
            Op.CONTAINS -> left.contains(condition.value, ignoreCase = true)
            Op.STARTS -> left.startsWith(condition.value, ignoreCase = true)
            Op.ENDS -> left.endsWith(condition.value, ignoreCase = true)
            else -> {
                if (left.isEmpty()) return false
                val comparison = compare(left, condition.value)
                when (condition.op) {
                    Op.EQ -> comparison == 0
                    Op.NE -> comparison != 0
                    Op.GT -> comparison > 0
                    Op.GTE -> comparison >= 0
                    Op.LT -> comparison < 0
                    Op.LTE -> comparison <= 0
                    else -> false
                }
            }
        }
    }

    /**
     * Numbers compare as numbers, dates as dates, everything else as text. `1001` and `1001.0` are
     * the same account; `2026-03-01` and `01/03/2026` are the same day.
     */
    fun compare(left: String, right: String): Int {
        val leftNumber = Values.number(left)
        val rightNumber = Values.number(right)
        if (leftNumber != null && rightNumber != null) return leftNumber.compareTo(rightNumber)
        val leftDate = Values.date(left)
        val rightDate = Values.date(right)
        if (leftDate != null && rightDate != null) return leftDate.compareTo(rightDate)
        return left.trim().compareTo(right.trim(), ignoreCase = true)
    }

    fun parseOrder(text: String?, columns: List<String>): List<SortKey> {
        if (text.isNullOrBlank()) return emptyList()
        val keys = ArrayList<SortKey>()
        for (raw in text.split(',')) {
            val part = raw.trim()
            if (part.isEmpty()) continue
            val descending = part.lowercase(Locale.ROOT).endsWith(" desc") ||
                part.lowercase(Locale.ROOT).endsWith(" descending")
            val name = part.replace(Regex("""(?i)\s+(asc|desc|ascending|descending)$"""), "").trim()
            val column = columnIndex(columns, name)
                ?: throw Refused(
                    "Refused, and nothing was cut: order_by names \"$name\", which is not a column. " +
                        "The columns are: " + columns.joinToString(", ") + "."
                )
            keys.add(SortKey(column, !descending))
        }
        return keys
    }

    // -----------------------------------------------------------------------------------------
    // Passes
    // -----------------------------------------------------------------------------------------

    fun count(source: RowSource, conditions: List<Condition>): Counts {
        var scanned = 0L
        var matched = 0L
        for (row in source.rows()) {
            scanned++
            if (conditions.isEmpty() || matches(row, conditions)) matched++
        }
        return Counts(scanned, matched)
    }

    /** A page of rows: `offset` is 1-based and counts matching rows, not file rows. */
    fun page(
        source: RowSource,
        conditions: List<Condition>,
        order: List<SortKey>,
        offset: Int,
        limit: Int
    ): Page {
        val take = limit.coerceIn(1, Limits.PAGE_ROWS)
        val start = offset.coerceAtLeast(1)
        if (order.isEmpty()) {
            var scanned = 0L
            var matched = 0L
            val rows = ArrayList<Row>(take)
            for (row in source.rows()) {
                scanned++
                if (!matches(row, conditions)) continue
                matched++
                if (matched >= start && rows.size < take) rows.add(row)
            }
            return Page(rows, matched, scanned)
        }
        // Sorted: keep only the window that is going to be returned, so memory is the page size.
        val wanted = start + take - 1
        val kept = PriorityQueue<Row>(maxOf(wanted, 1)) { left, right -> compareRows(left, right, order) }
        var scanned = 0L
        var matched = 0L
        for (row in source.rows()) {
            scanned++
            if (!matches(row, conditions)) continue
            matched++
            if (kept.size < wanted) {
                kept.add(row)
            } else if (wanted > 0 && compareRows(row, kept.peek(), order) < 0) {
                kept.poll()
                kept.add(row)
            }
        }
        val sorted = kept.toMutableList().sortedWith { left, right -> compareRows(left, right, order) }
        val window = sorted.drop(start - 1).take(take)
        return Page(window, matched, scanned)
    }

    fun compareRows(left: Row, right: Row, order: List<SortKey>): Int {
        for (key in order) {
            val comparison = compare(left.cell(key.column), right.cell(key.column))
            if (comparison != 0) return if (key.ascending) comparison else -comparison
        }
        return 0
    }

    /** `sum amount, count, avg amount` into a measure list. */
    fun parseMeasures(text: String?, columns: List<String>): List<Measure> {
        if (text.isNullOrBlank()) return listOf(Measure("count", -1, "count"))
        val measures = ArrayList<Measure>()
        for (raw in text.split(',')) {
            val part = raw.trim()
            if (part.isEmpty()) continue
            val tokens = part.split(Regex("""\s+"""))
            val function = tokens.first().lowercase(Locale.ROOT)
            when (function) {
                "count" -> measures.add(Measure("count", -1, "count"))
                "sum", "avg", "average", "min", "max", "countdistinct" -> {
                    val name = part.substringAfter(' ').trim()
                    val column = columnIndex(columns, name)
                        ?: throw Refused(
                            "Refused, and nothing was cut: \"$part\" names no column. The columns " +
                                "are: " + columns.joinToString(", ") + "."
                        )
                    measures.add(Measure(function, column, columns[column]))
                }

                else -> throw Refused(
                    "Refused, and nothing was cut: \"$function\" is not a measure. Use count, sum, " +
                        "avg, min, max or countdistinct, then a column: `sum amount`."
                )
            }
        }
        return if (measures.isEmpty()) listOf(Measure("count", -1, "count")) else measures
    }

    /**
     * Groups and measures in one streaming pass, and spills to disk when there are too many groups.
     *
     * A first pass keeps one accumulator per group in memory. If that goes past [cap], the rows are
     * partitioned by the group key onto disk and each partition is grouped on its own: every row of
     * a key lands in one partition, so the per-partition totals are the totals, with no merging and
     * nothing dropped. Grouping by a reference column, which accountants do, is therefore a slow
     * answer rather than a refusal.
     */
    fun aggregate(
        source: RowSource,
        conditions: List<Condition>,
        groupColumns: List<Int>,
        measures: List<Measure>,
        cap: Int = Limits.GROUP_ROWS,
        limit: Int = Limits.GROUP_ROWS
    ): Aggregation = aggregateOnce(source, conditions, groupColumns, measures, cap, buckets = 1, limit = limit)
        ?: run {
            for (buckets in listOf(32, 64)) {
                aggregateOnce(source, conditions, groupColumns, measures, cap, buckets, limit)?.let { return it }
            }
            // Sixty-four partitions is the most that can be open at once; past that a single
            // partition is allowed four times the cap rather than a refusal, because the answer
            // itself is that large.
            aggregateOnce(source, conditions, groupColumns, measures, cap * 4, 64, limit)?.let { return it }
            throw Refused(
                "Refused, and nothing was cut: this grouping has more than ${cap * 4} groups in one " +
                    "of 64 partitions even after spilling to disk, which means one key holds more " +
                    "distinct values than the phone can hold. Group by a coarser column."
            )
        }

    /**
     * One grouping attempt. [buckets] is 1 for the in-memory attempt, or the partition count for a
     * spilled one; null means the attempt hit the group cap and the caller should partition.
     *
     * A spilled attempt keeps one map per bucket, not one map for the whole file: the cap is what a
     * single partition may hold, so the memory it bounds is the memory actually used.
     */
    private fun aggregateOnce(
        source: RowSource,
        conditions: List<Condition>,
        groupColumns: List<Int>,
        measures: List<Measure>,
        cap: Int,
        buckets: Int,
        limit: Int
    ): Aggregation? {
        var scanned = 0L
        var total = 0L
        // The top of the answer, by the first measure. Everything past it is counted, not kept.
        val kept = PriorityQueue<Pair<Group, BigDecimal>>(maxOf(limit, 1)) { left, right ->
            left.second.compareTo(right.second)
        }

        fun accumulate(
            groups: LinkedHashMap<String, Array<Accumulator>>,
            keys: LinkedHashMap<String, List<String>>,
            cells: List<String>
        ) {
            val key = groupKey(cells, groupColumns)
            val existing = groups[key]
            if (existing == null) {
                if (groups.size >= cap) throw TooManyGroups()
                groups[key] = Array(measures.size) { Accumulator() }
                keys[key] = groupColumns.map { cells.getOrNull(it).orEmpty().trim() }
            }
            val accumulators = groups.getValue(key)
            measures.forEachIndexed { index, measure ->
                accumulators[index].add(if (measure.column >= 0) cells.getOrNull(measure.column).orEmpty() else "")
            }
        }

        fun collect(groups: LinkedHashMap<String, Array<Accumulator>>, keys: LinkedHashMap<String, List<String>>) {
            groups.forEach { (key, accumulators) ->
                val values = measures.mapIndexed { index, measure -> accumulators[index].render(measure.function) }
                val group = Group(keys.getValue(key), values)
                val score = Values.number(values.firstOrNull() ?: "0") ?: BigDecimal.ZERO
                total++
                if (kept.size < maxOf(limit, 1)) {
                    kept.add(group to score)
                } else if (score > kept.peek().second) {
                    kept.poll()
                    kept.add(group to score)
                }
            }
            groups.clear()
            keys.clear()
        }

        try {
            if (buckets <= 1) {
                val groups = LinkedHashMap<String, Array<Accumulator>>()
                val keys = LinkedHashMap<String, List<String>>()
                for (row in source.rows()) {
                    scanned++
                    if (!matches(row, conditions)) continue
                    accumulate(groups, keys, row.cells)
                }
                collect(groups, keys)
            } else {
                RowSpill("musaed-groups").use { spill ->
                    for (row in source.rows()) {
                        scanned++
                        if (!matches(row, conditions)) continue
                        spill.write(bucketOf(groupKey(row.cells, groupColumns), buckets), row.cells)
                    }
                    spill.flush()
                    for (bucket in 0 until buckets) {
                        val groups = LinkedHashMap<String, Array<Accumulator>>()
                        val keys = LinkedHashMap<String, List<String>>()
                        for (cells in spill.read(bucket)) accumulate(groups, keys, cells)
                        collect(groups, keys)
                    }
                }
            }
        } catch (tooMany: TooManyGroups) {
            return null
        }

        val top = kept.toMutableList().sortedByDescending { it.second }.map { it.first }
        return Aggregation(top, total, scanned, measures)
    }

    private class TooManyGroups : Exception()

    private fun groupKey(cells: List<String>, groupColumns: List<Int>): String =
        groupColumns.joinToString("\u0001") { cells.getOrNull(it).orEmpty().trim() }

    /** One measure's running state. Holds a number, never a row. */
    private class Accumulator {
        private var count = 0L
        private var sum = BigDecimal.ZERO
        private var min: BigDecimal? = null
        private var max: BigDecimal? = null
        private var minDate: LocalDate? = null
        private var maxDate: LocalDate? = null
        private var distinct: HashSet<String>? = null

        fun add(raw: String) {
            count++
            val value = raw.trim()
            if (value.isEmpty()) return
            val number = Values.number(value)
            if (number != null) {
                sum = sum.add(number)
                if (min == null || number < min!!) min = number
                if (max == null || number > max!!) max = number
            }
            Values.date(value)?.let { date ->
                if (minDate == null || date < minDate!!) minDate = date
                if (maxDate == null || date > maxDate!!) maxDate = date
            }
            if (distinct == null) distinct = HashSet()
            distinct?.add(value)
        }

        fun render(function: String): String = when (function) {
            "count" -> count.toString()
            "sum" -> sum.setScale(2, RoundingMode.HALF_UP).toPlainString()
            "avg", "average" ->
                if (count == 0L) "" else sum.divide(BigDecimal(count), 2, RoundingMode.HALF_UP).toPlainString()

            "min" -> min?.let { Values.plain(it) } ?: minDate?.toString().orEmpty()
            "max" -> max?.let { Values.plain(it) } ?: maxDate?.toString().orEmpty()
            "countdistinct" -> (distinct?.size ?: 0).toString()
            else -> ""
        }
    }

    /**
     * Two files joined on a key, spilling to disk when the right side is bigger than the budget.
     *
     * The right side is the side held in memory, because a join has to know a key before it sees it
     * on the left. Past [memoryBudget] rows that stops working, so both sides are partitioned by the
     * same key hash and each partition is joined on its own: two million rows on a phone is then a
     * slower answer rather than a refusal, and the counts are still exact.
     */
    fun join(
        left: RowSource,
        right: RowSource,
        onLeft: Int,
        onRight: Int,
        keepUnmatchedLeft: Boolean,
        memoryBudget: Int = 200_000
    ): JoinResult {
        var rightRows = 0L
        for (row in right.rows()) rightRows++
        val buckets = ((rightRows + memoryBudget - 1) / memoryBudget).coerceIn(1, 64).toInt()

        if (buckets == 1) {
            val index = HashMap<String, MutableList<List<String>>>(1 shl 14)
            for (row in right.rows()) {
                index.getOrPut(key(row.cell(onRight))) { ArrayList(1) }.add(row.cells)
            }
            return sweep(left, index, onLeft, onRight, keepUnmatchedLeft, rightRows)
        }

        RowSpill("musaed-join-right").use { rightSpill ->
            for (row in right.rows()) {
                rightSpill.write(bucketOf(key(row.cell(onRight)), buckets), row.cells)
            }
            rightSpill.flush()
            RowSpill("musaed-join-left").use { leftSpill ->
                var leftRows = 0L
                for (row in left.rows()) {
                    leftRows++
                    leftSpill.write(bucketOf(key(row.cell(onLeft)), buckets), row.cells)
                }
                leftSpill.flush()

                var matched = 0L
                var unmatched = 0L
                var rightOnly = 0L
                val sample = ArrayList<Pair<List<String>, List<String>>>(Limits.JOIN_SAMPLE)
                for (bucket in 0 until buckets) {
                    val index = HashMap<String, MutableList<List<String>>>()
                    for (cells in rightSpill.read(bucket)) {
                        index.getOrPut(key(cells.getOrNull(onRight).orEmpty())) { ArrayList(1) }.add(cells)
                    }
                    val used = HashSet<String>()
                    for (cells in leftSpill.read(bucket)) {
                        val key = key(cells.getOrNull(onLeft).orEmpty())
                        val hits = index[key]
                        if (hits.isNullOrEmpty()) {
                            unmatched++
                            if (keepUnmatchedLeft && sample.size < Limits.JOIN_SAMPLE) {
                                sample.add(cells to emptyList())
                            }
                        } else {
                            matched++
                            used.add(key)
                            if (sample.size < Limits.JOIN_SAMPLE) sample.add(cells to hits.first())
                        }
                    }
                    rightOnly += index.keys.count { it !in used }
                }
                return JoinResult(leftRows, rightRows, matched, unmatched, sample, rightOnly)
            }
        }
    }

    /** One streaming pass over the left side against an index of the right side. */
    private fun sweep(
        left: RowSource,
        index: Map<String, List<List<String>>>,
        onLeft: Int,
        onRight: Int,
        keepUnmatchedLeft: Boolean,
        rightRows: Long
    ): JoinResult {
        var leftRows = 0L
        var matched = 0L
        var unmatched = 0L
        val sample = ArrayList<Pair<List<String>, List<String>>>(Limits.JOIN_SAMPLE)
        val used = HashSet<String>()
        for (row in left.rows()) {
            leftRows++
            val key = key(row.cell(onLeft))
            val hits = index[key]
            if (hits.isNullOrEmpty()) {
                unmatched++
                if (keepUnmatchedLeft && sample.size < Limits.JOIN_SAMPLE) sample.add(row.cells to emptyList())
            } else {
                matched++
                used.add(key)
                if (sample.size < Limits.JOIN_SAMPLE) sample.add(row.cells to hits.first())
            }
        }
        val rightOnly = index.keys.count { it !in used }.toLong()
        return JoinResult(leftRows, rightRows, matched, unmatched, sample, rightOnly)
    }

    private fun key(value: String): String = value.trim().lowercase(Locale.ROOT)

    /**
     * Filters and writes in one pass, so the rows never exist anywhere except one at a time between
     * the reader and the writer. The answer is the count and the file, never the rows.
     */
    fun write(
        source: RowSource,
        conditions: List<Condition>,
        order: List<SortKey>,
        out: File,
        sheetName: String,
        format: String,
        columnTypes: List<ColumnType>? = null,
        limit: Long = Limits.WRITE_ROWS
    ): Written {
        val columns = source.columns
        val types = columnTypes ?: columns.map { ColumnType.TEXT }
        val rowIterator: Iterator<List<String>>
        var written = 0L
        if (order.isEmpty()) {
            val sequence = sequence {
                var count = 0L
                for (row in source.rows()) {
                    if (!matches(row, conditions)) continue
                    count++
                    if (count > limit) {
                        throw Refused(
                            "Refused, and the file was left incomplete on purpose: this write would " +
                                "carry more than ${"%,d".format(Locale.ROOT, limit)} rows. " +
                                "Add a filter, or write the months as separate files."
                        )
                    }
                    yield(row.cells)
                }
                written = count
            }
            rowIterator = sequence.iterator()
        } else {
            val page = page(source, conditions, order, 1, Limits.PAGE_ROWS)
            val rows = page.rows.map { it.cells }
            written = rows.size.toLong()
            rowIterator = rows.iterator()
        }
        if (format == "csv") {
            val count = XlsxOut.writeCsv(out, columns, rowIterator)
            return Written(count, out.length(), out)
        }
        val count = XlsxOut.write(out, sheetName, columns, types, rowIterator)
        return Written(count, out.length(), out)
    }
}
