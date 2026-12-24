package io.github.blackwellcode.streamvault.player

import androidx.media3.common.Player
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Vod

/** From the end of a VOD to the end view, the next part, or “Watch again”. */
@OptIn(ExperimentalCoroutinesApi::class)
class EndFlowTest {
    private val state = MutableStateFlow(PlayerUiState(phase = PlayerPhase.Ready))
    private var playback: Int? = Player.STATE_ENDED
    private var stale = false
    private val opened = mutableListOf<Pair<String, Boolean>>()

    private fun TestScope.flow() = EndFlow(this, state, { playback }, { stale }, { vod, background -> opened += vod.name to background })

    @Test fun endWithoutNextPartShowsTheEndView() = runTest {
        flow().onEnded(next = null, stopHere = false, inBackground = false)
        advanceUntilIdle()
        assertEquals(EndView.Replay, endViewOf(state.value, hasNextPart = false))
        assertEquals(emptyList<Any>(), opened)
    }

    @Test fun countdownOpensTheNextPartWithoutFlashingTheEndView() = runTest {
        flow().onEnded(NEXT, stopHere = false, inBackground = false)
        assertFalse(state.value.ended)
        runCurrent()
        assertEquals(AutoNextState(NEXT, AUTO_NEXT_COUNTDOWN_SEC), state.value.autoNext)
        advanceTimeBy(AUTO_NEXT_COUNTDOWN_SEC * 1_000L - 1)
        assertEquals(emptyList<Any>(), opened)
        advanceUntilIdle()
        assertEquals(listOf("part2" to false), opened)
        assertNull(state.value.autoNext)
    }

    @Test fun backgroundContinuesWithoutCountdown() = runTest {
        flow().onEnded(NEXT, stopHere = false, inBackground = true)
        runCurrent()
        assertEquals(listOf("part2" to true), opened)
    }

    @Test fun cancelledCountdownShowsTheEndView() = runTest {
        val flow = flow()
        flow.onEnded(NEXT, stopHere = false, inBackground = false)
        advanceTimeBy(3_000)
        flow.cancelAutoNext()
        advanceUntilIdle()
        assertEquals(EndView.ReplayAndNext, endViewOf(state.value, hasNextPart = true))
        assertEquals(emptyList<Any>(), opened)
    }

    @Test fun sleepTimerAndSwitchStopAtTheEnd() = runTest {
        flow().onEnded(NEXT, stopHere = true, inBackground = false)
        advanceUntilIdle()
        assertTrue(state.value.ended)
        state.value = PlayerUiState(phase = PlayerPhase.Ready, autoNextEnabled = false)
        flow().onEnded(NEXT, stopHere = false, inBackground = false)
        advanceUntilIdle()
        assertTrue(state.value.ended)
        assertEquals(emptyList<Any>(), opened)
    }

    @Test fun replayClaimsASlotAndTheEndViewGoesAwayWhenItPlays() = runTest {
        val flow = flow()
        flow.onEnded(null, stopHere = false, inBackground = false)
        var claims = 0
        flow.replay { claims++ }
        assertEquals(1, claims)
        playback = Player.STATE_BUFFERING
        flow.cancelAutoNext()
        assertFalse(state.value.ended)
        flow.replay { claims++ }
        assertEquals("only at the end", 1, claims)
    }

    @Test fun endOfThePreviousPartIsNotTheEndOfTheOpenOne() = runTest {
        stale = true
        val flow = flow()
        flow.cancelAutoNext()
        assertFalse(state.value.ended)
        assertFalse(flow.onReturn(slotRequested = false))
        flow.replay { throw AssertionError("must not claim") }
    }

    @Test fun returningAfterAnInterruptedReplayShowsTheEndViewAgain() = runTest {
        state.value = PlayerUiState(phase = PlayerPhase.Claiming, ended = true)
        assertTrue(flow().onReturn(slotRequested = true))
        assertEquals("the request is still running", PlayerPhase.Claiming, state.value.phase)
        assertTrue(flow().onReturn(slotRequested = false))
        assertEquals(EndView.Replay, endViewOf(state.value, hasNextPart = false))
        val error = PlayerPhase.Error("Connection lost.")
        state.value = state.value.copy(phase = error)
        assertTrue(flow().onReturn(slotRequested = false))
        assertEquals("errors stay visible", error, state.value.phase)
    }

    private companion object {
        val NEXT = Vod(
            channel = "demo", name = "part2", title = "Part 2", category = "", durationSec = 60, recordedTs = 2,
            sizeBytes = null, thumbUrl = "", mediaUrl = "", chatUrl = "",
        )
    }
}
