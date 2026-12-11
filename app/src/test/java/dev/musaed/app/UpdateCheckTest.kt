package dev.musaed.app

import dev.musaed.app.data.UpdateCheck
import dev.musaed.app.data.UpdateState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {

    private val head = "a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0"

    @Test
    fun sameCommitIsUpToDate() {
        assertEquals(UpdateState.UpToDate, UpdateCheck.compare(head, head))
    }

    @Test
    fun aShortPinnedShaStillMatches() {
        assertEquals(UpdateState.UpToDate, UpdateCheck.compare(head.take(7), head))
    }

    @Test
    fun aDifferentCommitIsAvailable() {
        val state = UpdateCheck.compare("ffffffffffffffffffffffffffffffffffffffff", head)
        assertTrue(state is UpdateState.Available)
        assertEquals(head, (state as UpdateState.Available).commit)
    }

    @Test
    fun unknownHeadIsAFailureNotAnUpdate() {
        assertTrue(UpdateCheck.compare(head, null) is UpdateState.Failed)
        assertTrue(UpdateCheck.compare(head, "") is UpdateState.Failed)
    }

    @Test
    fun noPinnedCommitMeansAnythingIsNewer() {
        assertTrue(UpdateCheck.compare("", head) is UpdateState.Available)
    }

    @Test
    fun shortShaIsSevenCharacters() {
        assertEquals("a1b2c3d", UpdateCheck.short(head))
    }
}
