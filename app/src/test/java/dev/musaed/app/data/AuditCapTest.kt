package dev.musaed.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The tool audit's ceiling.
 *
 * Every tool call is written to one file, so without a cap the file grows for the life of the
 * install and is parsed whole on every open. The cap was a comment in the code and nothing
 * asserted it, which by this repository's own rule makes it a wish. This is the test that holds
 * it: the newest entries survive, the oldest go, and the file itself is the capped list rather
 * than an ever-growing one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AuditCapTest {

    private fun entry(n: Int) = ToolCallEntry(
        connector = "ledger",
        tool = "search",
        argumentsJson = "{}",
        result = "ok",
        at = 1_000L + n
    )

    @Test
    fun `the audit keeps the newest five hundred and drops the rest`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = AuditStore(app)

        for (n in 1..520) store.record(entry(n))

        assertEquals("the list is capped", 500, store.entries.value.size)
        assertTrue(
            "the newest entry survives",
            store.entries.value.any { it.at == 1_000L + 520 }
        )
        assertTrue(
            "the oldest is gone",
            store.entries.value.none { it.at == 1_000L + 1 }
        )

        // And the cap is on disk, not only in memory: a fresh store reads 500 back.
        val reloaded = AuditStore(app)
        assertEquals("the file itself is capped", 500, reloaded.entries.value.size)
    }
}
