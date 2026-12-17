package dev.musaed.app.data

/**
 * Notices the same failing call coming back, and says so before the round budget is gone.
 *
 * A measured turn wrote the same failing script twelve, seven and four times and spent 8m14s, 96%
 * of it model time, until the forty-round cap stopped it with «وقفت عند حد 40 جولة أدوات». The app
 * saw every one of those failures and said nothing: each was handed back as one more result and the
 * model tried again. This is the thing that says something.
 *
 * Only failures count. A successful call clears its own record, because a model that repeats a call
 * that works is doing the job, not looping.
 */
class RepeatGuard(private val warnAt: Int = 2, private val stopAt: Int = 3) {

    /** What to do after one finished call. */
    sealed interface Decision {
        /** Nothing to say: this call has not failed like this before. */
        object CarryOn : Decision

        /** The same call has failed [times] times: the result carries a note and the turn shows it. */
        data class Warn(val times: Int) : Decision

        /** The same call has failed [times] times: the tool work stops here, in words. */
        data class Stop(val times: Int) : Decision
    }

    private val failures = mutableMapOf<String, Int>()

    fun record(tool: String, argumentsJson: String, failed: Boolean): Decision {
        val key = fingerprint(tool, argumentsJson)
        if (!failed) {
            failures.remove(key)
            return Decision.CarryOn
        }
        val times = (failures[key] ?: 0) + 1
        failures[key] = times
        return when {
            times >= stopAt -> Decision.Stop(times)
            times >= warnAt -> Decision.Warn(times)
            else -> Decision.CarryOn
        }
    }

    companion object {
        /**
         * The same call means the same tool and the same arguments. Whitespace is collapsed,
         * because a script that differs by a newline is the same script.
         */
        fun fingerprint(tool: String, argumentsJson: String): String {
            // The arguments arrive as JSON, so a newline in a script is the two characters `\n`,
            // not whitespace: collapsing spaces alone would call `import pandas\nprint(x)` and
            // `import pandas print(x)` different calls. Both are the same script.
            val unescaped = argumentsJson
                .replace("\\r\\n", " ")
                .replace("\\n", " ")
                .replace("\\t", " ")
                .replace("\\r", " ")
            return tool + "\u0000" + unescaped.replace(Regex("\\s+"), " ").trim()
        }

        /**
         * What the model is told when it repeats a failing call. It names what to change, because
         * "the call failed again" is what the result already said and the model did not act on it.
         */
        const val NOTE = "[app] This exact call failed before in this turn. Change the thing that " +
            "failed before calling it again: the path (a file of this conversation is " +
            "musaed.path(\"<name>\")), the column or sheet name (print the header row first), or the " +
            "argument itself. Calling it again unchanged will fail the same way."
    }
}
