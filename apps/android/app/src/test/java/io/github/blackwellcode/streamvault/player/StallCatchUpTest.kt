package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Jump to the live edge: only after a stall, never against the viewer's will. */
class StallCatchUpTest {
    private val catchUp = StallCatchUp()

    @Test
    fun jumpsOnlyAfterMoreThanTenSecondsLost() {
        catchUp.onBuffering(4_000)
        assertFalse(catchUp.onReady(14_000))
        catchUp.onBuffering(4_000)
        assertTrue(catchUp.onReady(14_001))
        assertFalse("only once per stall", catchUp.onReady(30_000))
    }

    @Test
    fun firstBufferingCounts() {
        catchUp.onBuffering(4_000)
        catchUp.onBuffering(14_000)
        assertTrue(catchUp.onReady(15_000))
    }

    @Test
    fun ownSeekIsNoStall() {
        catchUp.onSeek()
        catchUp.onBuffering(5_000)
        assertFalse(catchUp.onReady(60_000))
        catchUp.onBuffering(5_000)
        catchUp.onSeek()
        assertFalse(catchUp.onReady(60_000))
    }

    @Test
    fun watchingFurtherBehindStaysThere() {
        catchUp.onBuffering(15_001)
        assertFalse(catchUp.onReady(60_000))
    }

    @Test
    fun unknownOffsetAndResetDoNothing() {
        catchUp.onBuffering(null)
        assertFalse(catchUp.onReady(60_000))
        catchUp.onBuffering(4_000)
        assertFalse(catchUp.onReady(null))
        catchUp.onBuffering(4_000)
        catchUp.reset()
        assertFalse(catchUp.onReady(60_000))
    }
}
