package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The size line on the Files screen, and what it does not do.
 *
 * The leak map found that artifacts and file records grow without a cap. The fix is deliberately
 * not eviction: nothing the user asked to keep is removed, by age or otherwise. What they get is
 * the number, a sentence saying nothing was deleted, and the delete button on the row they choose.
 */
class StoragePressureTest {

    private val mb = 1024L * 1024

    @Test
    fun `a roomy library says nothing at all`() {
        assertNull(
            "a quiet screen stays quiet",
            StoragePressure.of(outputsBytes = 10 * mb, filesBytes = 5 * mb)
        )
    }

    @Test
    fun `over the line it says how much, and that nothing was deleted`() {
        val report = StoragePressure.of(outputsBytes = 200 * mb, filesBytes = 100 * mb)

        assertTrue("over the line is over the line", report != null && report.over)
        val sentence = StoragePressure.sentence(report!!)
        assertEquals("the number is the real total", 300, report.usedMegabytes)
        assertTrue("the sentence carries the number: $sentence", sentence.contains("300"))
        assertTrue("and the limit", sentence.contains(report.limitMegabytes.toString()))
        assertTrue(
            "and it says plainly that nothing was removed: $sentence",
            sentence.contains("مفيش حاجة اتمسحت")
        )
        assertTrue("and tells the user what to do", sentence.contains("امسح"))
    }

    @Test
    fun `the limit is a threshold, not a wall`() {
        val atLimit = StoragePressure.of(outputsBytes = StoragePressure.LIMIT_BYTES, filesBytes = 0)
        assertNull("exactly at the line is still quiet", atLimit)

        val over = StoragePressure.of(outputsBytes = StoragePressure.LIMIT_BYTES + 1, filesBytes = 0)
        assertTrue("one byte over speaks up", over != null && over.over)
    }
}
