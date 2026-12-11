package dev.musaed.app.data

import java.io.File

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

    fun writeAtomic(file: File, text: String) {
        val dir = file.parentFile ?: return
        if (!dir.exists()) dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        val bak = File(dir, file.name + ".bak")
        runCatching {
            tmp.writeText(text)
            if (file.exists() && file.length() > 0) {
                runCatching { file.copyTo(bak, overwrite = true) }
            }
            if (!tmp.renameTo(file)) {
                // Some filesystems refuse to rename over an existing file.
                file.writeText(text)
            }
            tmp.delete()
        }
    }

    /** The saved text, or null when nothing readable exists (main file, then the backup). */
    fun read(file: File): String? {
        if (file.exists()) {
            val text = runCatching { file.readText() }.getOrNull()
            if (!text.isNullOrBlank()) return text
        }
        val bak = File(file.parentFile, file.name + ".bak")
        if (bak.exists()) {
            val text = runCatching { bak.readText() }.getOrNull()
            if (!text.isNullOrBlank()) return text
        }
        return null
    }
}
