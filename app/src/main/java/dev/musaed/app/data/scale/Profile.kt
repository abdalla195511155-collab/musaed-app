package dev.musaed.app.data.scale

import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

/** What one column is, measured rather than guessed: type, blanks, distinct values, range. */
data class ColumnFacts(
    val name: String,
    val type: ColumnType,
    val blanks: Long,
    val distinct: Int,
    val distinctExact: Boolean,
    val min: String = "",
    val max: String = "",
    /** The actual values, in frequency order, for a column with few enough of them to list. */
    val values: List<Pair<String, Long>> = emptyList()
) {
    val distinctLabel: String
        get() = if (distinctExact) distinct.toString() else "more than ${Limits.DISTINCT_EXACT}"
}

/**
 * The description of a file: what it weighs, how it is shaped, and what is in each column.
 *
 * This is what the model sees instead of the file. It is a few hundred tokens whatever the file
 * weighs, and every number in it was counted by reading the file once, in a stream. The five-row
 * sample is the only row content in it, and it is labelled as a sample so nobody mistakes it for
 * the data.
 */
data class FileProfile(
    val name: String,
    val kind: String,
    val bytes: Long,
    val rows: Long,
    val counted: Boolean,
    val columns: List<ColumnFacts>,
    val sample: List<Row>,
    val detail: Map<String, String>,
    val ragged: Long,
    val millis: Long
) {

    /** The profile as the model reads it. Never longer than [Limits.PROFILE_CHARS]. */
    fun text(): String {
        val out = StringBuilder(2_048)
        out.append("file: ").append(name)
        out.append(" · ").append(grouped(bytes)).append(" bytes")
        out.append(" · ").append(kind)
        detail.forEach { (key, value) -> out.append(" · ").append(key).append(' ').append(value) }
        out.append('\n')
        out.append("rows: ").append(if (counted) grouped(rows) else "at least " + grouped(rows))
        if (!counted) out.append(" (counting stopped at the ${Limits.WALL_MS / 1000} s cap; the file is larger)")
        out.append(" · columns: ").append(columns.size)
        if (ragged > 0) out.append(" · ").append(grouped(ragged)).append(" rows had a different cell count")
        out.append(" · profiled in ").append(millis).append(" ms\n")

        val width = columns.maxOfOrNull { it.name.length }?.coerceIn(4, 24) ?: 4
        out.append('\n')
        out.append(pad("#", 3)).append("  ").append(pad("column", width)).append("  ")
            .append(pad("type", 7)).append("  ").append(pad("blank", 6)).append("  ")
            .append(pad("distinct", 12)).append("  ").append("range / values\n")
        columns.forEachIndexed { index, column ->
            out.append(pad((index + 1).toString(), 3)).append("  ")
                .append(pad(cut(column.name, width), width)).append("  ")
                .append(pad(column.type.name.lowercase(Locale.ROOT), 7)).append("  ")
                .append(pad(column.blanks.toString(), 6)).append("  ")
                .append(pad(column.distinctLabel, 12)).append("  ")
                .append(describe(column)).append('\n')
        }

        val sampleRows = if (out.length > Limits.PROFILE_CHARS * 3 / 4) sample.take(2) else sample
        if (sampleRows.isNotEmpty()) {
            out.append("\nsample (first ").append(sampleRows.size).append(" rows, cells cut at ")
                .append(Limits.CELL_CHARS).append("):\n")
            sampleRows.forEach { row ->
                out.append("  ").append(row.number).append(" | ")
                out.append(row.cells.joinToString(" | ") { cut(it, Limits.CELL_CHARS) })
                out.append('\n')
            }
        }
        out.append("\nThis is a description, not the data. Read rows with read_rows, filter and count ")
        out.append("with query_rows, group with aggregate_rows, and write with write_query.\n")

        if (out.length <= Limits.PROFILE_CHARS) return out.toString()
        // A profile over budget loses its sample first, then its value lists, and says so.
        val trimmed = StringBuilder()
        trimmed.append("file: ").append(name).append(" · ").append(grouped(bytes)).append(" bytes · ")
            .append(kind).append('\n')
        trimmed.append("rows: ").append(if (counted) grouped(rows) else "at least " + grouped(rows))
            .append(" · columns: ").append(columns.size).append('\n')
        columns.forEachIndexed { index, column ->
            trimmed.append(index + 1).append(' ').append(cut(column.name, 20)).append(' ')
                .append(column.type.name.lowercase(Locale.ROOT)).append(' ')
                .append(column.distinctLabel).append(" distinct\n")
        }
        trimmed.append("(the full profile did not fit in ${Limits.PROFILE_CHARS} characters; ")
        trimmed.append("read_rows shows the rows)\n")
        return trimmed.toString()
    }

    private fun describe(column: ColumnFacts): String = when {
        column.values.isNotEmpty() -> column.values.take(6)
            .joinToString(", ") { (value, count) -> "${cut(value, 24)} (${grouped(count)})" }

        column.type == ColumnType.DATE && column.min.isNotEmpty() -> "${column.min}..${column.max}"
        column.type == ColumnType.INT || column.type == ColumnType.DECIMAL ->
            if (column.min.isEmpty()) "all blank" else "${column.min}..${column.max}"

        else -> if (column.min.isEmpty()) "" else "e.g. ${cut(column.min, 40)}"
    }

    companion object {

        /** Reads the file once, in a stream, and keeps counts: never a row beyond the sample. */
        fun of(source: RowSource, name: String, bytes: Long, startedAt: Long = System.currentTimeMillis()): FileProfile {
            val columns = source.columns
            val width = columns.size
            val blanks = LongArray(width)
            val distinct = Array(width) { LinkedHashMap<String, Long>() }
            val capped = BooleanArray(width)
            val anyValue = BooleanArray(width)
            val anyText = BooleanArray(width)
            val anyDate = BooleanArray(width)
            val anyDecimal = BooleanArray(width)
            val minNumber = arrayOfNulls<BigDecimal>(width)
            val maxNumber = arrayOfNulls<BigDecimal>(width)
            var minDate = arrayOfNulls<LocalDate>(width)
            var maxDate = arrayOfNulls<LocalDate>(width)
            val examples = arrayOfNulls<String>(width)
            val sample = ArrayList<Row>(Limits.SAMPLE_ROWS)
            var rows = 0L
            var ragged = 0L
            var counted = true

            for (row in source.rows()) {
                rows++
                if (sample.size < Limits.SAMPLE_ROWS) sample.add(row)
                if (row.cells.size != width) ragged++
                for (index in 0 until width) {
                    val value = row.cell(index).trim()
                    if (value.isEmpty()) {
                        blanks[index]++
                        continue
                    }
                    anyValue[index] = true
                    if (!capped[index]) {
                        val table = distinct[index]
                        table[value] = (table[value] ?: 0L) + 1L
                        if (table.size > Limits.DISTINCT_EXACT) {
                            capped[index] = true
                            table.clear()
                        }
                    }
                    val asNumber = Values.number(value)
                    if (asNumber != null) {
                        if (Values.looksFractional(value)) anyDecimal[index] = true
                        val low = minNumber[index]
                        if (low == null || asNumber < low) minNumber[index] = asNumber
                        val high = maxNumber[index]
                        if (high == null || asNumber > high) maxNumber[index] = asNumber
                    } else {
                        val asDate = Values.date(value)
                        if (asDate != null) {
                            anyDate[index] = true
                            val low = minDate[index]
                            if (low == null || asDate < low) minDate[index] = asDate
                            val high = maxDate[index]
                            if (high == null || asDate > high) maxDate[index] = asDate
                        } else {
                            anyText[index] = true
                        }
                    }
                    if (examples[index] == null) examples[index] = value
                }
                if (rows % 50_000L == 0L && System.currentTimeMillis() - startedAt > Limits.WALL_MS) {
                    counted = false
                    break
                }
            }

            val facts = ArrayList<ColumnFacts>(width)
            for (index in 0 until width) {
                val type = when {
                    !anyValue[index] -> ColumnType.EMPTY
                    anyText[index] -> ColumnType.TEXT
                    anyDate[index] -> ColumnType.DATE
                    anyDecimal[index] -> ColumnType.DECIMAL
                    else -> ColumnType.INT
                }
                val table = distinct[index]
                val exact = !capped[index]
                val values = if (exact && table.size in 1..24) {
                    table.entries.sortedByDescending { it.value }.map { it.key to it.value }
                } else {
                    emptyList()
                }
                val min = when (type) {
                    ColumnType.INT, ColumnType.DECIMAL -> minNumber[index]?.let { Values.plain(it) }.orEmpty()
                    ColumnType.DATE -> minDate[index]?.toString().orEmpty()
                    else -> examples[index].orEmpty()
                }
                val max = when (type) {
                    ColumnType.INT, ColumnType.DECIMAL -> maxNumber[index]?.let { Values.plain(it) }.orEmpty()
                    ColumnType.DATE -> maxDate[index]?.toString().orEmpty()
                    else -> ""
                }
                facts.add(
                    ColumnFacts(
                        name = columns[index].ifBlank { "column ${index + 1}" },
                        type = type,
                        blanks = blanks[index],
                        distinct = if (exact) table.size else Limits.DISTINCT_EXACT,
                        distinctExact = exact,
                        min = min,
                        max = max,
                        values = values
                    )
                )
            }

            return FileProfile(
                name = name,
                kind = source.kind,
                bytes = bytes,
                rows = rows,
                counted = counted,
                columns = facts,
                sample = sample,
                detail = source.detail,
                ragged = ragged,
                millis = System.currentTimeMillis() - startedAt
            )
        }

        /** Profiles a file straight from disk. */
        fun ofFile(file: File, name: String = file.name, sheet: String? = null): FileProfile =
            Sources.open(file, name, sheet).use { source -> of(source, name, file.length()) }

        private fun grouped(value: Long): String = String.format(Locale.ROOT, "%,d", value)
    }

    private fun grouped(value: Long): String = String.format(Locale.ROOT, "%,d", value)
}

/** A string cut to [limit] characters with a marker that says it was cut. */
internal fun cut(value: String, limit: Int): String {
    val clean = value.replace('\n', ' ').replace('\r', ' ').trim()
    return if (clean.length <= limit) clean else clean.take(limit - 1) + "…"
}

internal fun pad(value: String, width: Int): String =
    if (value.length >= width) value else value + " ".repeat(width - value.length)
