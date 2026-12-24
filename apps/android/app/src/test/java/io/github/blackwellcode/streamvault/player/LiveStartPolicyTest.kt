package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveStartPolicyTest {
    private val policy = LiveStartPolicy().apply { onOpen() }

    @Test fun startsWhenTheStreamIsReady() = assertTrue(policy.startsNewPlayer)

    @Test fun pausedByTheViewerStaysPausedOnReturn() {
        policy.onPaused(wasPlaying = false)
        assertFalse(policy.onReturn())
    }

    @Test fun runningPlaybackResumesOnceOnReturn() {
        policy.onPaused(wasPlaying = true)
        assertTrue(policy.onReturn())
        assertFalse(policy.onReturn())
    }

    @Test fun leavingWhileLoadingStartsOnlyOnReturn() {
        policy.onPaused(wasPlaying = null)
        assertFalse(policy.startsNewPlayer)
        assertTrue(policy.onReturn())
        assertTrue(policy.startsNewPlayer)
    }

    @Test fun sleepTimerWhileLoadingKeepsTheStreamPaused() {
        policy.onSleepPause(hasPlayer = false)
        assertFalse(policy.startsNewPlayer)
        policy.onPaused(wasPlaying = null)
        assertFalse("returning must not undo the sleep timer", policy.onReturn())
        assertFalse(policy.startsNewPlayer)
        policy.onOpen()
        assertTrue("opening a stream is a new wish", policy.startsNewPlayer)
    }

    @Test fun sleepTimerWithPlayerDoesNotHoldTheNextOne() {
        policy.onSleepPause(hasPlayer = true)
        assertTrue(policy.startsNewPlayer)
    }

    @Test fun backgroundPlaybackNeedsNoResume() {
        policy.onKeptPlaying()
        assertTrue(policy.startsNewPlayer)
        assertFalse(policy.onReturn())
    }
}
