package dev.musaed.app.data.extract

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * The bytes of a PDF, seen as characters.
 *
 * The reader below works on text because a PDF's structure is ASCII: object numbers, names and
 * operators are all one byte per character in Latin-1, so a byte index and a character index are
 * the same thing. What it must not do is *make* that text. The old path did
 * `String(bytes, ISO_8859_1)`, which is another copy of the file (one byte per character on a
 * modern JVM) on top of the byte array. Measured on a 38 MB statement: 38 MB for the array and
 * another 38 MB for the string, before a single page of text exists.
 *
 * So the file is exposed as a [CharSequence] over its bytes instead, with two implementations:
 * one over a byte array that the caller already holds, and one over a memory-mapped file, where the
 * bytes stay in the page cache and never enter the heap. The parser is unchanged in substance: it
 * indexes, searches and slices, and both implementations answer those questions the same way.
 */
internal interface PdfSource : CharSequence, Closeable {

    /** The bytes in a range, without going through a String. */
    fun bytesOf(from: Int, to: Int): ByteArray

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        String(charArrayOfRange(startIndex, endIndex))

    private fun charArrayOfRange(from: Int, to: Int): CharArray {
        val start = from.coerceIn(0, length)
        val end = to.coerceIn(start, length)
        val chars = CharArray(end - start)
        for (index in chars.indices) chars[index] = get(start + index)
        return chars
    }
}

/** A source over bytes the caller already has. No copy is made. */
internal class ByteArrayPdfSource(private val bytes: ByteArray) : PdfSource {

    override val length: Int get() = bytes.size

    override fun get(index: Int): Char = (bytes[index].toInt() and 0xFF).toChar()

    override fun bytesOf(from: Int, to: Int): ByteArray {
        val start = from.coerceIn(0, bytes.size)
        val end = to.coerceIn(start, bytes.size)
        return bytes.copyOfRange(start, end)
    }

    override fun close() = Unit
}

/**
 * A source over a file mapped into the address space.
 *
 * The heap cost is a [MappedByteBuffer] object, not the file: the operating system pages in what is
 * touched and can drop it again under pressure. This is what lets a page range of a 100 MB statement
 * be read on a phone without a 100 MB allocation, and it is why the mapped path is the one
 * [PdfExtractor.extractRange] uses when it is given a file.
 */
internal class MappedPdfSource(file: File) : PdfSource {

    private val handle = RandomAccessFile(file, "r")
    private val buffer: MappedByteBuffer = handle.channel.map(
        FileChannel.MapMode.READ_ONLY,
        0,
        handle.length().coerceAtMost(Int.MAX_VALUE.toLong())
    )

    override val length: Int get() = buffer.limit()

    override fun get(index: Int): Char = (buffer.get(index).toInt() and 0xFF).toChar()

    override fun bytesOf(from: Int, to: Int): ByteArray {
        val start = from.coerceIn(0, length)
        val end = to.coerceIn(start, length)
        val out = ByteArray(end - start)
        // A duplicate keeps the read position local to this call.
        val view = buffer.duplicate()
        view.position(start)
        view.get(out, 0, out.size)
        return out
    }

    override fun close() {
        runCatching { handle.close() }
    }
}
