package dev.musaed.app.data

import java.io.File

/**
 * How long the things a person waits for actually take, on this phone.
 *
 * Every claim about speed in this app was an argument until now: the work was measured on a
 * development machine, and a phone is not that machine. This writes one line per mark - the app
 * starting, a screen opening, a request going out, the first token coming back, a tool starting and
 * finishing, a turn ending - so the next build carries its own numbers, and a change can be judged
 * by them instead of by how it felt.
 *
 * It never writes message content, keys or file names: a mark is a name and a duration.
 */
object Timings {

    private const val MAX_LINES = 400

    private var file: File? = null
    private var startedAt = 0L

    /** Called once, at the start of the process. */
    fun install(dir: File) {
        startedAt = System.currentTimeMillis()
        val target = File(dir, "timings.log")
        file = target
        // The log is a rolling window: an old run is not worth the disk it takes.
        runCatching {
            if (target.isFile && target.length() > 64 * 1024) {
                val keep = target.readLines().takeLast(MAX_LINES / 2)
                target.writeText(keep.joinToString("\n") + "\n")
            }
        }
        mark("app:start")
    }

    /** One mark: what happened, and how long after the process started. */
    fun mark(name: String, detail: String = "") {
        val at = System.currentTimeMillis()
        val since = if (startedAt == 0L) 0L else at - startedAt
        val line = buildString {
            append(at).append('\t').append(since).append('\t').append(name)
            if (detail.isNotBlank()) append('\t').append(detail)
        }
        android.util.Log.d("MusaedTiming", line)
        val target = file ?: return
        runCatching { target.appendText(line + "\n") }
    }

    /** The marks of this run, newest last, for the diagnostics report. */
    fun lines(): List<String> {
        val target = file ?: return emptyList()
        return runCatching { target.readLines().takeLast(MAX_LINES) }.getOrDefault(emptyList())
    }

    /** The same lines, in a shape a person reads: name, seconds since the app started. */
    fun report(): String = lines().joinToString("\n") { line ->
        val parts = line.split('\t')
        if (parts.size < 3) line else {
            val seconds = parts[1].toLongOrNull()?.div(1000.0) ?: 0.0
            "  ${parts[2]}${if (parts.size > 3) " · " + parts[3] else ""} · ${"%.2f".format(seconds)}s"
        }
    }
}
