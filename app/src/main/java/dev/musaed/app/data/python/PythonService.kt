package dev.musaed.app.data.python

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.util.Log
import java.io.File
import java.util.concurrent.Executors

/**
 * CPython in a process of its own, under the app's own user id.
 *
 * Chaquopy runs the interpreter inside the process that calls it. That is why a script which
 * crashed the interpreter in native code took the app down with it, and why a script stuck inside
 * a C call held the app's own interpreter for good: the outer bound could only report it, never
 * end it. Here the interpreter lives in `:python`, and the app talks to it through a binder. A
 * crash is then a dead binder and a hang is a process the app kills by pid, and the next call
 * starts a fresh one.
 *
 * This is process separation and nothing more. Both processes share the same uid, so it is not a
 * sandbox: the script can still read what the app can read. What it buys is containment - a
 * runaway or a segfault costs one script, not the app.
 */
class PythonService : Service() {

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "musaed-python-service") }
    private val runtime by lazy { PythonRuntime(applicationContext) }
    private val handler = Handler(Looper.getMainLooper()) { message ->
        onMessage(message)
        true
    }
    private val messenger = Messenger(handler)

    override fun onCreate() {
        super.onCreate()
        // The app kills this process by pid when a script will not stop, so the pid has to be
        // somewhere it can read: the same uid means the same files directory.
        runCatching { File(filesDir, PID_FILE).writeText(Process.myPid().toString()) }
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    // The app starts this service so the interpreter stays warm between calls; a started service
    // is not destroyed when the last client unbinds, and it comes back if the system ends it.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        // The pid file is left behind on purpose: it is a record of the process that last ran the
        // interpreter, and a pid that is no longer that process is rejected by the identity check
        // before anything is killed. Deleting it here made it vanish between two calls, which is
        // how a device run ended up with a script that ran and no pid to vouch for it.
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun onMessage(message: Message) {
        when (message.what) {
            MSG_RUN -> {
                val replyTo = message.replyTo ?: return
                val request = message.data.toRequest()
                worker.execute {
                    val outcome = runCatching { runtime.run(request) }.getOrElse { failure ->
                        CodeOutcome(
                            failure = "Python failed to run this script: " +
                                (failure.message ?: failure.javaClass.simpleName)
                        )
                    }
                    // The app may have given up on this run and killed the process, in which case
                    // there is nobody left to answer and the send fails: that is expected.
                    runCatching {
                        replyTo.send(
                            Message.obtain(null, MSG_DONE).apply {
                                data = outcome.toBundle()
                            }
                        )
                    }.onFailure { Log.i(TAG, "the app is no longer waiting for this run") }
                }
            }

            MSG_STOP -> {
                // Asked to stop from outside: the run in flight cannot be interrupted from here
                // either, so this process ends and the app starts another when it needs one.
                Process.killProcess(Process.myPid())
            }
        }
    }

    companion object {
        private const val TAG = "MusaedPython"

        /** The app reads this to end a process that will not end itself. */
        const val PID_FILE = "python-process.pid"

        const val MSG_RUN = 1
        const val MSG_DONE = 2
        const val MSG_STOP = 3
    }
}

private const val KEY_CODE = "code"
private const val KEY_WORK_DIR = "workDir"
private const val KEY_TIMEOUT_MS = "timeoutMs"
private const val KEY_MAX_OUTPUT = "maxOutputChars"
private const val KEY_NETWORK = "allowNetwork"

private const val KEY_STDOUT = "stdout"
private const val KEY_STDERR = "stderr"
private const val KEY_ERROR = "error"
private const val KEY_CAUSE = "cause"
private const val KEY_DURATION = "durationMs"
private const val KEY_TIMED_OUT = "timedOut"
private const val KEY_DROPPED = "dropped"
private const val KEY_FAILURE = "failure"

/** One script, as it crosses the process boundary. */
internal fun CodeRequest.toBundle(): Bundle = Bundle().apply {
    putString(KEY_CODE, code)
    putString(KEY_WORK_DIR, workDir)
    putLong(KEY_TIMEOUT_MS, timeoutMs)
    putInt(KEY_MAX_OUTPUT, maxOutputChars)
    putBoolean(KEY_NETWORK, allowNetwork)
}

internal fun Bundle.toRequest(): CodeRequest = CodeRequest(
    code = getString(KEY_CODE).orEmpty(),
    workDir = getString(KEY_WORK_DIR).orEmpty(),
    timeoutMs = getLong(KEY_TIMEOUT_MS, PythonTool.DEFAULT_TIMEOUT_MS),
    maxOutputChars = getInt(KEY_MAX_OUTPUT, PythonTool.MAX_OUTPUT_CHARS),
    allowNetwork = getBoolean(KEY_NETWORK, false)
)

/** What came back, as it crosses the process boundary. */
internal fun CodeOutcome.toBundle(): Bundle = Bundle().apply {
    putString(KEY_STDOUT, stdout)
    putString(KEY_STDERR, stderr)
    putString(KEY_ERROR, error)
    putString(KEY_CAUSE, cause)
    putLong(KEY_DURATION, durationMs)
    putBoolean(KEY_TIMED_OUT, timedOut)
    putInt(KEY_DROPPED, dropped)
    putString(KEY_FAILURE, failure)
}

internal fun Bundle.toOutcome(): CodeOutcome = CodeOutcome(
    stdout = getString(KEY_STDOUT).orEmpty(),
    stderr = getString(KEY_STDERR).orEmpty(),
    error = getString(KEY_ERROR).orEmpty(),
    cause = getString(KEY_CAUSE).orEmpty(),
    durationMs = getLong(KEY_DURATION, 0L),
    timedOut = getBoolean(KEY_TIMED_OUT, false),
    dropped = getInt(KEY_DROPPED, 0),
    failure = getString(KEY_FAILURE).orEmpty()
)
