package dev.musaed.app.data

import dev.musaed.app.data.scale.ScaleTools
import kotlinx.serialization.json.contentOrNull
import java.util.UUID

/**
 * How one step of a turn is doing.
 *
 * Five states, because three were not enough to tell the truth. [EMPTY] is a step that ran and
 * found nothing - not a failure, and not work that happened. [DECLINED] is a call the person said
 * no to, which is neither. [UNREPORTED] is a step the turn ended on: the tool was called and never
 * came back, so the app does not know what it did, and saying DONE or FAILED would both be
 * inventions. The row draws it as neither.
 */
enum class StepStatus { PENDING, RUNNING, DONE, EMPTY, FAILED, DECLINED, UNREPORTED }

/** Who put a step on the list: the model's own plan, or a tool the turn actually ran. */
enum class StepSource { PLAN, TOOL }

/** One named step of a turn. The chat shows these while the turn is still going. */
data class TurnStep(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val detail: String = "",
    /**
     * What the row shows when it is opened: short labels built from the step itself - what it did,
     * how long it took and the counts the answer states - never the answer's own text. The whole
     * answer stays in the transcript.
     */
    val facts: List<String> = emptyList(),
    /**
     * True when every fact above came from structured tool metadata. A count read out of the
     * answer's own words is not verified against the inputs, and the panel says so.
     */
    val factsVerified: Boolean = true,
    val status: StepStatus = StepStatus.PENDING,
    val source: StepSource = StepSource.TOOL,
    val startedAt: Long = 0L,
    val endedAt: Long = 0L,
    /** The call this row belongs to, when it is a tool row: the panel keys its open state on it. */
    val callId: String = "",
    /** Why a call was refused, when the person said no to it. Empty otherwise. */
    val declined: String = "",
    /**
     * What kind of nothing the tool came back with, when it came back with nothing. Kept on the
     * step and stored with the message, so a conversation reopened tomorrow draws the same reason
     * the panel drew while the turn ran.
     */
    val failure: McpFailureKind? = null
)

/**
 * The step list of one turn: the tasks the model named for itself, then one row per tool the turn
 * actually ran, and a summary line once the turn settles.
 *
 * The point of the list is that a run of several minutes shows what it is doing while it does it,
 * instead of a spinner that looks the same whether the work is going well or is stuck. It is built
 * from what really happened, so it cannot claim a step that never ran: a tool row is opened when
 * the call starts and closed with the first line of the result it came back with.
 */
data class TurnProgress(
    val steps: List<TurnStep> = emptyList(),
    val running: Boolean = false,
    val startedAt: Long = 0L,
    val endedAt: Long = 0L,
    val summary: String = "",
    /** How many times the model was asked, and how many tools the turn ran. */
    val rounds: Int = 0,
    val toolCalls: Int = 0,
    /** Why the turn stopped before the work was finished, when it did. Empty otherwise. */
    val stoppedBy: String = ""
) {
    val isEmpty: Boolean get() = steps.isEmpty() && summary.isEmpty()
    val plan: List<TurnStep> get() = steps.filter { it.source == StepSource.PLAN }
    val tools: List<TurnStep> get() = steps.filter { it.source == StepSource.TOOL }
    val runningStep: TurnStep? get() = steps.lastOrNull { it.status == StepStatus.RUNNING }
    val failed: Int get() = steps.count { it.status == StepStatus.FAILED }

    /** Steps that ran and found nothing. Not failures, and not work that happened. */
    val empty: Int get() = steps.count { it.status == StepStatus.EMPTY }

    /** Steps the turn ended on without an answer: the tool never came back. */
    val unreported: Int get() = steps.count { it.status == StepStatus.UNREPORTED }

    /** How long the turn has been going, or took when it is over. */
    fun elapsedMs(now: Long): Long {
        if (startedAt == 0L) return 0L
        val end = if (endedAt > 0L) endedAt else now
        return (end - startedAt).coerceAtLeast(0L)
    }
}

/**
 * The rules of the list, kept out of the repository so they can be tested without a provider.
 *
 * Nothing here decides what the turn does; it only records what the turn did, in the order it did
 * it, with the label the user reads.
 */
object TurnSteps {

    /** The most of a tool's answer the panel shows. The whole answer is in the transcript. */
    const val DETAIL_CHARS = 140

    /** How many labels an opened row shows. */
    const val OPENED_LINES = 4

    /** How long one of those lines may be. */
    const val OPENED_LINE_CHARS = 120

    /** Opens a row for a tool call that is about to run. */
    fun begin(steps: List<TurnStep>, title: String, now: Long): Pair<List<TurnStep>, TurnStep> {
        val step = TurnStep(
            title = title,
            status = StepStatus.RUNNING,
            source = StepSource.TOOL,
            startedAt = now
        )
        return (steps + step) to step
    }

