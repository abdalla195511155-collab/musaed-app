package dev.musaed.app

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.musaed.app.data.python.CodeRequest
import dev.musaed.app.data.python.PythonProcessRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The Python process boundary, on a real device: what it contains and what it does not claim.
 *
 * Three things are asserted here, and each one is the reason the boundary exists:
 *
 *  - the script runs in a different process from the app, under the same uid (separation, not a
 *    sandbox: nothing here pretends the script cannot read what the app can read);
 *  - a script that ends its own interpreter is reported as a sentence, and the next call works -
 *    before this, a native crash in the interpreter took the app with it;
 *  - a script that will not stop is ended by killing its process, and the next call works - before
 *    this, the app could only report the timeout and stay refused until the runaway unwound.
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

    @Test
    fun aScriptRunsInItsOwnProcessUnderTheSameUid() {
        val outcome = runner.run(
            request("import os\nprint('pid', os.getpid())\nprint('uid', os.getuid())")
        )
        assertTrue("the script did not run: ${outcome.failure} ${outcome.error}", outcome.ok)
        val lines = outcome.stdout.lines()
        val pid = lines.firstOrNull { it.startsWith("pid ") }?.removePrefix("pid ")?.trim()?.toIntOrNull()
        val uid = lines.firstOrNull { it.startsWith("uid ") }?.removePrefix("uid ")?.trim()?.toIntOrNull()
        assertTrue("the script printed no pid: ${outcome.stdout}", pid != null && pid > 0)
        assertNotEquals(
            "the script ran in the app's own process, so nothing was contained",
            android.os.Process.myPid().toLong(),
            (pid ?: -1).toLong()
        )
        assertEquals(
            "the script runs under another uid, which would make this a sandbox and not what it claims",
            android.os.Process.myUid().toLong(),
            (uid ?: -1).toLong()
        )
    }

    @Test
    fun aScriptThatEndsItsInterpreterIsReportedAndTheNextCallWorks() {
        val killed = runner.run(request("import os\nos._exit(9)"))
        assertTrue(
            "a dead interpreter has to come back as words the model can read: $killed",
            killed.failure.isNotEmpty()
        )
        val after = runner.run(request("print('alive')"))
        assertTrue("the next call after a crash did not run: ${after.failure} ${after.error}", after.ok)
        assertTrue(after.stdout.contains("alive"))
    }

    @Test
    fun aScriptThatWillNotStopIsEndedAndTheNextCallWorks() {
        // Inside a C call the script's own deadline cannot fire, which is exactly the case the
        // process boundary exists for.
        val started = System.currentTimeMillis()
        val stuck = runner.run(request("import time\ntime.sleep(600)", timeoutMs = 2_000))
        val took = System.currentTimeMillis() - started
        assertTrue("a script that will not stop has to be reported as stopped: $stuck", stuck.timedOut)
        assertTrue("the app waited ${took}ms; the outer bound did not end it", took < 60_000)

        val after = runner.run(request("print('alive')"))
        assertTrue("the next call after a kill did not run: ${after.failure} ${after.error}", after.ok)
        assertTrue(after.stdout.contains("alive"))
    }
}
