package dev.musaed.app.data

import kotlinx.serialization.json.contentOrNull
import java.util.UUID

/** How one step of a turn is doing. */
enum class StepStatus { PENDING, RUNNING, DONE, FAILED }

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
    val endedAt: Long = 0L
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

    /** Closes the row with the first line of what the tool answered, so the list says what happened. */
    fun finish(steps: List<TurnStep>, id: String, ok: Boolean, resultText: String, now: Long): List<TurnStep> =
        steps.map { step ->
            if (step.id != id) step
            else step.copy(
                status = if (ok) StepStatus.DONE else StepStatus.FAILED,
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
        if (progress.stoppedBy.isNotBlank()) parts += progress.stoppedBy
        return parts.joinToString(" · ")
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
        return when {
            tool == PlanSteps.TOOL -> "ترتيب خطوات الدور"
            tool == ArtifactWriter.TOOL -> "كتابة الملف" + suffix(nameIn(argumentsJson))
            tool == SkillFiles.TOOL -> "قراءة ملف المهارة" + suffix(pathIn(argumentsJson))
            tool == SkillScripts.TOOL -> "تشغيل سكربت المهارة" + suffix(pathIn(argumentsJson))
            tool == "reconcile_files" -> "مطابقة الكشف مع دفتر الأستاذ" + suffix(pairIn(argumentsJson))
            tool == dev.musaed.app.data.python.PythonTool.TOOL -> "تشغيل كود بايثون" + suffix(codeLines(argumentsJson))
            server.isBlank() -> tool
            else -> "تشغيل $tool على $server"
        }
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

    /** The two file names a reconciliation call carries, in the order the model sent them. */
    private fun pairIn(argumentsJson: String): String {
        val bank = argument(argumentsJson, "bank_file")
        val ledger = argument(argumentsJson, "ledger_file")
        return listOf(bank, ledger).filter { it.isNotBlank() }.joinToString(" + ")
    }

    private fun argument(argumentsJson: String, key: String): String = runCatching {
        val element = kotlinx.serialization.json.Json.parseToJsonElement(argumentsJson)
        val value = (element as? kotlinx.serialization.json.JsonObject)?.get(key)
        (value as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty()
    }.getOrDefault("")
}