    /**
     * Closes the row with the first line of what the tool answered, so the list says what happened.
     *
     * [failure] is the tool's own reason, and it decides the state a bare [ok] cannot: a call that
     * matched no row is not an error - the model is told the count, not a failure - and it is not
     * work either, so the row says EMPTY rather than drawing a tick over nothing.
     */
    fun finish(
        steps: List<TurnStep>,
        id: String,
        ok: Boolean,
        resultText: String,
        now: Long,
        failure: McpFailureKind? = null
    ): List<TurnStep> =
        steps.map { step ->
            if (step.id != id) step
            else step.copy(
                status = when {
                    // The kind comes before the flag, and that order is the whole rule. A tool
                    // that names its nothing - no row matched, no group, no pair - has not
                    // failed, whatever it says about erroring: isError is what the model is told
                    // so it changes the filter, and this is what the row is drawn from. Testing
                    // !ok first made the EMPTY branch unreachable for every call that also sets
                    // isError, which is exactly the write that matched nothing.
                    failure == McpFailureKind.EMPTY -> StepStatus.EMPTY
                    !ok -> StepStatus.FAILED
                    else -> StepStatus.DONE
                },
                failure = failure,
                detail = line(resultText),
                facts = factsOf(resultText, ok, endedAt = now, startedAt = step.startedAt),
                // Everything available today is read out of the answer's text, so it is unverified
                // against the files. The duration and the failure state are the only facts the app
                // measured itself, which is why this stays false until a tool hands over counts.
                factsVerified = false,
                endedAt = now
            )
        }

    /**
     * The model published its own task list. It replaces the previous plan and leaves the tool rows
     * where they are, because those are the record of what actually ran.
     */
    fun applyPlan(steps: List<TurnStep>, plan: List<TurnStep>, now: Long): List<TurnStep> {
        val kept = steps.filter { it.source != StepSource.PLAN }
        val placed = plan.mapIndexed { index, item ->
            item.copy(
                id = "plan-$index",
                source = StepSource.PLAN,
                startedAt = if (item.status == StepStatus.RUNNING) now else 0L,
                endedAt = if (item.status == StepStatus.DONE || item.status == StepStatus.FAILED) now else 0L
            )
        }
        return placed + kept
    }

    /**
     * The labels an opened row shows.
     *
     * Built from what the step was and what its answer said in numbers: a duration, a page count,
     * a row count, matched-of, exceptions. Nothing of the answer's own wording is copied in, so a
     * two-hundred-thousand-character result cannot spill into the panel, and a number that is not
     * there is not invented.
     */
    fun factsOf(
        resultText: String,
        ok: Boolean,
        endedAt: Long = 0L,
        startedAt: Long = 0L,
        /** Counts a tool reported as data, when it has any. Those are the verified ones. */
        structured: List<String> = emptyList()
    ): List<String> {
        val facts = mutableListOf<String>()
        if (structured.isNotEmpty()) return (structured + (if (!ok) listOf("فشلت") else emptyList())).take(OPENED_LINES)
        if (!ok) facts += "فشلت"
        if (endedAt > startedAt && startedAt > 0L) {
            val seconds = (endedAt - startedAt) / 1000.0
            facts += "استغرقت " + (if (seconds < 10) String.format(java.util.Locale.US, "%.1f", seconds) else seconds.toInt().toString()) + " ث"
        }
        Regex("""(\d+)\s+pages?""").find(resultText)?.let { facts += "قرأت ${it.groupValues[1]} صفحة" }
        Regex("""(\d+)\s+rows?""").find(resultText)?.let { facts += "${it.groupValues[1]} سطر" }
        Regex("""matched\s+(\d+)\s+of\s+(\d+)""", RegexOption.IGNORE_CASE).find(resultText)?.let {
            facts += "طابقت ${it.groupValues[1]} من ${it.groupValues[2]}"
        }
        Regex("""(\d+)\s+exceptions?""", RegexOption.IGNORE_CASE).find(resultText)?.let {
            facts += "${it.groupValues[1]} استثناء"
        }
        return facts.take(OPENED_LINES)
    }

    /**
     * The turn is over. A step that was still running when it ended did not report: the tool never
     * came back, nothing measured it, and there is no end time to show.
     *
     * This used to rewrite every one of those to DONE, which is how a turn that died mid-call drew
     * a finished row for work that never finished - the app telling a lie about its own outcome.
     * The state it gets now is its own: not done, not failed, and it stays that way once stored.
     */
    fun abandon(steps: List<TurnStep>): List<TurnStep> = steps.map { step ->
        if (step.status == StepStatus.RUNNING) {
            step.copy(status = StepStatus.UNREPORTED, endedAt = 0L)
        } else {
            step
        }
    }

