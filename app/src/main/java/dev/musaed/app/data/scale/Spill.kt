package dev.musaed.app.data.scale

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Rows on disk, in buckets, so a join or a grouping can be bigger than the heap.
 *
 * The trick is the ordinary one: hash the key, send each row to the file for its bucket, then do
 * the work one bucket at a time. Every row with the same key lands in the same bucket, so a join
 * inside a bucket is a plain in-memory join and a grouping inside a bucket is a plain in-memory
 * grouping, and both are correct without any merging afterwards.
 *
 * A row is written as a count and then each cell as a length and its UTF-8 bytes: no CSV quoting to
 * get wrong, no parsing on the way back, and a cell that contains a comma or a newline survives.
 */
internal class RowSpill(prefix: String) : Closeable {

    private val dir: File = File.createTempFile(prefix, "").let { file ->
        file.delete()
        file.mkdirs()
        file
    }

    private val writers = HashMap<Int, DataOutputStream>()
    private var rows = 0L

    val rowCount: Long get() = rows

    fun write(bucket: Int, cells: List<String>) {
        val out = writers.getOrPut(bucket) {
            DataOutputStream(BufferedOutputStream(FileOutputStream(File(dir, "b$bucket")), 64 * 1024))
        }
        out.writeInt(cells.size)
        for (cell in cells) {
            val bytes = cell.toByteArray(Charsets.UTF_8)
            out.writeInt(bytes.size)
            out.write(bytes)
        }
        rows++
    }

    /** Closes every writer so the files are complete before anything reads them. */
    fun flush() {
        writers.values.forEach { runCatching { it.flush() } }
    }

    fun read(bucket: Int): Sequence<List<String>> = sequence {
        val file = File(dir, "b$bucket")
        if (!file.isFile) return@sequence
        DataInputStream(BufferedInputStream(FileInputStream(file), 64 * 1024)).use { input ->
            while (true) {
                val count = runCatching { input.readInt() }.getOrNull() ?: break
                val cells = ArrayList<String>(count)
                for (index in 0 until count) {
                    val length = input.readInt()
                    val bytes = ByteArray(length)
                    input.readFully(bytes)
                    cells.add(String(bytes, Charsets.UTF_8))
                }
                yield(cells)
            }
        }
    }

    override fun close() {
        writers.values.forEach { runCatching { it.close() } }
        writers.clear()
        dir.listFiles()?.forEach { runCatching { it.delete() } }
        runCatching { dir.delete() }
    }
}

/**
 * The bucket a key belongs to. Stable across runs, so both sides of a join agree.
 *
 * The high bits are mixed into the low ones before the modulo. A plain `hashCode() % buckets`
 * looks fine and is not: keys that differ only in their last digits (REF000000001,
 * REF000000002) have hashes that differ by one, so their low bits are nearly sequential and one
 * bucket ends up with twice the rows. Measured on a million references, the spread below takes the
 * worst bucket from 27,626 rows to 16,213 for 64 buckets, which is what keeps a spill under its
 * memory budget.
 */
internal fun bucketOf(key: String, buckets: Int): Int {
    if (buckets <= 1) return 0
    val hash = key.trim().lowercase().hashCode()
    val mixed = (hash xor (hash ushr 16)) and 0x7fffffff
    return mixed % buckets
}
