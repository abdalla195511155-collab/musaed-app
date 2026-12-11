package dev.musaed.app.data

/**
 * How much room the app's own files are taking, and what to say when it is a lot.
 *
 * Nothing here deletes anything. A file the assistant wrote or the user brought in is theirs to
 * keep, so the honest answer to a growing pile is not silent eviction: it is a number the user can
 * see, with the one action that actually frees the space - deleting a row they chose - right under
 * it. Eviction by age was considered and rejected: the oldest artifact is often the one a
 * reconciliation refers back to, and a tool that quietly removes the owner's output is the kind of
 * failure this app is being cleaned of, not given.
 */
object StoragePressure {

    /** Where the app starts saying something. Not a hard limit: nothing is blocked or deleted. */
    const val LIMIT_BYTES = 250L * 1024 * 1024

    data class Report(val usedBytes: Long, val limitBytes: Long) {
        val over: Boolean get() = usedBytes > limitBytes
        val usedMegabytes: Long get() = usedBytes / (1024 * 1024)
        val limitMegabytes: Long get() = limitBytes / (1024 * 1024)
    }

    /** Null while there is room to spare, so a quiet screen stays quiet. */
    fun of(outputsBytes: Long, filesBytes: Long, limit: Long = LIMIT_BYTES): Report? {
        val used = outputsBytes.coerceAtLeast(0) + filesBytes.coerceAtLeast(0)
        if (used <= limit) return null
        return Report(usedBytes = used, limitBytes = limit)
    }

    fun sentence(report: Report): String =
        "الملفات والمخرجات واخدين ${report.usedMegabytes} ميجا من أصل ${report.limitMegabytes}. " +
            "مفيش حاجة اتمسحت، وكل حاجة زي ما هي. امسح اللي مش محتاجه من القايمة تحت عشان " +
            "تفضى مساحة."
}