    /** One line, no newlines, short enough for the panel. */
    fun line(text: String): String {
        val first = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: ""
        return if (first.length <= DETAIL_CHARS) first else first.take(DETAIL_CHARS - 1) + "…"
    }

    /** The line the panel settles to when the turn ends: what ran, how long, and what went wrong. */
    fun summary(progress: TurnProgress, now: Long): String {
        val parts = mutableListOf<String>()
        val steps = progress.steps.size
        if (steps > 0) parts += if (steps == 1) "خطوة واحدة" else "$steps خطوات"
        val elapsed = clock(progress.elapsedMs(now))
        if (elapsed.isNotEmpty()) parts += elapsed
        if (progress.failed > 0) parts += "${progress.failed} فشل"
        if (progress.empty > 0) parts += "${progress.empty} بلا نتائج"
        if (progress.unreported > 0) parts += "${progress.unreported} بلا رد"
        if (progress.stoppedBy.isNotBlank()) parts += progress.stoppedBy
        return parts.joinToString(" · ")
    }

    /**
     * How long a step took: `2.0 ث`, or `1:12` once it passes a minute. Empty when the app never
     * saw it start or finish, because a number it did not measure is not shown.
     */
    fun duration(startedAt: Long, endedAt: Long): String {
        if (startedAt <= 0L || endedAt <= startedAt) return ""
        val ms = endedAt - startedAt
        return if (ms >= 60_000L) clock(ms) else String.format(java.util.Locale.US, "%.1f ث", ms / 1000.0)
    }

    /**
     * The only two strings a step's row may draw: the sentence, and the value beside it.
     *
     * This is the rule, kept in one place so no screen can forget it. A row says what the step is
     * doing in words the app wrote, and how long it took. Never the tool's identifier, never the
     * arguments it was called with, never a line of what it answered: a tool's answer starts with
     * its own wire name often enough - `reconcile_files: statement "sep.pdf" against ledger
     * "gl.xlsx", window ±3 day(s)` is one - that drawing any of it is how the plumbing ends up in
     * the conversation. The step still keeps that line in `detail`, for the transcript and for
     * nothing on screen.
     */
    fun rowLines(step: TurnStep): Pair<String, String> = step.title to valueOf(step)

    /**
     * What a step's card shows at its far side: the time the app measured for it, and nothing else.
     *
     * Deliberately not the tool's name, its arguments or the first line of what it answered: a
     * panel that prints those has put the plumbing in front of the person. The one exception is a
     * step that failed without ever running, which has no time to show and says so.
     */
    fun valueOf(step: TurnStep): String {
        val measured = duration(step.startedAt, step.endedAt)
        return when (step.status) {
            StepStatus.EMPTY -> "لا نتائج"
            StepStatus.UNREPORTED ->
                if (step.source == StepSource.PLAN) "لم تتأكد" else "بلا رد"
            else -> when {
                measured.isNotEmpty() -> measured
                step.status == StepStatus.FAILED -> "فشلت"
                else -> ""
            }
        }
    }

    /**
     * The same steps, flat, for the transcript.
     *
     * The panel's one line has to survive the turn, and the progress flow does not: the next turn
     * replaces it. So the steps are written onto the answer itself, and this is the shape they
     * take there. Status and source travel as their names, because a transcript is read back by a
     * later version of the app and an unknown name must decode rather than throw.
     */
    fun settle(steps: List<TurnStep>): List<SettledStep> = steps.map { step ->
        SettledStep(
            title = step.title,
            detail = step.detail,
            facts = step.facts,
            factsVerified = step.factsVerified,
            status = step.status.name,
            source = step.source.name,
            startedAt = step.startedAt,
            endedAt = step.endedAt,
            callId = step.callId,
            declined = step.declined
        )
    }

    /** How long a whole group of steps took, from the first one to start to the last one to end. */
    fun spanOf(steps: List<TurnStep>): String {
        val started = steps.filter { it.startedAt > 0L }.minOfOrNull { it.startedAt } ?: return ""
        val ended = steps.filter { it.endedAt > 0L }.maxOfOrNull { it.endedAt } ?: return ""
        return duration(started, ended)
    }

    /** `1:12`, or `0:07`. Empty when there is nothing to say. */
    fun clock(ms: Long): String {
        if (ms <= 0L) return ""
        val total = ms / 1000
        val minutes = total / 60
        val seconds = total % 60
        return "$minutes:" + seconds.toString().padStart(2, '0')
    }

