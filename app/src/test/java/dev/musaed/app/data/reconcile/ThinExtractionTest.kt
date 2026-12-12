package dev.musaed.app.data.reconcile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A statement of sixty pages that yields nine hundred characters is a reader failure, and the tool
 * has to say so instead of handing the model a document it will then try to parse by hand.
 */
class ThinExtractionTest {

    @Test
    fun the_live_run_that_produced_a_wrong_workbook_would_have_stopped_here() {
        // 63 pages, 920 characters: what the app reported for the statement on the run that spent
        // 28 Python calls and then wrote a two-sheet workbook.
        assertTrue(ReconcileFiles.implausiblyThin(63, 920))
    }

    @Test
    fun a_readable_statement_is_not_thin() {
        assertFalse(ReconcileFiles.implausiblyThin(64, 56_000))
    }

    @Test
    fun a_short_document_with_little_text_is_not_suspicious() {
        assertFalse(ReconcileFiles.implausiblyThin(2, 60))
    }
}
