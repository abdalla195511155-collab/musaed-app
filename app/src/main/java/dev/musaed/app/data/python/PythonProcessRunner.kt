package dev.musaed.app.data.python

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The app's side of the Python process boundary: hand over one script, wait for the answer.
 *
 * The interpreter runs in `:python` (see [PythonService]). What this class adds is the part that
 * makes the boundary worth having:
 *
 *  - a script that will not stop is ended by killing that process, not by politely noting it, so
 *    the next call starts on a fresh interpreter instead of queueing behind a runaway one;
 *  - a script that crashes the interpreter in native code is a dead binder, which comes back as a
 *    sentence the model can read rather than as the app disappearing.
 *
 * Both are containment, not isolation: the processes share one uid, so a script can still read
 * what the app can read. Nothing here claims otherwise.
 *
 * The service is *started* once and bound per call. A bound service is destroyed when its last
 * client unbinds, so a binding held across calls would have torn the interpreter down between
 * scripts; a binding held across calls also kept a messenger pointing at a process that had died,
 * which is how one device run reported the next script as "the process stopped" before it ran.
 * Started, the interpreter stays warm; bound per call, nothing about a finished call survives it.
 */
class PythonProcessRunner(private val context: Context) : CodeRunner {

    private class Wait {
        val answered = CountDownLatch(1)
        @Volatile var outcome: CodeOutcome? = null
        @Volatile var died = false
    }

    private class Attempt(val outcome: CodeOutcome, val died: Boolean = false)

    override fun run(request: CodeRequest): CodeOutcome {
        val first = attempt(request)
        if (!first.died) return first.outcome
        // A process that died before it answered was already on its way out when this call bound
        // to it: the previous script's kill, or the crash of the script before. Asking once more,
        // after that process is really gone, is the difference between "the interpreter is dead"
        // and "the next call works" - and it is one retry, not a loop.
        return attempt(request).outcome
    }

    private fun attempt(request: CodeRequest): Attempt {
        val app = context.applicationContext
        val intent = Intent(app, PythonService::class.java)
        // Started, not only bound: the interpreter is started once and stays warm between calls.
        // Wrapped because a background start is refused on newer Android; the bind below still
        // works on its own, it just pays for the interpreter each time.
        runCatching { app.startService(intent) }

        val connected = CountDownLatch(1)
        val wait = Wait()
        var messenger: Messenger? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                messenger = service?.let { Messenger(it) }
                connected.countDown()
            }