    /**
     * What a tool call is called in the panel. The app's own tools say what they do, because those
     * are the steps of a real reconciliation; anything else names the tool and its server, which is
     * all that is known about it.
     */
    fun label(qualifiedName: String, argumentsJson: String): String {
        val cut = qualifiedName.indexOf("__")
        val server = if (cut > 0) qualifiedName.substring(0, cut) else ""
        val tool = if (cut > 0) qualifiedName.substring(cut + 2) else qualifiedName
        // The app's own file tools are the steps of a finance turn, and their wire names are what
        // the panel used to print: "تشغيل profile_file على musaed" on the one row that failed is
        // how the owner met this list. They say what they did instead, with the file they were on.
        val own = server.isBlank() || server == SkillFiles.SERVER
        return when {
            own && tool == ScaleTools.PROFILE -> "تحليل الملف" + suffix(fileIn(argumentsJson))
            own && tool == ScaleTools.READ_ROWS -> "قراءة صفوف من الملف" + suffix(fileIn(argumentsJson))
            own && tool == ScaleTools.QUERY_ROWS -> "تصفية صفوف الملف" + suffix(fileIn(argumentsJson))
            own && tool == ScaleTools.AGGREGATE -> "تجميع صفوف الملف" + suffix(fileIn(argumentsJson))
            own && tool == ScaleTools.JOIN -> "مطابقة ملفين" + suffix(pairIn(argumentsJson, "left", "right"))
            own && tool == ScaleTools.WRITE_QUERY -> "كتابة ملف" + suffix(nameIn(argumentsJson))
            own && tool == ScaleTools.WRITE_ROWS -> "كتابة ملف بالصفوف" + suffix(nameIn(argumentsJson))
            own && tool == ScaleTools.PDF_PAGES -> "قراءة صفحات PDF" + suffix(fileIn(argumentsJson))
            tool == PlanSteps.TOOL -> "ترتيب خطوات الدور"
            tool == ArtifactWriter.TOOL -> "كتابة الملف" + suffix(nameIn(argumentsJson))
            tool == SkillFiles.TOOL -> "قراءة ملف المهارة" + suffix(pathIn(argumentsJson))
            tool == "reconcile_files" -> "مطابقة الكشف مع دفتر الأستاذ" + suffix(pairIn(argumentsJson))
            tool == dev.musaed.app.data.python.PythonTool.TOOL -> "تشغيل كود بايثون" + suffix(codeLines(argumentsJson))
            server.isBlank() -> tool
            else -> "تشغيل $tool على $server"
        }
    }

    /**
     * The one sentence an approval card shows before a person says yes. A tool the app knows says
     * what it will do and on which files. Any other tool says that it will work on the files in the
     * card, because its wire name and its server are support details, not something to decide on.
     */
    fun approval(server: String, tool: String, argumentsJson: String): String {
        val qualified = if (server.isBlank()) tool else server + "__" + tool
        val spoken = label(qualified, argumentsJson)
        val fallback = if (server.isBlank()) tool else "تشغيل $tool على $server"
        if (spoken != fallback) return spoken
        val path = pathIn(argumentsJson)
        return if (path.isBlank()) "أداة هتشتغل على الملفات اللي تحت"
        else "أداة هتشتغل على $path"
    }

    /** True for the one call that is the plan itself, which is not a step of the work. */
    fun isPlanCall(qualifiedName: String): Boolean = qualifiedName.endsWith("__" + PlanSteps.TOOL) ||
        qualifiedName == PlanSteps.TOOL

    private fun suffix(value: String): String = if (value.isBlank()) "" else " · $value"

    /** How much code a run_python call carries, in lines, so the panel says the size of the step. */
    private fun codeLines(argumentsJson: String): String {
        val code = argument(argumentsJson, "code")
        if (code.isBlank()) return ""
        val lines = code.count { it == '\n' } + 1
        return "$lines سطر"
    }

    /** The `path` argument, which is what a skill file is called by. */
    private fun pathIn(argumentsJson: String): String = argument(argumentsJson, "path")

    /** The `name` argument, if the call carries one. */
    private fun nameIn(argumentsJson: String): String = argument(argumentsJson, "name")

    /** The `file` argument: the name the model asked the file tools to work on. */
    private fun fileIn(argumentsJson: String): String = argument(argumentsJson, "file")

    /** The two file names a reconciliation call carries, in the order the model sent them. */
    private fun pairIn(argumentsJson: String): String =
        pairIn(argumentsJson, "bank_file", "ledger_file")

    /** Two file names a call carries under the given keys. */
    private fun pairIn(argumentsJson: String, left: String, right: String): String {
        val first = argument(argumentsJson, left)
        val second = argument(argumentsJson, right)
        return listOf(first, second).filter { it.isNotBlank() }.joinToString(" + ")
    }

    private fun argument(argumentsJson: String, key: String): String = runCatching {
        val element = kotlinx.serialization.json.Json.parseToJsonElement(argumentsJson)
        val value = (element as? kotlinx.serialization.json.JsonObject)?.get(key)
        (value as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty()
    }.getOrDefault("")
}
