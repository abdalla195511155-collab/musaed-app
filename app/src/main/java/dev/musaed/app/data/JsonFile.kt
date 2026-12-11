package dev.musaed.app.data

import java.io.File

/**
 * What was on disk when a store asked for its file.
 *
 * The three answers have to be different, because they mean different things to the user: nothing
 * has ever been saved (a fresh install), the text came back, or there is something there and none
 * of it can be read. The old reader returned null for the first and the third alike, and every
 * store turned that null into an empty list, so a damaged index looked exactly like a fresh
 * install: the user's chats or projects appeared to have been deleted, with nothing on screen.
 */
sealed interface StoredText {
    data object Missing : StoredText

    data class Ok(val text: String) : StoredText

    /** The file and its backup both failed: the bytes are there, the text is not. */
    data class Damaged(val reason: String) : StoredText
}

/**
 * Small JSON stores on disk, written so a crash or a full disk cannot take the old copy with it.
 *
 * `File.writeText` truncates first: if the process dies mid-write the file is left half written,
 * and every reader here treats an unreadable file as "nothing saved yet", which silently wipes
 * the user's chats. Writing to a sibling temp file and renaming over the original makes the swap
 * atomic, and a `.bak` copy of the previous good version is kept for the one case rename cannot
 * cover: the file being unreadable already.
 */
object JsonFile {

    /**
     * Writes [text] over [file], and says whether the file now holds it.
     *
     * The answer matters: a write that did not land is a save the user thinks happened. Callers
     * that have somewhere to say so use the result; the ones that do not keep the old behaviour of
     * ignoring it.
     */
    fun writeAtomic(file: File, text: String): Boolean {
        val dir = file.parentFile ?: return false
        if (!dir.exists()) dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        val bak = File(dir, file.name + ".bak")
        return runCatching {
            tmp.writeText(text)
            if (file.exists() && file.length() > 0) {
                runCatching { file.copyTo(bak, overwrite = true) }
            }
            if (!tmp.renameTo(file)) {
                // Some filesystems refuse to rename over an existing file.
                file.writeText(text)
            }
            tmp.delete()
            file.isFile && file.length() == text.toByteArray().size.toLong()
        }.getOrDefault(false)
    }

    /**
     * The saved text, or why there is none: the main file first, then the backup.
     *
     * A blank file counts as nothing written, which is what the atomic writer leaves behind if the
     * process died before the rename.
     */
    fun load(file: File): StoredText {
        val backup = File(file.parentFile, file.name + ".bak")
        val mainExists = file.exists()
        val backupExists = backup.exists()
        if (!mainExists && !backupExists) return StoredText.Missing

        readText(file)?.let { return StoredText.Ok(it) }
        readText(backup)?.let { return StoredText.Ok(it) }

        // An empty file with no backup is a first write that never finished, not damage: there is
        // nothing in it to lose, and a banner about it would be a false alarm on a fresh install.
        val mainEmpty = !mainExists || file.length() == 0L
        val backupEmpty = !backupExists || backup.length() == 0L
        if (mainEmpty && backupEmpty) return StoredText.Missing

        return StoredText.Damaged(
            if (mainExists && backupExists) "the file and its backup could not be read"
            else if (mainExists) "the file could not be read"
            else "the backup could not be read"
        )
    }

    /** For a caller that has nothing to tell the user; a damaged file reads as nothing. */
    fun read(file: File): String? = when (val stored = load(file)) {
        is StoredText.Ok -> stored.text
        else -> null
    }

    private fun readText(file: File): String? =
        runCatching { file.readText() }.getOrNull()?.takeIf { it.isNotBlank() }
}