            // The process behind the binder died. For a script that crashed the interpreter this
            // is the whole signal: there is no reply coming.
            override fun onServiceDisconnected(name: ComponentName?) {
                wait.died = true
                connected.countDown()
                wait.answered.countDown()
            }
        }

        val bound = runCatching {
            app.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (!bound) {
            return Attempt(
                CodeOutcome(
                    failure = "The Python process did not start on this device, so the script was not run."
                )
            )
        }

        try {
            if (!connected.await(CONNECT_MS, TimeUnit.MILLISECONDS)) {
                return Attempt(
                    CodeOutcome(
                        failure = "The Python process did not answer within ${CONNECT_MS / 1000} " +
                            "seconds, so the script was not run."
                    )
                )
            }
            val to = messenger ?: run {
                awaitGone()
                return Attempt(CodeOutcome(failure = if (wait.died) STOPPED else UNAVAILABLE), wait.died)
            }
            val sent = runCatching {
                to.send(
                    Message.obtain(null, PythonService.MSG_RUN).apply {
                        data = request.toBundle()
                        replyTo = Messenger(Handler(Looper.getMainLooper()) { message ->
                            if (message.what == PythonService.MSG_DONE) {
                                wait.outcome = message.data.toOutcome()
                                wait.answered.countDown()
                            }
                            true
                        })
                    }
                )
            }
            if (sent.isFailure) {
                awaitGone()
                return Attempt(
                    CodeOutcome(failure = "The Python process stopped before the script was sent. $RESTARTED"),
                    died = true
                )
            }
            if (!wait.answered.await(request.timeoutMs + GRACE_MS, TimeUnit.MILLISECONDS)) {
                // The script is still inside the interpreter, and an interpreter inside a C call
                // cannot be interrupted from outside. The process is what ends it.
                killProcess()
                awaitGone()
                return Attempt(
                    CodeOutcome(
                        timedOut = true,
                        failure = "Stopped after ${request.timeoutMs / 1000} seconds: the script did " +
                            "not reach a point where it could be interrupted. Nothing it wrote is " +
                            "kept, and the next call starts a new Python process."
                    )
                )
            }
            wait.outcome?.let { return Attempt(it) }
            awaitGone()
            return Attempt(CodeOutcome(failure = if (wait.died) STOPPED else UNAVAILABLE), wait.died)
        } finally {
            runCatching { app.unbindService(connection) }
        }
    }

    /**
     * Waits until the interpreter's process is really gone.
     *
     * A killed process keeps its pid for a moment, and a bind in that moment reaches the dying
     * process: the answer is a disconnect with nothing behind it. Waiting for the pid to disappear
     * is what makes the next call start on a new interpreter instead of inheriting the corpse.
     */
    private fun awaitGone() {
        val pid = pythonPidFrom(context.applicationContext)
        if (pid == null) {
            Thread.sleep(300)
            return
        }
        val deadline = System.currentTimeMillis() + GONE_MS
        while (System.currentTimeMillis() < deadline) {
            if (!File("/proc/$pid").exists()) return
            Thread.sleep(50)
        }
    }

    /** Ends the interpreter's process, by the pid [pythonPidFrom] vouches for. */
    private fun killProcess() {
        val pid = pythonPidFrom(context.applicationContext) ?: return
        runCatching { Process.killProcess(pid) }
    }

    private companion object {
        /** How long a bind may take: the first one starts a process from cold. */
        const val CONNECT_MS = 20_000L

        /** How long past the script's own deadline before its process is ended. */
        const val GRACE_MS = 10_000L

        /** How long to wait for a killed process to disappear before asking again. */
        const val GONE_MS = 5_000L

        const val STOPPED = "The Python process stopped while the script was running, so nothing " +
            "it wrote is kept. The next call starts a new one."

        const val UNAVAILABLE = "The Python process stopped without answering, so nothing it wrote " +
            "is kept. The next call starts a new one."

        const val RESTARTED = "The next call starts a new one."
    }
}

/**
 * The pid of the interpreter's process, or null when the pid file does not name it.
 *
 * The file is written by the process itself, but a pid is not an identity: they are reused, and
 * the app has a second process of its own (`:crash`), so a stale file could otherwise end the
 * wrong thing. [isInterpreterProcess] is what says whether this pid is the interpreter.
 */
internal fun pythonPidFrom(context: Context): Int? {
    val pid = runCatching {
        File(context.filesDir, PythonService.PID_FILE).readText().trim().toInt()
    }.getOrNull() ?: return null
    if (pid <= 0 || pid == Process.myPid()) return null
    return if (isInterpreterProcess(context, pid)) pid else null
}

/**
 * Whether this pid is the app's Python process.
 *
 * Two independent answers, because neither is reliable everywhere: the activity manager lists the
 * app's own processes with their names, and `/proc/<pid>/cmdline` names the process itself. The
 * command line is the fallback for the case where the activity manager will not list a process;
 * the activity manager is the fallback for the case where the command line cannot be read.
 */
internal fun isInterpreterProcess(context: Context, pid: Int): Boolean {
    if (pid <= 0) return false
    val named = runCatching {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        manager.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName
    }.getOrNull()
    if (named != null && named.endsWith(":python")) return true
    val cmdline = runCatching { File("/proc/$pid/cmdline").readText() }.getOrDefault("")
    return cmdline.contains(":python")
}
