package dev.musaed.app.data.scale

/**
 * Every ceiling in the reading path, named, in one place, with the sentence that is said when one
 * is hit.
 *
 * The failure this exists to stop is the quiet one: a file that is too big is cut, the cut is not
 * mentioned, and a number goes missing from an answer that looks complete. So a limit here is
 * never applied by truncating. It is applied by refusing, and a refusal says three things: which
 * limit, how big the thing actually was, and what to do instead. [refusal] is the only way to build
 * that sentence, so no call site can invent a quieter one.
 */
object Limits {

    /** What one file may weigh on the phone before the copy is refused. Disk, not memory. */
    const val INTAKE_BYTES: Long = 200L * 1024 * 1024

    /** What one whole-file parse may hold in memory. Above this, a format is read as a stream. */
    const val PARSE_BYTES: Int = 25 * 1024 * 1024

    /** The profile answer's budget. A profile is a description, not the data. */
    const val PROFILE_CHARS: Int = 4_000

    /** How many rows a profile shows. */
    const val SAMPLE_ROWS: Int = 5

    /** How many rows one `read_rows` page may carry back to the model. */
    const val PAGE_ROWS: Int = 200

    /** How many characters of any tool result may enter the transcript. */
    const val RESULT_CHARS: Int = 20_000

    /** A cell longer than this is cut in a profile or a page, and the cut is stated. */
    const val CELL_CHARS: Int = 80

    /** Distinct values are counted exactly up to this many; past it the column is reported as many. */
    const val DISTINCT_EXACT: Int = 1_000

    /** How many groups `aggregate_rows` will return in one answer. */
    const val GROUP_ROWS: Int = 200

    /** How many matched pairs `join_rows` shows as evidence. */
    const val JOIN_SAMPLE: Int = 10

    /** The most rows one write pass will stream into a file. Two million rows is ~200 MB of CSV. */
    const val WRITE_ROWS: Long = 2_000_000L

    /** A pass that runs longer than this is stopped and says so, rather than holding the turn open. */
    const val WALL_MS: Long = 120_000L

    /** Rows kept in memory while a write streams. Anything above one page is not needed. */
    const val WRITE_BUFFER_ROWS: Int = 1_000

    /**
     * One refusal sentence. [limit] names the ceiling in the same words the code uses, [actual] is
     * the measured value, and [fix] is the thing to do instead.
     */
    fun refusal(limit: String, actual: String, fix: String): String =
        "Refused, and nothing was cut: $limit. The file is $actual. $fix"

    fun refusal(limit: String, fix: String): String =
        "Refused, and nothing was cut: $limit. $fix"
}

/** Thrown by a reader or a pass when a named limit is hit. Carries the sentence, never a cut. */
class Refused(val sentence: String) : Exception(sentence)
