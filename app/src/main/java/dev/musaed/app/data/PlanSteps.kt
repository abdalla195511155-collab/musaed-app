package dev.musaed.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * `plan_steps`: the turn's task list, owned by the model.
 *
 * A long run reads as work rather than as a hang only when the thing doing the work says what it is
 * doing. The app can name every tool it runs by itself, and it does; this tool is how the model adds
 * the part only it knows, which is the shape of the job: what it is going to do, which of those
 * tasks is running, and which are done. It publishes the whole list each time, so the list the user
 * sees is the model's current view rather than a log that only ever grows.
 *
 * It changes nothing outside the turn, so it is declared read-only and does not ask for approval.
 * The call is still audited like any other, because it is still a call.
 */
object PlanSteps {

    /** A tool of the app's own, sharing the built-in server name with [SkillFiles] and [ArtifactWriter]. */
    const val SERVER = "musaed"
    const val TOOL = "plan_steps"

    /** The most steps one list may hold: a list longer than this is not a plan, it is a dump. */
    const val MAX_STEPS = 24

    const val MAX_TITLE_CHARS = 120

    val declaration = McpTool(
        name = TOOL,
        description = "Publish the task list for this turn so the user can watch it progress. Call " +
            "it once before the first tool call with the whole job broken into steps, then call it " +
            "again after a step finishes with the same list and the updated statuses. Titles are " +
            "short and in the user's language (Arabic unless the user writes otherwise). This only " +
            "reports progress; it does not run anything.",
        inputSchema = """{"type":"object","properties":{"steps":{"type":"array",""" +
            """"description":"the whole list, in order, with the current status of each step",""" +
            """"items":{"type":"object","properties":{""" +
            """"title":{"type":"string","description":"what this step does, a few words"},""" +
            """"status":{"type":"string","enum":["pending","running","done","failed"]},""" +
            """"detail":{"type":"string","description":"one short line about the result, optional"}},""" +
            """"required":["title","status"]}}},"required":["steps"]}""",
        readOnly = true
    )

    /** One step as the model described it. */
    data class Item(val title: String, val status: StepStatus, val detail: String)

    /**
     * Reads the list the model sent, or null when the arguments are not a list of steps.
     *
     * A status the app does not know is read as `running` rather than dropped: the step was clearly
     * meant to be in the list, and pretending it is not there would hide work from the panel.
     */
    fun parse(argumentsJson: String): List<Item>? {
        val root = runCatching { Json.parseToJsonElement(argumentsJson) as? JsonObject }.getOrNull()
            ?: return null
        val array = root["steps"] as? JsonArray ?: return null
        val items = array.mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            val title = (row["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (title.isBlank()) return@mapNotNull null
            val status = statusOf((row["status"] as? JsonPrimitive)?.contentOrNull)
            val detail = (row["detail"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            Item(
                title = if (title.length <= MAX_TITLE_CHARS) title else title.take(MAX_TITLE_CHARS - 1) + "…",
                status = status,
                detail = detail
            )
        }
        if (items.isEmpty()) return null
        return items.take(MAX_STEPS)
    }

    /** The rows the panel shows for a parsed list. */
    fun toSteps(items: List<Item>): List<TurnStep> = items.map { item ->
        TurnStep(
            title = item.title,
            detail = item.detail,
            status = item.status,
            source = StepSource.PLAN
        )
    }

    /** What the model is told back: enough to confirm the list landed, nothing it has to parse. */
    fun report(items: List<Item>): String {
        val done = items.count { it.status == StepStatus.DONE }
        val running = items.firstOrNull { it.status == StepStatus.RUNNING }
        val head = "plan_steps: ${items.size} step(s), $done done"
        return if (running == null) head else "$head, running: ${running.title}"
    }

    private fun statusOf(value: String?): StepStatus = when (value?.trim()?.lowercase()) {
        "done", "complete", "completed" -> StepStatus.DONE
        "failed", "error" -> StepStatus.FAILED
        "pending", "todo", "not_started" -> StepStatus.PENDING
        else -> StepStatus.RUNNING
    }
}
