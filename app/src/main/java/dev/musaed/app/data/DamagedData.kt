package dev.musaed.app.data

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One store's file that could not be read, and the copy kept before the store started empty.
 *
 * [what] is the user's word for the data ("المحادثات"), [file] is the unreadable original, and
 * [kept] is where its bytes were copied so nothing is lost for good. A report with no [kept] copy
 * means the bytes could not even be copied, and the banner says so instead of pretending.
 */
data class DamageReport(
    val what: String,
    val file: File,
    val kept: File? = null
) {
    /** The file name to show: the copy when there is one, the original otherwise. */
    val name: String get() = (kept ?: file).name
}

object DamagedData {

    /**
     * Copies the unreadable file aside, under a name the store's own writer can never take, and
     * returns the copy. Nothing is deleted: the store starts empty, and the damaged bytes stay on
     * disk until the user decides what to do with them.
     */
    fun keep(file: File, now: Long = System.currentTimeMillis()): File? {
        if (!file.exists() || file.length() == 0L) return null
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
        val target = File(file.parentFile, file.name + ".damaged-" + stamp)
        return runCatching {
            if (target.exists()) target.delete()
            file.copyTo(target, overwrite = true)
            target
        }.getOrNull()
    }

    /**
     * The copies kept from damaged files. Read straight from the app's folder, so a recovery is
     * still findable after the banner that announced it has been closed.
     */
    fun copies(dir: File): List<File> =
        dir.listFiles()
            ?.filter { it.isFile && it.name.contains(".damaged-") }
            ?.sortedByDescending { it.name }
            ?: emptyList()

    /** The report for one store, with the copy already kept. */
    fun report(what: String, file: File): DamageReport =
        DamageReport(what = what, file = file, kept = keep(file))
}
