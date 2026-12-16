package dev.musaed.app.data.python

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** What one script needs to run, and what the app is willing to give it. */
data class CodeRequest(
    val code: String,
    /** The run folder: the script's working directory, with `inputs/` and `outputs/` inside it. */
    val workDir: String,
    val timeoutMs: Long,
    val maxOutputChars: Int,
    val allowNetwork: Boolean
)

/**
 * What came back from one script. `failure` is the app talking (Python did not start, a previous
 * run is still stuck); `error` is the script's own traceback, which the model is expected to read
 * and fix, exactly as a person would.
 */
data class CodeOutcome(
    val stdout: String = "",
    val stderr: String = "",
    val error: String = "",
    /**
     * The same failure in one line, naming what to change: the path that is missing, the files
     * that are actually mounted, the column that is not there. The traceback stays for the log;
     * this is what the model reads, because a model that reads six frames re-reads them next turn.
     */
    val cause: String = "",
    val durationMs: Long = 0,
    val timedOut: Boolean = false,
    val dropped: Int = 0,
    val failure: String = ""
) {
    val ok: Boolean get() = failure.isEmpty() && error.isEmpty()
}

/** Anything that can run a script, so a test can answer without a real interpreter. */
interface CodeRunner {
    fun run(request: CodeRequest): CodeOutcome
}

/**
 * The embedded CPython behind `run_python`.
 *
 * Chaquopy runs CPython in this process, so there is no server anywhere in this path: the script,
 * the documents and the output all stay on the phone. The interpreter is started once, lazily, on
 * the first call, because starting it costs a moment and most turns never run code.
 *
 * Two bounds, because one is not enough:
 *  - the script itself carries a deadline that its own trace hook enforces, which stops any pure
 *    Python loop;
 *  - this class holds an outer wall clock. A script stuck inside a C call (a huge pandas frame, a
 *    parser on a corrupt file) cannot be interrupted from outside, so when the outer bound is hit
 *    the run is reported as stopped and the interpreter is marked busy until it unwinds. Saying so
 *    is better than pretending the next call will work.
 */
class PythonRuntime(private val context: Context) : CodeRunner {

    private val startLock = Any()
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "musaed-python").apply { isDaemon = true }
    }

    @Volatile private var started = false
    @Volatile private var startFailure = ""
    @Volatile private var busy = false

    override fun run(request: CodeRequest): CodeOutcome {
        start()?.let { reason -> return CodeOutcome(failure = reason) }
        synchronized(executor) {
            if (busy) {
                return CodeOutcome(
                    failure = "The previous Python run has not finished yet, so this one was not started. " +
                        "Wait for it, or restart the app if it never returns."
                )
            }
            busy = true
        }
        val task = executor.submit(Callable { execute(request) })
        var abandoned = false
        return try {
            task.get(request.timeoutMs + GRACE_MS, TimeUnit.MILLISECONDS)
        } catch (timeout: TimeoutException) {
            task.cancel(true)
            abandoned = true
            // A thread inside a C call does not take an interrupt, so the interpreter can still be
            // running after its deadline. Keep it marked busy until that thread really unwinds: the
            // single-thread executor runs the marker below only once the runaway has returned, so a
            // second call is refused in words instead of starting on top of a live interpreter and
            // hanging on the same interpreter with no deadline of its own. The class comment
            // promised exactly this and the finally block used to undo it.
            runCatching { executor.execute { busy = false } }
            CodeOutcome(
                timedOut = true,
                failure = "Stopped after ${request.timeoutMs / 1000} seconds: the script did not reach a " +
                    "point where it could be interrupted. Nothing it wrote is kept."
            )
        } catch (failure: Exception) {
            CodeOutcome(failure = "Python failed to run this script: ${failure.message ?: failure.javaClass.simpleName}")
        } finally {
            if (!abandoned) busy = false
        }
    }

    /** Starts CPython once, and remembers why it could not start so the model hears the truth. */
    private fun start(): String? {
        if (started) return null
        synchronized(startLock) {
            if (started) return null
            if (startFailure.isNotEmpty()) return startFailure
            return try {
                if (!Python.isStarted()) Python.start(AndroidPlatform(context.applicationContext))
                started = true
                null
            } catch (failure: Throwable) {
                startFailure = "The Python runtime did not start on this device: " +
                    (failure.message ?: failure.javaClass.simpleName)
                startFailure
            }
        }
    }

    private fun execute(request: CodeRequest): CodeOutcome = try {
        val module = Python.getInstance().getModule("musaed_sandbox")
        val raw = module.callAttr(
            "run",
            request.code,
            request.workDir,
            request.timeoutMs,
            request.maxOutputChars,
            request.allowNetwork
        ).toString()
        parse(raw)
    } catch (failure: Throwable) {
        CodeOutcome(failure = "Python failed to run this script: ${failure.message ?: failure.javaClass.simpleName}")
    }

    private fun parse(raw: String): CodeOutcome {
        val root = runCatching { Json.parseToJsonElement(raw) as JsonObject }.getOrNull()
            ?: return CodeOutcome(failure = "The Python sandbox answered something unreadable.")
        fun text(key: String): String = root[key]?.jsonPrimitive?.contentOrNull.orEmpty()
        return CodeOutcome(
            stdout = text("stdout"),
            stderr = text("stderr"),
            error = text("error"),
            cause = text("cause"),
            durationMs = root["duration_ms"]?.jsonPrimitive?.intOrNull?.toLong() ?: 0L,
            timedOut = root["timed_out"]?.jsonPrimitive?.booleanOrNull ?: false,
            dropped = root["dropped"]?.jsonPrimitive?.intOrNull ?: 0
        )
    }

    private companion object {
        /** How long past the script's own deadline before the app gives up on the interpreter. */
        const val GRACE_MS = 10_000L
    }
}
