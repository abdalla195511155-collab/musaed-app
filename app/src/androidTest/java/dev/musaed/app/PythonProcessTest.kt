package dev.musaed.app

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.musaed.app.data.python.CodeOutcome
import dev.musaed.app.data.python.CodeRequest
import dev.musaed.app.data.python.PythonProcessRunner
import dev.musaed.app.data.python.PythonService
import dev.musaed.app.data.python.isInterpreterProcess
import dev.musaed.app.data.python.pythonPidFrom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The Python process boundary, on a real device: what it contains and what it does not claim.
 *
 * Four things are asserted, and each is the reason the boundary exists:
 *
 *  - the script runs in a different process from the app, under the same uid (separation, not a
 *    sandbox: nothing here pretends the script cannot read what the app can read);
 *  - a script that ends its own interpreter is reported as a sentence, and the next call runs in a
 *    *different* process - not in one that survived;
 *  - a script that will not stop is ended by killing its process, and the next call runs in a
 *    different one;
 *  - the pid file is only trusted when the process it names is the interpreter. That last one is
 *    the check that keeps a reused pid from ending the wrong process, and it fails if the check is
 *    taken out: with the check gone the app's own pid comes back as the interpreter's.
 */
@RunWith(AndroidJUnit4::class)
class PythonProcessTest {

    private lateinit var app: Context
    private lateinit var runner: PythonProcessRunner
    private lateinit var root: File

    @Before
    fun setUp() {
        app = InstrumentationRegistry.getInstrumentation().targetContext
        runner = PythonProcessRunner(app)
        root = File(app.cacheDir, "python-process-test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    private fun request(code: String, timeoutMs: Long = 60_000): CodeRequest {
        val run = File(root, System.nanoTime().toString())
        File(run, "inputs").mkdirs()
        File(run, "outputs").mkdirs()
        return CodeRequest(
            code = code,
            workDir = run.absolutePath,
            timeoutMs = timeoutMs,
            maxOutputChars = 4_000,
            allowNetwork = false
        )
    }

    private fun ok(outcome: CodeOutcome, what: String) {
        assertTrue("$what did not run: ${outcome.failure} ${outcome.error}", outcome.ok)
    }

    /** The pid and uid the interpreter reports, asked of the interpreter itself. */
    private fun pidAndUid(): Pair<Int, Int> {
        val outcome = runner.run(request("import os\nprint('pid', os.getpid())\nprint('uid', os.getuid())"))
        ok(outcome, "the identity script")
        val lines = outcome.stdout.lines()
        val pid = lines.firstOrNull { it.startsWith("pid ") }?.removePrefix("pid ")?.trim()?.toInt()
        val uid = lines.firstOrNull { it.startsWith("uid ") }?.removePrefix("uid ")?.trim()?.toInt()
        assertTrue("the script printed no pid: ${outcome.stdout}", pid != null && pid > 0)
        return (pid ?: -1) to (uid ?: -1)
    }

    private fun pid(): Int = pidAndUid().first

    @Test
    fun aScriptRunsInItsOwnProcessUnderTheSameUid() {
        val (pid, uid) = pidAndUid()
        assertNotEquals(
            "the script ran in the app's own process, so nothing was contained",
            android.os.Process.myPid().toLong(),
            pid.toLong()
        )
        assertEquals(
            "the script runs under another uid, which would make this a sandbox and not what it claims",
            android.os.Process.myUid().toLong(),
            uid.toLong()
        )
    }

    @Test
    fun aScriptThatEndsItsInterpreterIsReportedAndTheNextCallRunsInAFreshProcess() {
        val before = pid()

        val killed = runner.run(request("import os\nos._exit(9)"))
        assertTrue(
            "a dead interpreter has to come back as words the model can read: $killed",
            killed.failure.isNotEmpty()
        )

        val after = pid()
        assertNotEquals(
            "the next call ran in the same process, so the crash was survived rather than contained",
            before.toLong(),
            after.toLong()
        )
    }

    @Test
    fun aScriptThatWillNotStopIsEndedAndTheNextCallRunsInAFreshProcess() {
        val before = pid()

        // Inside a C call the script's own deadline cannot fire, which is exactly the case the
        // process boundary exists for.
        val started = System.currentTimeMillis()
        val stuck = runner.run(request("import time\ntime.sleep(600)", timeoutMs = 2_000))
        val took = System.currentTimeMillis() - started
        assertTrue("a script that will not stop has to be reported as stopped: $stuck", stuck.timedOut)
        assertTrue("the app waited ${took}ms; the outer bound did not end it", took < 60_000)

        val after = pid()
        assertNotEquals(
            "the next call ran in the same process, so the runaway was reported and not ended",
            before.toLong(),
            after.toLong()
        )
    }

    @Test
    fun thePidFileIsOnlyTrustedWhenItNamesTheInterpreter() {
        val servicePid = pid()
        val file = File(app.filesDir, PythonService.PID_FILE)
        val written = file.readText().trim()
        assertEquals(
            "the service did not write its own pid: the file says '$written', the interpreter is $servicePid",
            servicePid.toString(),
            written
        )
        assertTrue(
            "the interpreter's own pid was not recognised as the interpreter",
            isInterpreterProcess(app, servicePid)
        )
        // This is the assertion that fails if the check is removed: the app's own process is not
        // the interpreter, and a check that says it is would end the app instead of the script.
        assertFalse(
            "the app's own process was taken for the interpreter",
            isInterpreterProcess(app, android.os.Process.myPid())
        )
        assertEquals(
            "a pid that is the interpreter was not accepted",
            servicePid.toLong(),
            (pythonPidFrom(app) ?: -1).toLong()
        )

        val original = file.readText()
        try {
            file.writeText(android.os.Process.myPid().toString())
            assertNull(
                "the pid file named the app's own process and was still trusted",
                pythonPidFrom(app)
            )
        } finally {
            file.writeText(original)
        }
    }
}
