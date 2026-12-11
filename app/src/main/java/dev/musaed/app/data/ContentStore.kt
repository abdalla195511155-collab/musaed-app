package dev.musaed.app.data

import android.content.Context
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

/** What one [ContentStore.put] produced: the address of the bytes and how many there were. */
data class StoredBytes(val sha256: String, val sizeBytes: Long)

/** Thrown while copying when a caller asked for a limit and the file went past it. */
class FileTooLarge(val limit: Long) : Exception("larger than $limit bytes")

/**
 * The bytes themselves, addressed by their SHA-256.
 *
 * Two files with identical content are one file on disk: the second copy is thrown away and its
 * record points at the same blob. That is what makes "the same file twice" cheap instead of
 * doubling the storage, and it is the identity later stages (extraction, indexing) can share.
 *
 * The copy is streamed through a digest into a temporary file in the same folder and renamed into
 * place only once the whole stream has been read, so a failure halfway leaves no half file under
 * a hash that claims to describe it.
 */
class ContentStore(root: File) {

    constructor(context: Context) : this(File(context.applicationContext.filesDir, FOLDER_NAME))

    private val dir: File = root.apply { mkdirs() }

    fun put(open: InputStream, maxBytes: Long = 0L): StoredBytes = open.use { stream ->
        val temp = File(dir, "tmp-" + UUID.randomUUID())
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            temp.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    // Checked before anything is written, so a file over the limit leaves neither
                    // bytes on disk nor a half copy under a hash that claims to describe it.
                    if (maxBytes > 0L && total > maxBytes) throw FileTooLarge(maxBytes)
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                }
            }
            val sha = digest.digest().toHex()
            val target = File(dir, sha)
            if (target.exists()) {
                // The same bytes are already stored; the record still points at them.
                temp.delete()
            } else if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            StoredBytes(sha, total)
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }

    fun file(sha256: String): File = File(dir, sha256)

    fun has(sha256: String): Boolean = file(sha256).isFile

    /** How many distinct blobs are on disk; temporary copies are not counted. */
    fun blobCount(): Int = dir.listFiles()?.count { it.isFile && !it.name.startsWith("tmp-") } ?: 0

    /** Removes a blob nobody points at any more, so a rejected file leaves no junk behind. */
    fun discard(sha256: String) {
        file(sha256).delete()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private companion object {
        const val FOLDER_NAME = "store"
    }
}
