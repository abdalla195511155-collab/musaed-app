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
 * The binding is kept between calls on purpose. A bound service is destroyed when its last client
 * unbinds, so unbinding after every script would tear the interpreter down and start CPython again
 * for the next one. It is dropped when the process behind it dies, and the next call binds again.
 */
class PythonProcessRunner(private val context: Context) : CodeRunner {

    private val lock = Any()
    private var messenger: Messenger? = null
    private var connection: ServiceConnection? = null

    /** The runs waiting on the interpreter, so a dying process can end them all at once. */
    private val waiting = java.util.concurrent.CopyOnWriteArrayList<Wait>()

    /**
     * Which binding is current. A connection's callbacks are ignored once a newer binding exists:
     * the process that was killed keeps reporting itself dead for a moment after the next one is
     * up, and an unguarded callback ends the new run with the old process's death.
     */
    private var generation = 0

    private class Wait(val generation: Int) {
        val answered = CountDownLatch(1)
        @Volatile var outcome: CodeOutcome? = null
        @Volatile var died = false
    }

    override fun run(request: CodeRequest): CodeOutcome {
        val to = boundMessenger() ?: return CodeOutcome(
            failure = "The Python process did not start on this device, so the script was not run."
        )
        val wait = Wait(generation)
        val replyHandler = Handler(Looper.getMainLooper()) { message ->
            if (message.what == PythonService.MSG_DONE) {
                wait.outcome = message.data.toOutcome()
                wait.answered.countDown()
            }
            true
        }
        waiting.add(wait)
        val sent = runCatching {
            to.send(
                Message.obtain(null, PythonService.MSG_RUN).apply {
                    data = request.toBundle()
                    replyTo = Messenger(replyHandler)
                }
            )
        }
        if (sent.isFailure) {
            waiting.remove(wait)
            // The process died between the bind and the send: drop the binding so the next call
            // starts a new one, and say what happened.
            dropBinding()
            return CodeOutcome(
                failure = "The Python process stopped before the script was sent. " +
                    "The next call starts a new one."
            )
        }
        val finished = wait.answered.await(request.timeoutMs + GRACE_MS, TimeUnit.MILLISECONDS)
        waiting.remove(wait)
        if (!finished) {
            // The script is still inside the interpreter, and an interpreter inside a C call
            // cannot be interrupted from outside. The process is what ends it.
            killProcess()
            return CodeOutcome(
                timedOut = true,
                failure = "Stopped after ${request.timeoutMs / 1000} seconds: the script did not " +
                    "reach a point where it could be interrupted. Nothing it wrote is kept, and " +
                    "the next call starts a new Python process."
            )
        }
        return wait.outcome ?: CodeOutcome(
            failure = if (wait.died) {
                "The Python process stopped while the script was running, so nothing it wrote is " +
                    "kept. The next call starts a new one."
            } else {
                "The Python process stopped without answering, so nothing it wrote is kept."
            }
        )
    }

    /** The interpreter's messenger, binding first if this is the first call or the last one died. */
    private fun boundMessenger(): Messenger? = synchronized(lock) {
        messenger?.let { return it }
        val connected = CountDownLatch(1)
        val mine = generation + 1
        generation = mine
        val fresh = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (mine != generation) return
                messenger = service?.let { Messenger(it) }
                connected.countDown()
            }

            // The process behind the binder died. For a script that crashed the interpreter this
            // is the whole signal: there is no reply coming, and the next call binds again.
            override fun onServiceDisconnected(name: ComponentName?) {
                if (mine != generation) return
                messenger = null
                connection = null
                connected.countDown()
                waiting.forEach {
                    if (it.generation == mine) {
                        it.died = true
                        it.answered.countDown()
                    }
                }
            }
        }
        val bound = runCatching {
            context.applicationContext.bindService(
                Intent(context.applicationContext, PythonService::class.java),
                fresh,
                Context.BIND_AUTO_CREATE
            )
        }.getOrDefault(false)
        if (!bound) return null
        connection = fresh
        if (!connected.await(CONNECT_MS, TimeUnit.MILLISECONDS)) return messenger
        return messenger
    }

    private fun dropBinding() {
        synchronized(lock) {
            // Bumping the generation first makes this connection's late callbacks - and the death
            // of the process just ended - somebody else's news, not the next run's.
            generation += 1
            val open = connection
            connection = null
            messenger = null
            if (open != null) runCatching { context.applicationContext.unbindService(open) }
        }
    }

    /** Ends the interpreter's process, by the pid [pythonPidFrom] vouches for. */
    private fun killProcess() {
        val pid = pythonPidFrom(context.applicationContext)
        if (pid == null) {
            // Nothing to end, but the binding still points at a process that will not answer.
            dropBinding()
            return
        }
        runCatching { Process.killProcess(pid) }
        dropBinding()
    }

    private companion object {
        /** How long a bind may take: the first one starts a process from cold. */
        const val CONNECT_MS = 20_000L

        /** How long past the script's own deadline before its process is ended. */
        const val GRACE_MS = 10_000L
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
